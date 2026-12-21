package rulekeeper.review;

import rulekeeper.rules.Rule;

/**
 * The answers a person can give in the review screen, and what each does to a rule. Plain logic with
 * no web code, so the rules of who may decide what can be tested on their own.
 *
 * <ul>
 *   <li>keep: the examples are correct. Status {@code approved}; behavior locked.</li>
 *   <li>don't know: status {@code unknown}; behavior still locked until someone decides.</li>
 *   <li>bug: the examples show wrong behavior. Needs a reason. Until a second, different person
 *       confirms, behavior stays locked (maker-checker).</li>
 *   <li>confirm bug / not a bug: the second person's answer to someone else's bug claim. "Not a bug"
 *       turns the rule into {@code unknown}, so behavior stays locked.</li>
 * </ul>
 * Approved rules and confirmed bugs are final here; changing them needs an edit to the rule file,
 * which shows up in the change history.
 */
public final class Review {

    public enum Answer {
        KEEP("keep"), DONT_KNOW("unknown"), BUG("bug"), CONFIRM_BUG("confirm"), NOT_A_BUG("not-bug");

        private final String form;

        Answer(String form) {
            this.form = form;
        }

        public String form() {
            return form;
        }

        public static Answer parse(String value) {
            for (Answer a : values()) {
                if (a.form.equals(value)) {
                    return a;
                }
            }
            throw new IllegalArgumentException("Unknown answer: " + value);
        }
    }

    /** What the reviewer may do with this rule now. */
    public static java.util.List<Answer> allowed(Rule rule, String reviewer) {
        if (rule.status() == Rule.Status.DRAFT || rule.status() == Rule.Status.UNKNOWN) {
            return java.util.List.of(Answer.KEEP, Answer.DONT_KNOW, Answer.BUG);
        }
        if (rule.awaitingSecondApprover() && !samePerson(rule.decision().by(), reviewer)) {
            return java.util.List.of(Answer.CONFIRM_BUG, Answer.NOT_A_BUG);
        }
        return java.util.List.of();
    }

    /**
     * The rule after {@code reviewer}'s answer.
     *
     * @param sentence the rule sentence as the reviewer left it (they may correct a proposed one)
     * @throws IllegalArgumentException with a plain-English reason when the answer is not allowed
     */
    public static Rule decide(Rule rule, Answer answer, String reviewer, String today, String reason, String sentence) {
        String who = reviewer == null ? "" : reviewer.strip();
        String why = reason == null ? "" : reason.strip();
        if (who.isEmpty()) {
            throw new IllegalArgumentException("A reviewer name is required.");
        }
        if (!allowed(rule, who).contains(answer)) {
            if (rule.awaitingSecondApprover() && samePerson(rule.decision().by(), who)) {
                throw new IllegalArgumentException("You claimed this bug yourself. A second, different person must confirm or reject it.");
            }
            throw new IllegalArgumentException("This rule is " + describe(rule) + "; that answer is not possible now.");
        }
        String newSentence = sentence == null ? rule.sentence() : sentence.strip();
        return switch (answer) {
            case KEEP -> with(rule, Rule.Status.APPROVED, newSentence, new Rule.Decision(who, today, why, "", ""));
            case DONT_KNOW -> with(rule, Rule.Status.UNKNOWN, newSentence, new Rule.Decision(who, today, why, "", ""));
            case BUG -> {
                if (why.isEmpty()) {
                    throw new IllegalArgumentException("Say why the recorded behavior is wrong: a bug claim needs a reason.");
                }
                yield with(rule, Rule.Status.BUG, newSentence, new Rule.Decision(who, today, why, "", ""));
            }
            case CONFIRM_BUG -> with(rule, Rule.Status.BUG, rule.sentence(), new Rule.Decision(rule.decision().by(),
                    rule.decision().at(), rule.decision().reason(), who, today));
            case NOT_A_BUG -> {
                if (why.isEmpty()) {
                    throw new IllegalArgumentException("Say why this is not a bug.");
                }
                yield with(rule, Rule.Status.UNKNOWN, rule.sentence(), new Rule.Decision(who, today,
                        "Bug claim by " + rule.decision().by() + " (" + rule.decision().reason() + ") not confirmed: " + why, "", ""));
            }
        };
    }

    /** Status in plain words, for people. */
    public static String describe(Rule rule) {
        return switch (rule.status()) {
            case DRAFT -> "waiting for a decision";
            case APPROVED -> "kept (approved) by " + rule.decision().by();
            case UNKNOWN -> "not known yet (behavior locked) per " + rule.decision().by();
            case BUG -> rule.awaitingSecondApprover()
                    ? "claimed as a bug by " + rule.decision().by() + ", waiting for a second person (behavior still locked)"
                    : "a confirmed bug (claimed by " + rule.decision().by() + ", confirmed by " + rule.decision().secondApprover()
                            + " on " + rule.decision().secondApprovedAt() + ")";
        };
    }

    static boolean samePerson(String a, String b) {
        return a != null && b != null && a.strip().equalsIgnoreCase(b.strip());
    }

    private static Rule with(Rule r, Rule.Status status, String sentence, Rule.Decision decision) {
        return new Rule(r.id(), r.source(), status, sentence, decision, r.proposal(), r.properties(), r.examples());
    }

    private Review() {
    }
}
