package rulekeeper.ai.claude;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

import com.anthropic.models.messages.StopReason;

import rulekeeper.propose.Proposal;
import rulekeeper.rules.Rule;

/** Offline tests: no request is sent to the API. */
class ClaudeRuleProposerTest {

    @Test
    void parsesAWellFormedAnswer() {
        String json = """
                {"sentence": "Fee is 1%.", "sources": [{"line": 14, "quote": "setScale(2, RoundingMode.HALF_UP)"}],
                 "rounding": "HALF_UP", "scale": 2, "minimum": "5.00", "maximum": "", "never_negative": true,
                 "never_decreases_in": "amount"}""";
        Proposal p = ProposalFormat.parse(json, "claude-opus-5-5");
        assertNull(p.declined());
        assertEquals("Fee is 1%.", p.sentence());
        assertEquals("claude-opus-5-5", p.model());
        assertEquals(List.of(new Proposal.Source(14, "setScale(2, RoundingMode.HALF_UP)")), p.sources());
        assertEquals(new Rule.Properties("HALF_UP", 2, "5.00", "", true, "amount"), p.properties());
    }

    @Test
    void aNegativeScaleMeansNoScale() {
        Proposal p = ProposalFormat.parse("{\"sentence\": \"x\", \"scale\": -1}", "m");
        assertNull(p.properties().scale());
    }

    @Test
    void malformedAnswersAreDeclinedNotGuessed() {
        assertTrue(ProposalFormat.parse("not json", "m").declined().contains("not valid JSON"));
        assertTrue(ProposalFormat.parse("[1, 2]", "m").declined().contains("not a JSON object"));
    }

    @Test
    void refusalsAndCutOffAnswersBecomeDeclined() {
        assertEquals(StopReason.REFUSAL.toString(), "refusal");
        assertEquals(StopReason.MAX_TOKENS.toString(), "max_tokens");
        assertTrue(ClaudeRuleProposer.answer("refusal", "", "m").declined().contains("declined"));
        assertTrue(ClaudeRuleProposer.answer("max_tokens", "{", "m").declined().contains("cut off"));
        assertNull(ClaudeRuleProposer.answer("end_turn", "{\"sentence\": \"x\"}", "m").declined());
    }

    @Test
    void schemaIsStrict() {
        Map<String, Object> schema = rulekeeper.propose.ProposalSpec.schema();
        assertEquals(false, schema.get("additionalProperties"));
        @SuppressWarnings("unchecked")
        Map<String, Object> properties = (Map<String, Object>) schema.get("properties");
        assertEquals(properties.keySet().stream().toList(), schema.get("required"));
    }

    @Test
    void registersAsClaude() {
        assertEquals("claude", new ClaudeRuleProposer.Factory().name());
        List<String> found = java.util.ServiceLoader.load(rulekeeper.propose.RuleProposer.Factory.class).stream()
                .map(p -> p.get().name()).toList();
        assertEquals(List.of("claude"), found, "the CLI finds the adapter through META-INF/services");
    }
}
