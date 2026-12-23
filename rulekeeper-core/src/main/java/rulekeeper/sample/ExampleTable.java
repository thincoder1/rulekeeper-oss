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
 * @param amounts    for a result of a declared type, its amount as a number, one per row ("" if none); empty list if
 *                   the type declares no amount or the result is a plain value
 * @param notes      what the reader must know about how the rows were made, for example values that were left out
 */
public record ExampleTable(MethodFinding finding, List<String> headers, List<List<String>> rows, String skipReason,
                           List<String> amounts, List<String> notes) {

    public ExampleTable(MethodFinding finding, List<String> headers, List<List<String>> rows, String skipReason) {
        this(finding, headers, rows, skipReason, List.of(), List.of());
    }

    /**
     * Whether the rows say something about a rule: at least two different results that are not exceptions. A method
     * that always throws or always gives the same answer ran, but its examples prove little.
     */
    public boolean varied() {
        return sampled() && rows.stream().map(r -> r.get(r.size() - 1)).filter(r -> !r.startsWith("throws ")).distinct().count() > 1;
    }

    public boolean sampled() {
        return skipReason == null;
    }

    public static ExampleTable skipped(MethodFinding finding, String reason) {
        return new ExampleTable(finding, List.of(), List.of(), reason);
    }
}
