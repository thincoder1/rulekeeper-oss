package rulekeeper.rules;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;

import org.junit.jupiter.api.Test;

class RuleFileTest {

    @Test
    void writesAndReadsBackTheSameRule() {
        Rule rule = new Rule(RuleFixtures.FEE_ID, "demo/Fees.java:10", Rule.Status.BUG, "Fee is \"1%\"\nwith a cap",
                new Rule.Decision("Ana", "2026-12-16", "cap is wrong: should be 40.00", "Ben", "2026-12-17"),
                new Rule.Proposal("claude-opus-5-5 via Claude API", "2026-12-16",
                        List.of("demo/Fees.java:12: return fee.max(MIN);"), List.of("maximum \"40.00\": result is 50.00")),
                new Rule.Properties("HALF_UP", 2, "5.00", "50.00", true, "amount"),
                List.of(RuleFixtures.example("5.00", "amount", "1.00"),
                        RuleFixtures.example("throws X: a, b} \"c\"", "amount", "-1")));
        String text = RuleFile.format(rule);
        assertEquals(rule, RuleFile.parse(text, "fees.yaml"));
        assertEquals(text, RuleFile.format(RuleFile.parse(text, "fees.yaml")), "formatting is deterministic");
    }

    @Test
    void readsHandEditedBareValuesAndComments() {
        String text = """
                # a comment
                id: "demo.Fees.wireFee(BigDecimal)"
                source: demo/Fees.java:10
                status: approved   # decided in review
                decision:
                  by: Ana
                  at: 2026-12-16
                properties:
                  scale: 2
                  never-negative: true
                examples:
                  - inputs: {amount: 1.00}
                    result: "5.00"
                """;
        Rule rule = RuleFile.parse(text, "fees.yaml");
        assertEquals(Rule.Status.APPROVED, rule.status());
        assertEquals("Ana", rule.decision().by());
        assertEquals(2, rule.properties().scale());
        assertTrue(rule.properties().neverNegative());
        assertEquals("1.00", rule.examples().get(0).inputs().get("amount"));
    }

    @Test
    void rejectsUnknownKeysInsteadOfIgnoringThem() {
        String text = """
                id: "x"
                source: "y"
                status: approved
                properties:
                  maximun: "50.00"
                """;
        RuleFile.FormatException e = assertThrows(RuleFile.FormatException.class, () -> RuleFile.parse(text, "r.yaml"));
        assertTrue(e.getMessage().contains("line 5"), e.getMessage());
        assertTrue(e.getMessage().contains("maximun"), e.getMessage());
    }

    @Test
    void rejectsAnUnknownStatus() {
        String text = "id: \"x\"\nsource: \"y\"\nstatus: approve\n";
        RuleFile.FormatException e = assertThrows(RuleFile.FormatException.class, () -> RuleFile.parse(text, "r.yaml"));
        assertTrue(e.getMessage().contains("draft, approved, bug or unknown"), e.getMessage());
    }

    @Test
    void rejectsAnExampleWithoutAResult() {
        String text = "id: \"x\"\nsource: \"y\"\nstatus: draft\nexamples:\n  - inputs: {a: \"1\"}\n";
        assertThrows(RuleFile.FormatException.class, () -> RuleFile.parse(text, "r.yaml"));
    }

    @Test
    void fileNameIsSafe() {
        assertEquals("demo.Fees.wireFee_BigDecimal_.yaml", RuleFile.fileName(RuleFixtures.FEE_ID));
    }
}
