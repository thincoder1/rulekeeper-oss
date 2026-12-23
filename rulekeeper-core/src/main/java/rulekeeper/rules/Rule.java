package rulekeeper.rules;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * One money rule: the recorded behavior of one method, plus a person's decision about it.
 *
 * <p>Examples are always recorded by running the code, never written by AI. A rule only becomes a
 * check once a person sets its status to {@link Status#APPROVED} or {@link Status#UNKNOWN}.
 *
 * @param id         method id, for example {@code minibank.money.FeeCalculator.wireTransferFee(BigDecimal)}
 * @param source     source location when the examples were recorded, for example {@code minibank/money/FeeCalculator.java:31}
 * @param status     the person's decision
 * @param sentence   the rule in plain English, or empty
 * @param decision   who decided, when, and why
 * @param proposal   who proposed the sentence and properties (an AI guess), with its sources; empty if none
 * @param properties a few fixed properties every example must have
 * @param examples   recorded inputs and results
 */
public record Rule(String id, String source, Status status, String sentence, Decision decision,
                   Proposal proposal, Properties properties, List<Example> examples) {

    /** The only answers a person can give about a rule. */
    public enum Status {
        /** Recorded, not yet decided. Not checked. */
        DRAFT,
        /** The examples are correct. Any change to them fails the check. */
        APPROVED,
        /**
         * The examples show wrong behavior. One person's claim keeps behavior locked; only after a second,
         * different person confirms it ({@code second-approver}) does the rule stop producing checks.
         */
        BUG,
        /** Not sure. Current behavior is still locked until someone decides. */
        UNKNOWN;

        public String yaml() {
            return name().toLowerCase();
        }

        public static Status parse(String value) {
            for (Status s : values()) {
                if (s.yaml().equals(value)) {
                    return s;
                }
            }
            throw new IllegalArgumentException("status must be draft, approved, bug or unknown, not \"" + value + "\"");
        }

        /** Whether rules with this status always become generated checks. See also {@link Rule#locksBehavior()}. */
        public boolean locksBehavior() {
            return this == APPROVED || this == UNKNOWN;
        }
    }

    /**
     * Whether this rule becomes a generated check: approved and unknown rules, and bug claims that a second
     * person has not yet confirmed (maker-checker: one person alone can never unlock recorded behavior).
     */
    public boolean locksBehavior() {
        return status.locksBehavior() || awaitingSecondApprover();
    }

    /** A bug claim that a second, different person has not yet confirmed. */
    public boolean awaitingSecondApprover() {
        return status == Status.BUG && decision.secondApprover().isBlank();
    }

    /**
     * Who made the decision. Empty strings mean "not filled in".
     *
     * @param secondApprover   for {@link Status#BUG}: the different person who confirmed the claim (maker-checker);
     *                         empty while the claim awaits confirmation
     * @param secondApprovedAt date the second person confirmed the claim; empty while it awaits confirmation
     */
    public record Decision(String by, String at, String reason, String secondApprover, String secondApprovedAt) {

        public static final Decision NONE = new Decision("", "", "", "", "");
    }

    /**
     * Record of an AI proposal. A proposal is only ever a guess: it never changes the status.
     *
     * @param by       model and endpoint that made the guess, for example {@code claude-opus-5-5 via Claude API}
     * @param at       date of the guess
     * @param sources  source lines the guess is based on, each checked to exist, as {@code File.java:31: code}
     * @param rejected proposed properties dropped because the recorded examples or the source contradict them
     */
    public record Proposal(String by, String at, List<String> sources, List<String> rejected) {

        public static final Proposal NONE = new Proposal("", "", List.of(), List.of());

        public Proposal {
            sources = List.copyOf(sources);
            rejected = List.copyOf(rejected);
        }

        public boolean isEmpty() {
            return by.isBlank();
        }
    }

    /**
     * The fixed set of properties a rule may state. Each one is checked against every example.
     * Empty strings, null and false mean "not stated".
     *
     * @param rounding         rounding mode the method must use, for example {@code HALF_UP}; checked against the source
     * @param scale            every numeric result has exactly this many decimal places
     * @param minimum          no numeric result is below this
     * @param maximum          no numeric result is above this
     * @param neverNegative    no numeric result is below zero
     * @param neverDecreasesIn name of an input: when only that input goes up, the result never goes down
     */
    public record Properties(String rounding, Integer scale, String minimum, String maximum,
                             boolean neverNegative, String neverDecreasesIn) {

        public static final Properties NONE = new Properties("", null, "", "", false, "");

        public boolean isEmpty() {
            return equals(NONE);
        }
    }

    /**
     * One recorded example.
     *
     * @param inputs parameter name to value, in parameter order
     * @param result what the code returned, or {@code throws Type: message}
     * @param amount for a result of a declared type such as {@code Money}, its amount as a number; otherwise empty
     */
    public record Example(Map<String, String> inputs, String result, String amount) {

        public Example(Map<String, String> inputs, String result) {
            this(inputs, result, "");
        }

        /** The text the numeric properties are checked against. */
        public String number() {
            return amount.isEmpty() ? result : amount;
        }

        public Example {
            inputs = java.util.Collections.unmodifiableMap(new LinkedHashMap<>(inputs));
        }
    }

    public Rule withExamples(String newSource, List<Example> newExamples) {
        return new Rule(id, newSource, status, sentence, decision, proposal, properties, List.copyOf(newExamples));
    }

    public Rule withProposal(String newSentence, Proposal newProposal, Properties newProperties) {
        return new Rule(id, source, status, newSentence, decision, newProposal, newProperties, examples);
    }
}
