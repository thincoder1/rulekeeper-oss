package rulekeeper.rules;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import rulekeeper.sample.ExampleTable;

class RuleDrafterTest {

    @TempDir
    Path rules;

    private static ExampleTable table(String result) {
        return new ExampleTable(RuleFixtures.feeFinding(), List.of("amount", "result"),
                List.of(List.of("1.00", result)), null);
    }

    @Test
    void createsADraftForEachSampledMethodAndListsTheRest() throws Exception {
        ExampleTable skipped = ExampleTable.skipped(RuleFixtures.finding("demo.Jobs", "post", false, false, List.of()),
                "not run: touches state or external systems");
        RuleDrafter.Result result = RuleDrafter.draft(rules, List.of(table("5.00"), skipped));
        assertEquals(List.of(RuleFixtures.FEE_ID), result.created());
        assertEquals(1, result.notSampled().size());
        Rule rule = RuleFile.read(rules.resolve(RuleFile.fileName(RuleFixtures.FEE_ID)));
        assertEquals(Rule.Status.DRAFT, rule.status());
        assertEquals("5.00", rule.examples().get(0).result());
    }

    @Test
    void refreshesDraftsButNeverTouchesDecidedRules() throws Exception {
        RuleDrafter.draft(rules, List.of(table("5.00")));
        Path file = rules.resolve(RuleFile.fileName(RuleFixtures.FEE_ID));

        RuleDrafter.Result refreshed = RuleDrafter.draft(rules, List.of(table("6.00")));
        assertEquals(List.of(RuleFixtures.FEE_ID), refreshed.refreshed());
        assertEquals("6.00", RuleFile.read(file).examples().get(0).result());

        Files.writeString(file, Files.readString(file).replace("status: draft", "status: approved"));
        String before = Files.readString(file);
        RuleDrafter.Result decided = RuleDrafter.draft(rules, List.of(table("7.00")));
        assertEquals(List.of(RuleFixtures.FEE_ID), decided.decidedUntouched());
        assertEquals(before, Files.readString(file));
    }

    @Test
    void reportsRulesWhoseMethodWasNotFound() throws Exception {
        RuleDrafter.draft(rules, List.of(table("5.00")));
        RuleDrafter.Result result = RuleDrafter.draft(rules, List.of());
        assertTrue(result.noLongerFound().contains(RuleFixtures.FEE_ID + ": method not found"));
    }
}
