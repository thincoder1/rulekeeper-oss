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
 * @param properties a few fixed properties every example must have
 * @param examples   recorded inputs and results
 */
public record Rule(String id, String source, Status status, String sentence, Decision decision,
                   Properties properties, List<Example> examples) {

    /** The only answers a person can give about a rule. */
    public enum Status {
        /** Recorded, not yet decided. Not checked. */
        DRAFT,
        /** The examples are correct. Any change to them fails the check. */
        APPROVED,
        /** The examples show wrong behavior. Needs a second approver. Not checked until fixed. */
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

        /** Whether rules with this status become generated checks. */
        public boolean locksBehavior() {
            return this == APPROVED || this == UNKNOWN;
        }
    }

    /**
     * Who made the decision. Empty strings mean "not filled in".
     *
     * @param secondApprover required when the status is {@link Status#BUG} (maker-checker)
     */
    public record Decision(String by, String at, String reason, String secondApprover) {

        public static final Decision NONE = new Decision("", "", "", "");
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
     */
    public record Example(Map<String, String> inputs, String result) {

        public Example {
            inputs = java.util.Collections.unmodifiableMap(new LinkedHashMap<>(inputs));
        }
    }

    public Rule withExamples(String newSource, List<Example> newExamples) {
        return new Rule(id, newSource, status, sentence, decision, properties, List.copyOf(newExamples));
    }
}
