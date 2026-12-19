package rulekeeper.ai.claude;

import com.fasterxml.jackson.databind.ObjectMapper;

import rulekeeper.propose.Proposal;
import rulekeeper.propose.ProposalSpec;

/** Parses Claude's JSON answer; the instructions, schema and interpretation live in {@link ProposalSpec}. */
final class ProposalFormat {

    /** Turns the model's JSON answer into a {@link Proposal}. Malformed answers become a declined proposal. */
    static Proposal parse(String json, String model) {
        Object answer;
        try {
            answer = new ObjectMapper().readValue(json, Object.class);
        } catch (Exception e) {
            return Proposal.declined("the answer was not valid JSON");
        }
        return ProposalSpec.fromAnswer(answer, model);
    }

    private ProposalFormat() {
    }
}
