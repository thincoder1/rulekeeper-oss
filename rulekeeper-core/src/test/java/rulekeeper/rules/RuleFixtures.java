package rulekeeper.rules;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import rulekeeper.scan.MethodFinding;

/** Small builders shared by the rule tests. */
final class RuleFixtures {

    static final String FEE_ID = "demo.Fees.wireFee(BigDecimal)";

    static MethodFinding finding(String binaryClass, String method, boolean isStatic, boolean isPrivate,
                                 List<String> signals, MethodFinding.Param... params) {
        return new MethodFinding("demo/Fees.java", 10, binaryClass, method, List.of(params), "BigDecimal", isStatic,
                isPrivate, true, MethodFinding.Category.PURE_CALCULATION, signals, List.of(), List.of(), List.of());
    }

    static MethodFinding feeFinding() {
        return finding("demo.Fees", "wireFee", false, false, List.of("BigDecimal", "RoundingMode.HALF_UP"),
                new MethodFinding.Param("BigDecimal", "amount"));
    }

    static Rule.Example example(String result, String... nameValuePairs) {
        Map<String, String> inputs = new LinkedHashMap<>();
        for (int i = 0; i < nameValuePairs.length; i += 2) {
            inputs.put(nameValuePairs[i], nameValuePairs[i + 1]);
        }
        return new Rule.Example(inputs, result);
    }

    /** Wire fee rule: 1% with a 5.00 minimum and 50.00 maximum; zero or less throws. */
    static List<Rule.Example> feeExamples() {
        List<Rule.Example> examples = new ArrayList<>();
        examples.add(example("throws IllegalArgumentException: amount must be positive", "amount", "0"));
        examples.add(example("5.00", "amount", "1.00"));
        examples.add(example("5.00", "amount", "500.00"));
        examples.add(example("10.00", "amount", "1000.00"));
        examples.add(example("50.00", "amount", "9999.99"));
        return examples;
    }

    static Rule rule(Rule.Status status, Rule.Decision decision, Rule.Properties properties) {
        return new Rule(FEE_ID, "demo/Fees.java:10", status, "", decision, Rule.Proposal.NONE, properties, feeExamples());
    }

    static final Rule.Decision DECIDED = new Rule.Decision("Ana", "2026-12-16", "matches the fee schedule", "", "");

    private RuleFixtures() {
    }
}
