package rulekeeper.types;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;

import org.junit.jupiter.api.Test;

import rulekeeper.scan.MethodFinding;

class TypesFileTest {

    private static final String TEXT = """
            # how our types are built
            types:
              - type: "org.joda.money.CurrencyUnit"
                build: "of(String code)"
                values: {code: ["EUR", "JPY"]}   # 2 and 0 decimals
                show: "getCode()"
              - type: "org.joda.money.Money"
                build: "of(CurrencyUnit currency, java.math.BigDecimal amount)"
                amount: "getAmount()"
              - type: "shop.Order.Line"
                build: "new Line(Money price, int count)"
            vouched:
              - code: "org.joda.money.CurrencyUnit"
                by: "Ana"
                at: "2026-12-23"
                reason: "loads its list: from its own jar"
            """;

    private static MethodFinding finding(String owner, boolean isStatic, String returns, MethodFinding.Param... params) {
        return new MethodFinding("X.java", 1, owner, "run", List.of(params), returns, isStatic, false, false,
                MethodFinding.Category.PURE_CALCULATION, List.of(), List.of(), List.of(), List.of());
    }

    @Test
    void readsTypesAndVouches() {
        TypesFile f = TypesFile.parse(TEXT, "t.yaml");
        assertEquals(List.of("CurrencyUnit", "Money", "Line"), f.types().stream().map(TypesFile.ValueType::simpleName).toList());
        TypesFile.ValueType money = f.bySimpleName("Money");
        assertEquals("of", money.factory());
        assertEquals("toString", money.show(), "toString is the default");
        assertEquals("getAmount", money.amount());
        assertEquals("BigDecimal", money.parts().get(1).simpleType());
        assertEquals("", f.bySimpleName("Line").factory(), "new means the constructor");
        assertEquals("new Line(Money price, int count)", f.bySimpleName("Line").signature());
        assertEquals("shop.Order.Line", f.byBinaryName("shop.Order$Line").type());
        assertEquals(new TypesFile.Vouch("org.joda.money.CurrencyUnit", "Ana", "2026-12-23", "loads its list: from its own jar"),
                f.vouches().get(0));
    }

    @Test
    void namesOneColumnPerPlainValue() {
        TypesFile f = TypesFile.parse(TEXT, "t.yaml");
        assertEquals(List.of("this.currency", "this.amount", "other.currency", "other.amount", "days"),
                f.inputNames(finding("org.joda.money.Money", false, "Money", new MethodFinding.Param("Money", "other"),
                        new MethodFinding.Param("int", "days"))));
        assertEquals(List.of("line.price.currency", "line.price.amount", "line.count"),
                f.inputNames(finding("shop.Shop", true, "int", new MethodFinding.Param("Order.Line", "line"))));
        assertEquals(List.of("this"), f.inputNames(finding("org.joda.money.CurrencyUnit", false, "int")), "one part, one column");
    }

    @Test
    void aCurrencyNextToAMoneyStartsAtAnotherValue() {
        TypesFile f = TypesFile.parse(TEXT, "t.yaml");
        MethodFinding.Param to = new MethodFinding.Param("CurrencyUnit", "to");
        assertEquals(List.of("JPY", "EUR"), f.parameters(finding("org.joda.money.Money", false, "Money", to)).get(0).leaves().get(0).values());
        assertEquals(List.of("JPY", "EUR"), f.parameters(finding("shop.Shop", true, "Money",
                new MethodFinding.Param("Money", "price"), to)).get(1).leaves().get(0).values());
        assertEquals(List.of("EUR", "JPY"), f.parameters(finding("shop.Shop", true, "Money", to)).get(0).leaves().get(0).values(),
                "nothing to differ from");
    }

    @Test
    void knowsWhichMethodsUseADeclaredType() {
        TypesFile f = TypesFile.parse(TEXT, "t.yaml");
        assertTrue(f.usedBy(finding("shop.Shop", true, "Money")));
        assertTrue(!f.usedBy(finding("shop.Shop", true, "BigDecimal", new MethodFinding.Param("BigDecimal", "a"))));
        assertNull(f.returned(finding("shop.Shop", true, "List<Money>")), "a list of money is not a money");
        assertTrue(!f.usedBy(finding("shop.Shop", true, "int", new MethodFinding.Param("Money[]", "all"))));
    }

    @Test
    void rejectsMistakesWithTheLineAndTheFix() {
        rejects("types:\n  - type: \"a.M\"\n    built: \"of(int a)\"\n", "line 3: unknown key \"built\"");
        rejects("types:\n  - type: \"a.M\"\n    build: \"of(new Date())\"\n", "build must name one constructor or static factory");
        rejects("types:\n  - type: \"a.M\"\n    build: \"of(int)\"\n", "must be a type and a name");
        rejects("types:\n  - type: \"a.M\"\n    build: \"of()\"\n", "at least one parameter");
        rejects("types:\n  - type: \"a.M\"\n    build: \"new N(int a)\"\n", "build makes a N, but the type is M");
        rejects("types:\n  - type: \"a.M\"\n    build: \"of(String code)\"\n", "needs values for the text \"code\"");
        rejects("types:\n  - type: \"a.M\"\n    build: \"of(int a)\"\n    values: {b: [\"1\"]}\n", "\"b\", which is not a parameter");
        rejects("types:\n  - type: \"a.M\"\n    build: \"of(int a)\"\n    show: \"get(1)\"\n", "show must name a method without parameters");
        rejects("types:\n  - type: \"a.M\"\n    build: \"of(M m)\"\n", "M is built from itself");
        rejects("types:\n  - type: \"a.M\"\n    build: \"of(int a)\"\n  - type: \"b.M\"\n    build: \"of(int a)\"\n", "two declared types are called M");
        rejects("vouched:\n  - code: \"a.M\"\n    by: \"Ana\"\n    at: \"2026-12-23\"\n", "reason is missing");
        rejects("trusted:\n", "expected \"types:\" or \"vouched:\"");
    }

    private static void rejects(String text, String message) {
        String actual = assertThrows(TypesFile.FormatException.class, () -> TypesFile.parse(text, "t.yaml")).getMessage();
        assertTrue(actual.contains(message), actual);
    }
}
