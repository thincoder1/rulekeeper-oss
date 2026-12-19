package rulekeeper.ai.gemini;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;

import org.junit.jupiter.api.Test;

import com.google.genai.types.FinishReason;

import rulekeeper.propose.Proposal;
import rulekeeper.rules.Rule;

/** Offline tests: no request is sent to the API. */
class GeminiRuleProposerTest {

    @Test
    void readsAFinishedAnswer() {
        String json = """
                {"sentence": "Fee is 1%.", "sources": [{"line": 14, "quote": "setScale(2, RoundingMode.HALF_UP)"}],
                 "rounding": "HALF_UP", "scale": 2, "minimum": "5.00", "maximum": "", "never_negative": true,
                 "never_decreases_in": "amount"}""";
        Proposal p = GeminiRuleProposer.answer("", "STOP", json, "gemini-3.8-flash-001");
        assertNull(p.declined());
        assertEquals("gemini-3.8-flash-001", p.model());
        assertEquals(List.of(new Proposal.Source(14, "setScale(2, RoundingMode.HALF_UP)")), p.sources());
        assertEquals(new Rule.Properties("HALF_UP", 2, "5.00", "", true, "amount"), p.properties());
    }

    @Test
    void blockedSafetyStoppedAndCutOffAnswersAreDeclined() {
        assertEquals("STOP", new FinishReason(FinishReason.Known.STOP).toString());
        assertTrue(GeminiRuleProposer.answer("SAFETY", "", "", "m").declined().contains("blocked"));
        assertTrue(GeminiRuleProposer.answer("", "SAFETY", "", "m").declined().contains("SAFETY"));
        assertTrue(GeminiRuleProposer.answer("", "MAX_TOKENS", "{", "m").declined().contains("cut off"));
        assertTrue(GeminiRuleProposer.answer("", "", "", "m").declined().contains("no reason given"));
        assertTrue(GeminiRuleProposer.answer("", "STOP", "not json", "m").declined().contains("not valid JSON"));
    }

    @Test
    void registersAsGemini() {
        List<String> found = java.util.ServiceLoader.load(rulekeeper.propose.RuleProposer.Factory.class).stream()
                .map(p -> p.get().name()).toList();
        assertEquals(List.of("gemini"), found);
    }
}
