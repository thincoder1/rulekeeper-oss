package rulekeeper.propose;

import java.util.List;

import rulekeeper.rules.Rule;

/**
 * One guess from a proposer, before validation.
 *
 * @param sentence   the rule in one plain-English sentence, describing what the code does today
 * @param properties suggested properties from the fixed set; empty strings, null and false mean none
 * @param sources    cited source lines
 * @param model      the model that actually answered (it can differ from the one asked, after a fallback)
 * @param declined   why there is no guess (refusal, error), or null when there is one
 */
public record Proposal(String sentence, Rule.Properties properties, List<Source> sources, String model,
                       String declined) {

    public Proposal {
        sources = List.copyOf(sources);
    }

    /** A cited line: the line number in the method's file and the code the guess relies on. */
    public record Source(int line, String quote) {
    }

    public static Proposal declined(String reason) {
        return new Proposal("", Rule.Properties.NONE, List.of(), "", reason);
    }
}
