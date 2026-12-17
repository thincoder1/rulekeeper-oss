package rulekeeper.propose;

import java.nio.file.Path;
import java.util.List;
import java.util.Map;

/**
 * Something that guesses a plain-English rule and a few properties for money methods: an adapter to
 * the AI model the customer chooses (their own key, or a model on their own premises).
 *
 * <p>A proposer only ever proposes. RuleKeeper validates every guess against the recorded examples
 * and the source, drops what does not hold, and never changes a rule's status. Implementations
 * live outside {@code rulekeeper-core} so that the core keeps no third-party dependencies.
 */
public interface RuleProposer {

    /** Model and endpoint, written into each rule as {@code proposal.by}, for example {@code claude-opus-5-5 via Claude API}. */
    String describe();

    /**
     * Proposes rules for the given methods. Requests are keyed by {@link ProposalRequest#ruleId()} in the
     * result; a method the model declined or failed on is left out, and a reason may be given in
     * {@link Proposal#declined()} instead.
     *
     * @param stateDir a folder the proposer may use to resume a long-running job (for example a batch id),
     *                 so that running the command again does not pay for the same work twice
     */
    Map<String, Proposal> propose(List<ProposalRequest> requests, Path stateDir) throws Exception;

    /** Finds a proposer on the class path by name, for example {@code claude}. */
    interface Factory {

        String name();

        /** Creates the proposer from {@code --option value} pairs given on the command line. */
        RuleProposer create(Map<String, String> options);
    }
}
