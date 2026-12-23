package rulekeeper.rules;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

import rulekeeper.scan.MethodFinding;
import rulekeeper.types.TypesFile;

/**
 * Checks a rule before it is turned into a check. Everything here is computed from the rule file and
 * the source scan: no code is run and no AI is asked.
 *
 * <ul>
 *   <li>Decisions are complete: approved and unknown need who and when; bug needs a second, different person.</li>
 *   <li>Every stated property holds for every recorded example, so a rule can never claim more than the
 *       code actually does today. A rule proposed by AI that fails here is rejected.</li>
 *   <li>A stated rounding mode appears in the method's source.</li>
 * </ul>
 */
public final class RuleValidator {

    /**
     * Returns the problems found, as plain sentences. An empty list means the rule is valid.
     *
     * @param finding the scanned method the rule describes, or null if it was not found in the source
     */
    public static List<String> validate(Rule rule, MethodFinding finding) {
        return validate(rule, finding, TypesFile.NONE);
    }

    /** @param types the project's declared types; needed when the rule's inputs are parts of such a type */
    public static List<String> validate(Rule rule, MethodFinding finding, TypesFile types) {
        List<String> problems = new ArrayList<>();
        Rule.Decision d = rule.decision();
        switch (rule.status()) {
            case APPROVED, UNKNOWN -> {
                if (d.by().isBlank() || d.at().isBlank()) {
                    problems.add("status is " + rule.status().yaml() + " but decision.by and decision.at are not both filled in");
                }
            }
            case BUG -> {
                if (d.by().isBlank() || d.at().isBlank() || d.reason().isBlank()) {
                    problems.add("status is bug but decision.by, decision.at and decision.reason are not all filled in");
                }
                if (!d.secondApprover().isBlank() && d.secondApprover().trim().equalsIgnoreCase(d.by().trim())) {
                    problems.add("decision.second-approver must be a different person from decision.by");
                }
                if (!d.secondApprover().isBlank() && d.secondApprovedAt().isBlank()) {
                    problems.add("decision.second-approver is filled in but decision.second-approved-at (the date of the confirmation) is not");
                }
                if (d.secondApprover().isBlank() && !d.secondApprovedAt().isBlank()) {
                    problems.add("decision.second-approved-at is filled in but decision.second-approver is not");
                }
            }
            case DRAFT -> {
            }
        }
        if (finding == null) {
            if (rule.status() != Rule.Status.DRAFT) {
                problems.add("method not found in the source (renamed or removed?); a person must update or retire this rule");
            }
        } else if (!finding.id().equals(rule.id())) {
            problems.add("rule id does not match the scanned method " + finding.id());
        } else {
            List<String> names = types.inputNames(finding);
            for (Rule.Example e : rule.examples()) {
                List<String> keys = List.copyOf(e.inputs().keySet());
                if (!keys.equals(names) && types == TypesFile.NONE && needsTypes(keys)) {
                    problems.add("example inputs " + keys + " are parts of declared types; pass the types file with --types");
                    break;
                }
                if (!keys.equals(names)) {
                    problems.add("example inputs " + keys + " do not match the method's parameters " + names
                            + " (were parameters renamed"
                            + (types == TypesFile.NONE ? "" : ", or was the types file changed") + "? record the rule again)");
                    break;
                }
            }
        }
        if (rule.locksBehavior() && rule.examples().isEmpty()) {
            problems.add("rule has no examples, so its check could never fail");
        }
        problems.addAll(propertyProblems(rule, finding));
        if (finding != null && types.returned(finding) != null && checksNumbers(rule.properties()) && !rule.examples().isEmpty()
                && rule.examples().stream().allMatch(e -> number(e.number()) == null)) {
            problems.add("the stated properties are about numbers, but no recorded result is one, so they would check nothing; "
                    + "name the amount of " + types.returned(finding).simpleName() + " in the types file and record the rule again");
        }
        return problems;
    }

    private static boolean needsTypes(List<String> keys) {
        return keys.stream().anyMatch(k -> k.contains(".") || k.equals(TypesFile.RECEIVER));
    }

    private static boolean checksNumbers(Rule.Properties p) {
        return p.scale() != null || !p.minimum().isEmpty() || !p.maximum().isEmpty() || p.neverNegative() || !p.neverDecreasesIn().isEmpty();
    }

    /** Problems with the stated properties only. Used on its own to reject AI-proposed properties. */
    public static List<String> propertyProblems(Rule rule, MethodFinding finding) {
        List<String> problems = new ArrayList<>();
        Rule.Properties p = rule.properties();
        if (!p.rounding().isEmpty()) {
            if (!List.of("UP", "DOWN", "CEILING", "FLOOR", "HALF_UP", "HALF_DOWN", "HALF_EVEN", "UNNECESSARY").contains(p.rounding())) {
                problems.add("properties.rounding \"" + p.rounding() + "\" is not a java.math.RoundingMode");
            } else if (finding != null && !usesRounding(finding, p.rounding())) {
                problems.add("properties.rounding is " + p.rounding() + " but neither the method's source nor a method of the same class it calls uses RoundingMode." + p.rounding());
            }
        }
        BigDecimal min = decimal(p.minimum(), "minimum", problems);
        BigDecimal max = decimal(p.maximum(), "maximum", problems);
        if (!p.neverDecreasesIn().isEmpty() && !rule.examples().isEmpty()
                && !rule.examples().get(0).inputs().containsKey(p.neverDecreasesIn())) {
            problems.add("properties.never-decreases-in names \"" + p.neverDecreasesIn() + "\", which is not an input");
        }
        for (Rule.Example e : rule.examples()) {
            BigDecimal r = number(e.number());
            if (r == null) {
                continue;
            }
            String where = " (example " + describe(e) + ")";
            if (p.scale() != null && r.scale() != p.scale()) {
                problems.add("properties.scale is " + p.scale() + " but result " + e.result() + " has " + r.scale() + " decimal places" + where);
            }
            if (min != null && r.compareTo(min) < 0) {
                problems.add("properties.minimum is " + p.minimum() + " but result is " + e.result() + where);
            }
            if (max != null && r.compareTo(max) > 0) {
                problems.add("properties.maximum is " + p.maximum() + " but result is " + e.result() + where);
            }
            if (p.neverNegative() && r.signum() < 0) {
                problems.add("properties.never-negative is true but result is " + e.result() + where);
            }
        }
        if (!p.neverDecreasesIn().isEmpty()) {
            problems.addAll(monotonicProblems(rule.examples(), p.neverDecreasesIn()));
        }
        return problems;
    }

    /**
     * Groups examples whose other inputs are equal, sorts each group by the named input, and reports every
     * place where the result goes down. Rows where the input or the result is not a number are ignored.
     */
    static List<String> monotonicProblems(List<Rule.Example> examples, String input) {
        Map<String, TreeMap<BigDecimal, Rule.Example>> groups = new LinkedHashMap<>();
        for (Rule.Example e : examples) {
            BigDecimal x = number(e.inputs().get(input));
            if (x == null || number(e.number()) == null) {
                continue;
            }
            Map<String, String> others = new LinkedHashMap<>(e.inputs());
            others.remove(input);
            groups.computeIfAbsent(others.toString(), k -> new TreeMap<>()).putIfAbsent(x, e);
        }
        List<String> problems = new ArrayList<>();
        for (TreeMap<BigDecimal, Rule.Example> group : groups.values()) {
            Rule.Example previous = null;
            for (Rule.Example e : group.values()) {
                if (previous != null && number(e.number()).compareTo(number(previous.number())) < 0) {
                    problems.add("properties.never-decreases-in is " + input + " but the result goes down from "
                            + previous.result() + " (" + describe(previous) + ") to " + e.result() + " (" + describe(e) + ")");
                }
                previous = e;
            }
        }
        return problems;
    }

    private static BigDecimal decimal(String value, String name, List<String> problems) {
        if (value.isEmpty()) {
            return null;
        }
        BigDecimal d = number(value);
        if (d == null) {
            problems.add("properties." + name + " must be a number, not \"" + value + "\"");
        }
        return d;
    }

    /** The value as a number, or null if it is not one (for example a thrown exception or a date). */
    static BigDecimal number(String value) {
        if (value == null || value.isEmpty()) {
            return null;
        }
        try {
            return new BigDecimal(value);
        } catch (NumberFormatException e) {
            return null;
        }
    }

    private static String describe(Rule.Example e) {
        StringBuilder s = new StringBuilder();
        e.inputs().forEach((k, v) -> s.append(s.isEmpty() ? "" : ", ").append(k).append('=').append(v));
        return s.toString();
    }

    private RuleValidator() {
    }

    /** Whether the method's source uses this rounding mode, itself or through a method of the same class it calls. */
    private static boolean usesRounding(MethodFinding finding, String mode) {
        String signal = "RoundingMode." + mode;
        return finding.moneySignals().stream().anyMatch(s -> s.equals(signal) || s.startsWith(signal + " via "));
    }
}
