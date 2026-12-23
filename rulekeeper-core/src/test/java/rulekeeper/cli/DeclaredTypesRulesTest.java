package rulekeeper.cli;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.net.URL;
import java.net.URLClassLoader;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

import javax.tools.ToolProvider;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import rulekeeper.rules.Rule;
import rulekeeper.rules.RuleDrafter;
import rulekeeper.rules.RuleFile;
import rulekeeper.rules.RuleValidator;
import rulekeeper.sample.BehaviorDiff;
import rulekeeper.sample.ExampleTable;
import rulekeeper.scan.MethodFinding;
import rulekeeper.scan.MoneyScanner;
import rulekeeper.types.Project;
import rulekeeper.types.TypesFile;

/** From a declared type to a decided rule, a generated check and evidence, through the command line. */
class DeclaredTypesRulesTest {

    private static final String FEE = "shop.Fees.cardFee(Money,BigDecimal)";

    @TempDir
    Path dir;
    Project project;
    Path types;
    Path rules;
    Path checks;

    @BeforeEach
    void setUp() throws Exception {
        project = new Project(dir).add(Project.MONEY, Project.FEES).compile();
        types = Files.writeString(dir.resolve("rulekeeper-types.yaml"), Project.TYPES);
        rules = dir.resolve("rules");
        checks = dir.resolve("checks");
        assertEquals(0, run("rules", "--classes", project.classes.toString(), "--rules", rules.toString()));
    }

    private int run(String command, String... more) {
        List<String> args = new ArrayList<>(List.of(command, "--src", project.src.toString(), "--types", types.toString()));
        args.addAll(List.of(more));
        return Main.run(args.toArray(String[]::new));
    }

    private Rule decide(String id, Rule.Properties properties) throws Exception {
        Path file = rules.resolve(RuleFile.fileName(id));
        Rule draft = RuleFile.read(file);
        Rule decided = new Rule(draft.id(), draft.source(), Rule.Status.APPROVED, "The card fee is at least 0.30.",
                new Rule.Decision("Ana", "2026-12-23", "matches the price list", "", ""), draft.proposal(), properties, draft.examples());
        RuleFile.write(file, decided);
        return decided;
    }

    private MethodFinding finding(String id) throws Exception {
        return new MoneyScanner().scan(project.src).stream().filter(f -> f.id().equals(id)).findFirst().orElseThrow();
    }

    @Test
    void ruleFilesKeepTheAmountOfEachResult() throws Exception {
        Path file = rules.resolve(RuleFile.fileName(FEE));
        Rule rule = RuleFile.read(file);
        Rule.Example first = rule.examples().get(0);
        assertEquals(List.of("price.currency", "price.amount", "rate"), List.copyOf(first.inputs().keySet()));
        assertEquals(first.result(), "EUR " + first.amount());
        String text = Files.readString(file);
        RuleFile.write(file, rule);
        assertEquals(text, Files.readString(file), "reading and writing changes nothing");
    }

    @Test
    void theGeneratedCheckRebuildsMoneyWithoutRuleKeeper() throws Exception {
        decide(FEE, new Rule.Properties("HALF_UP", 2, "0.31", "", true, ""));
        assertEquals(3, run("checks", "--rules", rules.toString(), "--out", checks.toString()), "a property the examples contradict is refused");
        Rule rule = decide(FEE, new Rule.Properties("HALF_UP", 2, "0.30", "", true, "rate"));
        assertEquals(0, run("checks", "--rules", rules.toString(), "--out", checks.toString()));
        Path check = checks.resolve("shop/Fees_cardFee_Money_BigDecimal_RuleCheckTest.java");
        String source = Files.readString(check);
        assertTrue(source.contains("shop.Money.of(price_currency, new BigDecimal(price_amount))"), source);
        assertTrue(source.contains("// Inputs are built as rulekeeper-types.yaml says."), source);
        assertFalse(source.contains("import rulekeeper"), source);

        assertEquals(List.of(), failures(check, Project.FEES, rule));
        assertFalse(failures(check, Project.FEES.replace("HALF_UP", "DOWN"), rule).isEmpty(), "a changed rounding mode must fail the check");
        assertTrue(failures(check, Project.FEES.replace("0.30", "0.03"), rule).contains("minimum"), "the minimum is checked on the amount");
    }

    @Test
    void methodsOfMoneyItselfAreCheckedOnARebuiltObject() throws Exception {
        String id = "shop.Money.plus(Money)";
        Rule rule = decide(id, Rule.Properties.NONE);
        assertEquals(0, run("checks", "--rules", rules.toString(), "--out", checks.toString()));
        Path check = checks.resolve("shop/Money_plus_Money_RuleCheckTest.java");
        String source = Files.readString(check);
        assertTrue(source.contains("shop.Money.of(this_currency, new BigDecimal(this_amount)).plus(shop.Money.of(other_currency, new BigDecimal(other_amount)))"),
                source);
        assertEquals(List.of(), failures(check, Project.FEES, rule));
    }

    /** Compiles the check against the given version of Fees and runs it; returns what failed. */
    private List<String> failures(Path check, String fees, Rule rule) throws Exception {
        Path version = Files.createTempDirectory(dir, "version");
        Path file = Project.write(version, fees);
        List<String> args = List.of("-nowarn", "-proc:none", "-d", version.toString(), "-cp", System.getProperty("java.class.path"),
                file.toString(), project.src.resolve("shop/Money.java").toString(), check.toString());
        assertEquals(0, ToolProvider.getSystemJavaCompiler().run(null, null, null, args.toArray(String[]::new)), () -> read(check));
        List<String> failed = new ArrayList<>();
        try (URLClassLoader loader = new URLClassLoader(new URL[] {version.toUri().toURL()}, getClass().getClassLoader())) {
            Class<?> type = loader.loadClass("shop." + check.getFileName().toString().replace(".java", ""));
            var constructor = type.getDeclaredConstructor();
            constructor.setAccessible(true);
            Object test = constructor.newInstance();
            int inputs = rule.examples().get(0).inputs().size();
            for (var method : type.getDeclaredMethods()) {
                method.setAccessible(true);
                boolean example = method.isAnnotationPresent(org.junit.jupiter.params.ParameterizedTest.class);
                if (example) {
                    for (Rule.Example e : rule.examples()) {
                        List<Object> row = new ArrayList<>(e.inputs().values());
                        assertEquals(inputs + 2, method.getParameterCount(), "inputs, amount and result");
                        row.add(e.amount());
                        row.add(e.result());
                        invoke(method, test, row.toArray(), failed);
                    }
                } else if (method.isAnnotationPresent(Test.class)) {
                    invoke(method, test, new Object[0], failed);
                }
            }
        }
        return failed;
    }

    private static void invoke(java.lang.reflect.Method method, Object test, Object[] args, List<String> failed) throws Exception {
        try {
            method.invoke(test, args);
        } catch (java.lang.reflect.InvocationTargetException e) {
            assertTrue(e.getCause() instanceof AssertionError, () -> "unexpected " + e.getCause());
            failed.add(method.getName());
        }
    }

    private static String read(Path file) {
        try {
            return Files.readString(file);
        } catch (java.io.IOException e) {
            throw new java.io.UncheckedIOException(e);
        }
    }

    @Test
    void numericPropertiesNeedAnAmountAndNeverPassUnchecked() throws Exception {
        TypesFile noAmount = TypesFile.parse(Project.TYPES.replace("    amount: \"getAmount()\"\n", ""), "t.yaml");
        Rule rule = decide(FEE, new Rule.Properties("", null, "0.30", "", false, ""));
        List<Rule.Example> withoutAmounts = rule.examples().stream().map(e -> new Rule.Example(e.inputs(), e.result())).toList();
        Rule blind = new Rule(rule.id(), rule.source(), rule.status(), rule.sentence(), rule.decision(), rule.proposal(), rule.properties(), withoutAmounts);
        List<String> problems = RuleValidator.validate(blind, finding(FEE), noAmount);
        assertTrue(problems.stream().anyMatch(p -> p.contains("they would check nothing")), problems.toString());
        assertEquals(List.of(), RuleValidator.validate(rule, finding(FEE), TypesFile.parse(Project.TYPES, "t.yaml")));
    }

    @Test
    void forgettingTheTypesFileIsExplained() throws Exception {
        Rule rule = decide(FEE, Rule.Properties.NONE);
        List<String> problems = RuleValidator.validate(rule, finding(FEE));
        assertTrue(problems.stream().anyMatch(p -> p.contains("pass the types file with --types")), problems.toString());
    }

    @Test
    void anEarlierRuleWhoseMethodIsNoLongerRunIsReported() throws Exception {
        Rule rule = decide(FEE, Rule.Properties.NONE);
        String text = Files.readString(rules.resolve(RuleFile.fileName(FEE)));
        MethodFinding finding = finding(FEE);
        RuleDrafter.Result result = RuleDrafter.draft(rules, List.of(ExampleTable.skipped(finding, "not run: Audit.log() writes a file")));
        assertTrue(result.noLongerFound().contains(rule.id() + ": not run: Audit.log() writes a file"), result.noLongerFound().toString());
        assertEquals(List.of(), result.notSampled(), "it is listed once");
        assertEquals(text, Files.readString(rules.resolve(RuleFile.fileName(FEE))), "a decided rule is never changed");
    }

    @Test
    void callsAreFollowedIntoOtherSourceFoldersWithoutATypesFile() throws Exception {
        Project other = new Project(Files.createDirectories(dir.resolve("other"))).add("""
                package shop;
                import java.math.BigDecimal;
                public class Net {
                    public BigDecimal fee(BigDecimal amount) { return lib.Vat.net(amount); }
                }
                """).addLibrary("""
                package lib;
                public class Vat {
                    public static java.math.BigDecimal net(java.math.BigDecimal a) { return a.movePointLeft(1); }
                }
                """).compile();
        List<String> args = new ArrayList<>(List.of("sample", "--src", other.src.toString(), "--classes", other.classes.toString(),
                "--out", dir.resolve("o").toString()));
        assertEquals(0, Main.run(args.toArray(String[]::new)));
        String report = Files.readString(dir.resolve("o/report.md"));
        assertTrue(report.contains("calls Vat.net() in the library class lib.Vat (if this is your own code, add its source folder with --follow-src; otherwise a person can vouch for it in a types file)"), report);
        args.addAll(List.of("--follow-src", other.lib.toString()));
        assertEquals(0, Main.run(args.toArray(String[]::new)));
        assertTrue(Files.readString(dir.resolve("o/report.md")).contains("Sampled with recorded examples: **1 of 1**"));
    }

    @Test
    void evidenceNamesTheTypesFileAndItsChangeIsNoticed() throws Exception {
        decide(FEE, Rule.Properties.NONE);
        assertEquals(0, run("checks", "--rules", rules.toString(), "--out", checks.toString()));
        Files.writeString(types, Project.TYPES + "vouched:\n  - code: \"lib.Vat\"\n    by: \"Ana\"\n    at: \"2026-12-23\"\n    reason: \"I read it\"\n");
        assertEquals(0, run("checks", "--rules", rules.toString(), "--out", checks.toString()));
        Path keys = dir.resolve("keys");
        assertEquals(0, Main.run(new String[] {"keygen", "--out", keys.toString()}));
        Path out = dir.resolve("evidence");
        Path privateKey;
        Path publicKey;
        try (var list = Files.list(keys)) {
            List<Path> all = list.toList();
            privateKey = all.stream().filter(p -> p.toString().contains("private")).findFirst().orElseThrow();
            publicKey = all.stream().filter(p -> p.toString().contains("public")).findFirst().orElseThrow();
        }
        assertEquals(0, run("evidence", "--rules", rules.toString(), "--checks", checks.toString(), "--out", out.toString(),
                "--private-key", privateKey.toString(), "--date", "2026-12-23"));
        String json = Files.readString(out.resolve("evidence.json"));
        assertTrue(json.contains("\"declaredTypes\"") && json.contains("Money.of(String currency, BigDecimal amount)"), json);
        assertTrue(Files.readString(out.resolve("evidence.md")).contains("- Ana vouched for `lib.Vat` on 2026-12-23: I read it"));

        String[] verify = {"--rules", rules.toString(), "--checks", checks.toString(), "--evidence", out.resolve("evidence.json").toString(),
                "--public-key", publicKey.toString()};
        assertEquals(0, run("verify-evidence", verify));
        Path money = project.src.resolve("shop/Money.java");
        String original = Files.readString(money);
        Files.writeString(money, original + "// changed\n");
        assertEquals(5, run("verify-evidence", verify), "a changed Money class is noticed");
        Files.writeString(money, original);
        Files.writeString(types, Project.TYPES);
        assertEquals(5, run("verify-evidence", verify), "a changed types file is noticed");
    }

    @Test
    void theDiffSeesAnAmountChangeTheTextHides() throws Exception {
        Path before = Files.createDirectories(dir.resolve("before"));
        Path after = Files.createDirectories(dir.resolve("after"));
        String table = "# shop.Fees.cardFee(Money,BigDecimal)\nprice.amount\tresult\tamount of result\n1.00\tEUR 1\t%s\n";
        Files.writeString(before.resolve("a.tsv"), table.formatted("1.00"));
        Files.writeString(after.resolve("a.tsv"), table.formatted("1.01"));
        assertEquals(0, BehaviorDiff.compare(before, before).changes().size());
        var changes = BehaviorDiff.compare(before, after).changes();
        assertEquals(1, changes.size());
        assertTrue(changes.toString().contains("EUR 1 (amount 1.01)"), changes.toString());
    }
}
