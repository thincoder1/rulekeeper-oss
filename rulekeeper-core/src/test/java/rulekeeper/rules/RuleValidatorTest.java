package rulekeeper.rules;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;

import org.junit.jupiter.api.Test;

class RuleValidatorTest {

    @Test
    void acceptsADecidedRuleWhosePropertiesHold() {
        Rule rule = RuleFixtures.rule(Rule.Status.APPROVED, RuleFixtures.DECIDED,
                new Rule.Properties("HALF_UP", 2, "5.00", "50.00", true, "amount"));
        assertEquals(List.of(), RuleValidator.validate(rule, RuleFixtures.feeFinding()));
    }

    @Test
    void approvedNeedsWhoAndWhen() {
        Rule rule = RuleFixtures.rule(Rule.Status.APPROVED, Rule.Decision.NONE, Rule.Properties.NONE);
        assertTrue(only(RuleValidator.validate(rule, RuleFixtures.feeFinding())).contains("decision.by and decision.at"));
    }

    @Test
    void bugNeedsASecondDifferentApprover() {
        Rule claimed = RuleFixtures.rule(Rule.Status.BUG, RuleFixtures.DECIDED, Rule.Properties.NONE);
        assertEquals(List.of(), RuleValidator.validate(claimed, RuleFixtures.feeFinding()),
                "an unconfirmed claim is valid: it waits for a second person and keeps behavior locked");
        assertTrue(claimed.awaitingSecondApprover());
        assertTrue(claimed.locksBehavior());

        Rule same = RuleFixtures.rule(Rule.Status.BUG,
                new Rule.Decision("Ana", "2026-12-16", "wrong cap", " ana "), Rule.Properties.NONE);
        assertTrue(only(RuleValidator.validate(same, RuleFixtures.feeFinding())).contains("different person"));

        Rule ok = RuleFixtures.rule(Rule.Status.BUG,
                new Rule.Decision("Ana", "2026-12-16", "wrong cap", "Ben"), Rule.Properties.NONE);
        assertEquals(List.of(), RuleValidator.validate(ok, RuleFixtures.feeFinding()));
        assertFalse(ok.locksBehavior(), "only a confirmed bug unlocks the recorded behavior");
    }

    @Test
    void rejectsPropertiesTheRecordedExamplesContradict() {
        Rule rule = RuleFixtures.rule(Rule.Status.UNKNOWN, RuleFixtures.DECIDED,
                new Rule.Properties("", 3, "6.00", "40.00", false, ""));
        List<String> problems = RuleValidator.validate(rule, RuleFixtures.feeFinding());
        assertTrue(problems.stream().anyMatch(p -> p.startsWith("properties.scale is 3")), problems.toString());
        assertTrue(problems.stream().anyMatch(p -> p.startsWith("properties.minimum is 6.00")), problems.toString());
        assertTrue(problems.stream().anyMatch(p -> p.startsWith("properties.maximum is 40.00")), problems.toString());
    }

    @Test
    void rejectsARoundingModeTheSourceDoesNotUse() {
        Rule rule = RuleFixtures.rule(Rule.Status.APPROVED, RuleFixtures.DECIDED,
                new Rule.Properties("HALF_EVEN", null, "", "", false, ""));
        assertTrue(only(RuleValidator.validate(rule, RuleFixtures.feeFinding())).contains("does not use RoundingMode.HALF_EVEN"));
    }

    @Test
    void neverDecreasesComparesOnlyRowsWhoseOtherInputsMatch() {
        List<Rule.Example> examples = List.of(
                RuleFixtures.example("10", "balance", "100", "rate", "1"),
                RuleFixtures.example("20", "balance", "200", "rate", "1"),
                RuleFixtures.example("5", "balance", "300", "rate", "0.1"),
                RuleFixtures.example("4", "balance", "400", "rate", "0.1"));
        List<String> problems = RuleValidator.monotonicProblems(examples, "balance");
        assertTrue(only(problems).contains("from 5 (balance=300, rate=0.1) to 4 (balance=400, rate=0.1)"), problems.toString());
    }

    @Test
    void aDecidedRuleWhoseMethodIsGoneIsInvalid() {
        Rule rule = RuleFixtures.rule(Rule.Status.APPROVED, RuleFixtures.DECIDED, Rule.Properties.NONE);
        assertTrue(only(RuleValidator.validate(rule, null)).contains("method not found"));
    }

    @Test
    void inputsMustMatchTheMethodParameters() {
        Rule rule = new Rule(RuleFixtures.FEE_ID, "demo/Fees.java:10", Rule.Status.APPROVED, "", RuleFixtures.DECIDED, Rule.Proposal.NONE,
                Rule.Properties.NONE, List.of(RuleFixtures.example("5.00", "amt", "1.00")));
        assertTrue(only(RuleValidator.validate(rule, RuleFixtures.feeFinding())).contains("do not match the method's parameters"));
    }

    private static String only(List<String> problems) {
        assertEquals(1, problems.size(), problems.toString());
        return problems.get(0);
    }
}
