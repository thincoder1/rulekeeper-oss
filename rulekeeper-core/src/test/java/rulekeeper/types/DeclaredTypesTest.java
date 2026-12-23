package rulekeeper.types;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Path;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import rulekeeper.report.ReportWriter;
import rulekeeper.sample.ExampleTable;
import rulekeeper.sample.ValueTypes;

/** Running methods that take, return or belong to a project's own value types. */
class DeclaredTypesTest {

    @TempDir
    Path dir;

    private static ExampleTable table(List<ExampleTable> tables, String method) {
        return tables.stream().filter(t -> t.finding().methodName().equals(method)).findFirst().orElseThrow();
    }

    private static final String VOUCH = """
            vouched:
              - code: "%s"
                by: "Ana"
                at: "2026-12-23"
                reason: "I read it"
            """;

    @Test
    void recordsMethodsThatTakeAndReturnMoney() throws Exception {
        List<ExampleTable> tables = new Project(dir).add(Project.MONEY, Project.FEES).compile().sample(Project.TYPES);
        ExampleTable fee = table(tables, "cardFee");
        assertTrue(fee.sampled(), fee.skipReason());
        assertEquals(List.of("price.currency", "price.amount", "rate", "result"), fee.headers());
        assertEquals(fee.rows().size(), fee.amounts().size());
        int minimum = fee.rows().indexOf(List.of("EUR", "0", fee.rows().get(0).get(2), "EUR 0.30"));
        assertTrue(minimum >= 0, fee.rows().toString());
        assertEquals("0.30", fee.amounts().get(minimum));
        assertTrue(fee.notes().stream().anyMatch(n -> n.contains("left out because Money.of(String currency, BigDecimal amount) refused the values")),
                "values with three decimals are refused by the factory and counted: " + fee.notes());
        assertTrue(fee.varied());
    }

    @Test
    void givesBothMoneysTheSameCurrencyAndAlsoTriesAMismatch() throws Exception {
        ExampleTable plus = table(new Project(dir).add(Project.MONEY).compile().sample(Project.TYPES), "plus");
        assertEquals(List.of("this.currency", "this.amount", "other.currency", "other.amount", "result"), plus.headers());
        long mismatches = plus.rows().stream().filter(r -> !r.get(0).equals(r.get(2))).count();
        assertTrue(mismatches >= 1 && mismatches <= 2, plus.rows().toString());
        assertTrue(plus.rows().stream().anyMatch(r -> r.get(4).equals("throws IllegalArgumentException: currencies differ")));
        assertTrue(plus.rows().stream().anyMatch(r -> r.get(0).equals("USD") && r.get(4).startsWith("USD ")), "both currencies move together");
    }

    @Test
    void withoutATypesFileTheSameMethodsAreListedAsNotRun() throws Exception {
        List<ExampleTable> tables = new Project(dir).add(Project.MONEY, Project.FEES).compile().sample("types:\n");
        assertEquals("not run: no input generator for parameter type Money", table(tables, "cardFee").skipReason());
        assertEquals("not run: needs an object that cannot be created without arguments", table(tables, "getAmount").skipReason());
    }

    @Test
    void sideEffectsRefuseATypeAndNobodyCanVouchForThem() throws Exception {
        String counting = Project.MONEY.replace("private Money(String currency, BigDecimal amount) {",
                "static int made;\n    private Money(String currency, BigDecimal amount) {\n        made++;");
        Project project = new Project(dir).add(counting, Project.FEES).compile();
        String types = Project.TYPES + VOUCH.formatted("shop.Money");
        ValueTypes.Status money = project.statuses(types).get(0);
        assertTrue(money.refusal().startsWith("new Money() changes the shared field Money.made"), money.refusal());
        ExampleTable fee = table(project.sample(types), "cardFee");
        assertEquals("not run: needs a Money, which cannot be used: " + money.refusal(), fee.skipReason());
        assertFalse(fee.skipReason().contains("vouch"), "nobody can vouch for a side effect");
        try (var loader = project.loader()) {
            var made = loader.loadClass("shop.Money").getDeclaredField("made");
            made.setAccessible(true);
            assertEquals(0, made.get(null), "sanity: a fresh loader starts at zero");
        }
    }

    @Test
    void aSideEffectInTheMethodsOwnCallsAlsoStopsIt() throws Exception {
        String loud = Project.FEES.replace("return Money.of(", "Audit.log(fee);\n        return Money.of(");
        Project project = new Project(dir).add(Project.MONEY, loud, """
                package shop;
                class Audit {
                    static void log(Object o) { System.out.println(o); }
                }
                """).compile();
        ExampleTable fee = table(project.sample(Project.TYPES + VOUCH.formatted("shop.Audit")), "cardFee");
        assertFalse(fee.sampled());
        assertTrue(fee.skipReason().contains("Audit.log()"), fee.skipReason());
        assertFalse(fee.skipReason().contains("vouch"), "nobody can vouch for a side effect");
    }

    @Test
    void methodsWithPlainInputsAreFollowedWithoutATypesFile() throws Exception {
        Project project = new Project(dir).add("""
                package shop;

                import java.math.BigDecimal;

                public class Plain {
                    public BigDecimal fee(BigDecimal amount) { return Settings.round(amount); }
                }
                """, """
                package shop;

                import java.math.BigDecimal;

                class Settings {
                    static int calls;
                    static BigDecimal round(BigDecimal a) { calls++; return a.setScale(2, java.math.RoundingMode.HALF_UP); }
                }
                """).compile();
        ExampleTable fee = table(project.sampleWithoutTypes(), "fee");
        assertTrue(fee.skipReason().contains("Settings.round() changes the shared field Settings.calls"), fee.skipReason());
    }

    @Test
    void anEnumParameterIsCheckedBeforeItsConstantsAreRead() throws Exception {
        String uses = """
                package shop;

                import java.math.BigDecimal;

                public class Plain {
                    public BigDecimal fee(BigDecimal amount, Kind kind) { return kind == null ? amount : amount.negate(); }
                }
                """;
        String kind = """
                package shop;

                public enum Kind {
                    CARD, CASH;
                    %s
                }
                """;
        String touched = "rulekeeper.test.touched";
        System.clearProperty(touched);
        ExampleTable startUp = table(new Project(dir.resolve("a")).add(uses,
                kind.formatted("static { System.setProperty(\"" + touched + "\", \"yes\"); }")).compile().sampleWithoutTypes(), "fee");
        assertTrue(startUp.skipReason().contains("shop.Kind runs code when it is first used"), startUp.skipReason());
        assertNull(System.getProperty(touched), "the enum's start-up code did not run");

        ExampleTable printed = table(new Project(dir.resolve("b")).add(uses,
                kind.formatted("@Override public String toString() { System.out.println(1); return name(); }")).compile().sampleWithoutTypes(), "fee");
        assertTrue(printed.skipReason().contains("Kind.toString()"), printed.skipReason());

        ExampleTable plain = table(new Project(dir.resolve("c")).add(uses, kind.formatted("")).compile().sampleWithoutTypes(), "fee");
        assertTrue(plain.sampled(), plain.skipReason());
    }

    @Test
    void anEnumInsideADeclaredTypeIsCheckedBeforeItsValuesAreRead() throws Exception {
        String touched = "rulekeeper.test.unit";
        System.clearProperty(touched);
        Project project = new Project(dir).add("""
                package shop;
                public enum Unit { KG; static { System.setProperty("rulekeeper.test.unit", "yes"); } }
                """, """
                package shop;
                public class Weight {
                    public Weight(int n, Unit unit) { }
                    @Override public String toString() { return "w"; }
                }
                """).compile();
        String refusal = refusal(project, "shop.Weight", "new Weight(int n, Unit unit)", "    values: {unit: [\"KG\"]}\n");
        assertTrue(refusal.contains("shop.Unit runs code when it is first used"), refusal);
        assertNull(System.getProperty(touched), "the enum's start-up code did not run");
    }

    @Test
    void printingAResultIsFollowedEvenInsideAList() throws Exception {
        ExampleTable all = table(new Project(dir).add("""
                package shop;

                import java.math.BigDecimal;
                import java.util.List;

                public class Loans {
                    public static class Loan {
                        static int printed;
                        @Override public String toString() { return "loan " + ++printed; }
                    }
                    public List<Loan> all(BigDecimal amount) { return List.of(new Loan()); }
                }
                """).compile().sampleWithoutTypes(), "all");
        assertTrue(all.skipReason().contains("Loan.toString() changes the shared field Loan.printed"), all.skipReason());
    }

    @Test
    void codeThatCannotBeFollowedNeedsANamedPerson() throws Exception {
        String withLibrary = Project.FEES.replace("price.getAmount()", "lib.Vat.net(price.getAmount())");
        Project project = new Project(dir).add(Project.MONEY, withLibrary).addLibrary("""
                package lib;
                public class Vat {
                    public static java.math.BigDecimal net(java.math.BigDecimal a) { return a; }
                }
                """).compile();
        ExampleTable refused = table(project.sample(Project.TYPES), "cardFee");
        assertTrue(refused.skipReason().endsWith("calls Vat.net() in the library class lib.Vat (if this is your own code, add its source folder with --follow-src; otherwise a person can vouch for it in a types file)"),
                refused.skipReason());
        ExampleTable vouched = table(project.sample(Project.TYPES + VOUCH.formatted("lib.Vat")), "cardFee");
        assertTrue(vouched.sampled(), vouched.skipReason());
        assertTrue(vouched.notes().contains("relies on Ana vouching for lib.Vat on 2026-12-23: I read it"), vouched.notes().toString());
    }

    @Test
    void aVouchThatTurnsOutWrongIsCaughtWhenAnInputChanges() throws Exception {
        String mutable = Project.MONEY.replace("private final BigDecimal amount;", "public BigDecimal amount;");
        String withLibrary = Project.FEES.replace("BigDecimal fee =", "lib.Vat.touch(price);\n        BigDecimal fee =");
        Project project = new Project(dir).add(mutable, withLibrary).addLibrary("""
                package lib;
                public class Vat {
                    public static void touch(shop.Money m) { m.amount = m.amount.add(java.math.BigDecimal.ONE); }
                }
                """).compile();
        ExampleTable fee = table(project.sample(Project.TYPES + VOUCH.formatted("lib.Vat")), "cardFee");
        assertEquals("run, but not recorded: it changed the objects it was given, so it is not a pure calculation", fee.skipReason());
    }

    @Test
    void aResultThatDiffersBetweenRunsIsNotRecorded() throws Exception {
        String withLibrary = Project.FEES.replace("price.getAmount()", "lib.Vat.net(price.getAmount())");
        Project project = new Project(dir).add(Project.MONEY, withLibrary).addLibrary("""
                package lib;
                public class Vat {
                    static int calls;
                    public static java.math.BigDecimal net(java.math.BigDecimal a) { return new java.math.BigDecimal(++calls * 100); }
                }
                """).compile();
        ExampleTable fee = table(project.sample(Project.TYPES + VOUCH.formatted("lib.Vat")), "cardFee");
        assertEquals("run, but not recorded: the same inputs gave different results", fee.skipReason());
    }

    @Test
    void aResultThatPrintsAsAMemoryAddressIsNotRecorded() throws Exception {
        String loans = """
                package shop;

                import java.math.BigDecimal;
                import java.util.List;

                public class Loans {
                    public static class Loan {
                        private final BigDecimal amount;
                        public Loan(BigDecimal amount) { this.amount = amount; }
                        public BigDecimal due() { return amount; }
                    }
                    public Loan open(BigDecimal amount) { return new Loan(amount); }
                    public List<Loan> openAll(BigDecimal amount) { return List.of(new Loan(amount)); }
                }
                """;
        Project project = new Project(dir).add(loans).compile();
        List<ExampleTable> plain = project.sample("types:\n");
        for (String method : List.of("open", "openAll")) {
            assertTrue(table(plain, method).skipReason().contains("prints as a memory address"), table(plain, method).skipReason());
        }
        ExampleTable open = table(project.sample("types:\n  - type: \"shop.Loans.Loan\"\n    build: \"new Loan(BigDecimal amount)\"\n    show: \"due()\"\n"), "open");
        assertTrue(open.sampled(), open.skipReason());
        assertTrue(open.rows().stream().allMatch(r -> r.get(0).equals(r.get(1))), open.rows().toString());
    }

    @Test
    void saysWhyATypeCannotBeUsed() throws Exception {
        Project project = new Project(dir).add(Project.MONEY, """
                package shop;
                public class Tag {
                    public Tag(int id) { }
                    Tag(long id) { }
                    public static Tag of(java.util.Date d) { return null; }
                }
                """, "package shop;\nclass Hidden {\n    public Hidden(int id) { }\n}\n").compile();
        assertEquals("class shop.Nothing was not found in --classes", refusal(project, "shop.Nothing", "of(int a)", ""));
        assertEquals("no public static factory matches Money.of(int a)", refusal(project, "shop.Money", "of(int a)", ""));
        assertEquals("no public constructor matches new Tag(long id)", refusal(project, "shop.Tag", "new Tag(long id)", ""));
        assertTrue(refusal(project, "shop.Tag", "new Tag(int id)", "").startsWith("it has no toString() of its own"));
        assertTrue(refusal(project, "shop.Tag", "of(Date d)", "").contains("neither a plain value nor a declared type"));
        assertTrue(refusal(project, "shop.Hidden", "new Hidden(int id)", "").contains("not public"));
        assertEquals("it has no public method missing() that returns a value",
                refusal(project, "shop.Tag", "new Tag(int id)", "    show: \"missing()\"\n"));
        assertNull(project.statuses(Project.TYPES).get(0).refusal());
    }

    private static String refusal(Project project, String type, String build, String more) throws Exception {
        return project.statuses("types:\n  - type: \"" + type + "\"\n    build: \"" + build + "\"\n" + more).get(0).refusal();
    }

    @Test
    void reportShowsTypesNotesAndAmountsAndIsTheSameEveryTime() throws Exception {
        Project project = new Project(dir).add(Project.MONEY, Project.FEES).compile();
        List<ExampleTable> tables = project.sample(Project.TYPES);
        String report = ReportWriter.markdown(tables.stream().map(ExampleTable::finding).toList(), tables, project.statuses(Project.TYPES));
        assertTrue(report.contains("| `shop.Money` | `Money.of(String currency, BigDecimal amount)` | yes | nobody needed |"), report);
        assertTrue(report.contains("| price.currency | price.amount | rate | result | amount of result |"), report);
        assertTrue(report.contains("- Note: "), report);
        List<ExampleTable> again = project.sample(Project.TYPES);
        assertEquals(report, ReportWriter.markdown(again.stream().map(ExampleTable::finding).toList(), again, project.statuses(Project.TYPES)));
    }
}
