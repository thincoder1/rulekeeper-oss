package rulekeeper.sample;

import java.util.List;

import rulekeeper.scan.MethodFinding;

/**
 * Recorded behavior of one method: input columns plus the result the code actually produced.
 * A table is a draft until a person approves it as a rule.
 *
 * @param finding    the method this table describes
 * @param headers    parameter names, then "result"
 * @param rows       one row per case, values formatted as strings
 * @param skipReason why the method was not run, or null if it was sampled
 */
public record ExampleTable(MethodFinding finding, List<String> headers, List<List<String>> rows, String skipReason) {

    public boolean sampled() {
        return skipReason == null;
    }

    public static ExampleTable skipped(MethodFinding finding, String reason) {
        return new ExampleTable(finding, List.of(), List.of(), reason);
    }
}
