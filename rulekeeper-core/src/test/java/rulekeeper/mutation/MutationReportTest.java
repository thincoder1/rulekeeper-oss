package rulekeeper.mutation;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import rulekeeper.rules.Rule;
import rulekeeper.scan.MethodFinding;

class MutationReportTest {

    @TempDir
    Path dir;

    private static final String CHECK = "Fees_wireFee_BigDecimal_RuleCheckTest";
    private static final String OTHER_CHECK = "Fees_fixedFee_BigDecimal_RuleCheckTest";

    private static MethodFinding finding(String method, int line) {
        return new MethodFinding("demo/Fees.java", line, "demo.Fees", method,
                List.of(new MethodFinding.Param("BigDecimal", "amount")), "BigDecimal", false, false, true,
                MethodFinding.Category.PURE_CALCULATION, List.of("BigDecimal"), List.of(), List.of(), List.of());
    }

    private static Rule rule(String id, Rule.Status status) {
        return new Rule(id, "demo/Fees.java:10", status, "", new Rule.Decision("a person", "2026-12-19", "", "", ""),
                Rule.Proposal.NONE, Rule.Properties.NONE, List.of());
    }

    /** wireFee (lines 10-20, unknown rule), fixedFee (30-35, unknown rule), helper round (40-44, no rule). */
    private static List<MutationReport.Method> methods() {
        MethodFinding wire = finding("wireFee", 10);
        MethodFinding fixed = finding("fixedFee", 30);
        MethodFinding round = finding("round", 40);
        return List.of(
                new MutationReport.Method(wire, 10, 20, rule(wire.id(), Rule.Status.UNKNOWN)),
                new MutationReport.Method(fixed, 30, 35, rule(fixed.id(), Rule.Status.UNKNOWN)),
                new MutationReport.Method(round, 40, 44, null));
    }

    private static String test(String cls, String method) {
        return "demo." + cls + ".[engine:junit-jupiter]/[class:demo." + cls + "]/[method:" + method + "()]";
    }

    private static String template(String cls) {
        return "demo." + cls + ".[engine:junit-jupiter]/[class:demo." + cls
                + "]/[test-template:givesRecordedResult(java.lang.String, java.lang.String)]/[test-template-invocation:#3]";
    }

    private static String mutation(String status, String method, int line, String description, String killing, String succeeding) {
        return "<mutation detected='" + status.equals("KILLED") + "' status='" + status + "' numberOfTestsRun='2'>"
                + "<sourceFile>Fees.java</sourceFile><mutatedClass>demo.Fees</mutatedClass><mutatedMethod>" + method
                + "</mutatedMethod><methodDescription>(Ljava/math/BigDecimal;)Ljava/math/BigDecimal;</methodDescription>"
                + "<lineNumber>" + line + "</lineNumber><mutator>m</mutator><description>" + description + "</description>"
                + (killing.isEmpty() ? "" : "<killingTests>" + killing + "</killingTests>")
                + (succeeding.isEmpty() ? "" : "<succeedingTests>" + succeeding + "</succeedingTests>") + "</mutation>";
    }

    private Path report(String... mutations) throws IOException {
        Path file = dir.resolve("mutations.xml");
        Files.writeString(file, "<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n<mutations partial=\"false\">"
                + String.join("", mutations) + "</mutations>");
        return file;
    }

    @Test
    void judgesEachMethodAndEachCheck() throws Exception {
        String examples = template(CHECK);
        String scale = test(CHECK, "scale");
        List<MutationReport.Mutant> mutants = MutationReport.readPit(report(
                mutation("KILLED", "wireFee", 12, "changed conditional boundary", examples, scale),
                mutation("SURVIVED", "wireFee", 14, "Substituted 2 with 3", "", examples + "|" + scale),
                mutation("KILLED", "wireFee", 19, "replaced return value with null for demo/Fees::wireFee", scale + "|" + examples, ""),
                // fixedFee: its checks only ever notice the trivial null mutant
                mutation("KILLED", "fixedFee", 34, "replaced return value with null for demo/Fees::fixedFee", template(OTHER_CHECK), ""),
                mutation("SURVIVED", "fixedFee", 32, "negated conditional", "", template(OTHER_CHECK)),
                // helper reached through wireFee's checks
                mutation("KILLED", "round", 42, "Substituted 2 with 3", examples, ""),
                mutation("SURVIVED", "unscanned", 90, "negated conditional", "", "")));

        MutationReport.Result r = MutationReport.analyze(methods(), mutants, null);

        assertFalse(r.passed());
        assertEquals(1, r.problems().size());
        assertTrue(r.problems().get(0).startsWith("demo.Fees.fixedFee(BigDecimal): the generated checks noticed none of 1"),
                r.problems().toString());

        MutationReport.MethodResult wire = r.methods().stream().filter(m -> m.id().contains("wireFee")).findFirst().orElseThrow();
        assertEquals(2, wire.realMutants(), "the null-return mutant is not counted");
        assertEquals(1, wire.realNoticed());
        assertEquals(1, wire.trivialMutants());
        assertEquals(14, wire.notNoticed().get(0).line());

        MutationReport.MethodResult round = r.methods().stream().filter(m -> m.id().contains("round")).findFirst().orElseThrow();
        assertTrue(round.coverage().contains("reached through the checks of `wireFee`"), round.coverage());
        assertFalse(round.problem());

        assertTrue(r.warnings().stream().anyMatch(w -> w.startsWith(CHECK + ".scale ran against 2 changes and noticed none")),
                r.warnings().toString());
        assertFalse(r.warnings().stream().anyMatch(w -> w.startsWith(CHECK + ".givesRecordedResult")), r.warnings().toString());
        assertEquals(1, r.mutantsOutsideScope());

        String md = MutationReport.markdown(r, "test");
        assertTrue(md.contains("**Result: FAILED**"), md);
        assertTrue(md.contains("line 14: Substituted 2 with 3"), md);
    }

    @Test
    void judgesOnlyMethodsTheChangeTouches() throws Exception {
        List<MutationReport.Mutant> mutants = MutationReport.readPit(report(
                mutation("SURVIVED", "fixedFee", 32, "negated conditional", "", template(OTHER_CHECK)),
                mutation("KILLED", "wireFee", 12, "changed conditional boundary", template(CHECK), "")));
        ChangedLines change = ChangedLines.parse("""
                diff --git a/src/main/java/demo/Fees.java b/src/main/java/demo/Fees.java
                --- a/src/main/java/demo/Fees.java
                +++ b/src/main/java/demo/Fees.java
                @@ -12 +12 @@ public class Fees {
                -        if (amount.compareTo(LIMIT) < 0) {
                +        if (amount.compareTo(LIMIT) <= 0) {
                """);
        MutationReport.Result r = MutationReport.analyze(methods(), mutants, change);
        assertTrue(r.passed(), "fixedFee's weak checks are not judged: the change did not touch it");
        assertEquals(List.of("demo.Fees.wireFee(BigDecimal)"), r.methods().stream().map(MutationReport.MethodResult::id).toList());
        assertEquals(1, r.mutantsOutsideScope());
        assertEquals(List.of("demo.Fees"), MutationReport.targets(methods(), change));
        assertEquals(List.of(), MutationReport.targets(methods(), ChangedLines.parse("@@ -1 +1 @@\n")));
    }

    @Test
    void readsChangedLines() {
        ChangedLines change = ChangedLines.parse("""
                --- a/minibank-demo/src/main/java/demo/Fees.java
                +++ b/minibank-demo/src/main/java/demo/Fees.java
                @@ -10,2 +10,3 @@
                @@ -30,4 +31,0 @@
                --- a/demo/Old.java
                +++ /dev/null
                @@ -1,5 +0,0 @@
                """);
        assertTrue(change.touches("demo/Fees.java", 1, 10));
        assertTrue(change.touches("demo/Fees.java", 12, 20));
        assertFalse(change.touches("demo/Fees.java", 13, 30));
        assertTrue(change.touches("demo/Fees.java", 31, 31), "a deletion touches the line where it was");
        assertFalse(change.touches("other/Fees.java", 1, 100));
        assertFalse(change.touches("demo/Old.java", 1, 100), "deleted files have no lines left to check");
        assertTrue(ChangedLines.parse("").isEmpty());
    }

    @Test
    void refusesReportsWithADoctype() throws Exception {
        Path file = dir.resolve("evil.xml");
        Files.writeString(file, "<?xml version=\"1.0\"?><!DOCTYPE m [<!ENTITY x SYSTEM \"file:///etc/passwd\">]><mutations>&x;</mutations>");
        assertThrows(IOException.class, () -> MutationReport.readPit(file));
    }
}
