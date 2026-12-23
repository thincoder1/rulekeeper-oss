package rulekeeper.sample;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.net.URL;
import java.net.URLClassLoader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import javax.tools.JavaCompiler;
import javax.tools.ToolProvider;

import org.junit.jupiter.api.Test;

import rulekeeper.report.ReportWriter;
import rulekeeper.scan.CallTracer;
import rulekeeper.scan.MethodFinding;
import rulekeeper.scan.MoneyScanner;
import rulekeeper.types.TypesFile;

class BehaviorSamplerTest {

    private static final String SOURCE_V1 = """
            package fixture;

            import java.math.BigDecimal;
            import java.math.RoundingMode;

            public class Wire {
                public BigDecimal fee(BigDecimal amount) {
                    if (amount.signum() <= 0) {
                        throw new IllegalArgumentException("amount must be positive");
                    }
                    BigDecimal fee = amount.multiply(new BigDecimal("0.005")).setScale(2, RoundingMode.HALF_UP);
                    return fee.max(new BigDecimal("5.00"));
                }

                public void store(BigDecimal amount) {
                    System.out.println(amount);
                }
            }
            """;

    /** Builds a project from source: returns {sourceRoot, classesDir}. */
    private static Path[] build(String source) throws Exception {
        Path root = Files.createTempDirectory("rk-sample");
        Path src = root.resolve("src");
        Path file = src.resolve("fixture/Wire.java");
        Files.createDirectories(file.getParent());
        Files.writeString(file, source, StandardCharsets.UTF_8);
        Path classes = root.resolve("classes");
        Files.createDirectories(classes);
        JavaCompiler compiler = ToolProvider.getSystemJavaCompiler();
        int status = compiler.run(null, null, null, "-d", classes.toString(), file.toString());
        assertEquals(0, status);
        return new Path[] {src, classes};
    }

    private static List<ExampleTable> sample(Path[] project) throws Exception {
        List<MethodFinding> findings = new MoneyScanner().scan(project[0]);
        try (URLClassLoader loader = new URLClassLoader(new URL[] {project[1].toUri().toURL()}, BehaviorSamplerTest.class.getClassLoader())) {
            return new BehaviorSampler(loader, 60, new ValueTypes(TypesFile.NONE, loader,
                    new CallTracer(List.of(project[0]), project[1].toString(), List.of()))).sampleAll(findings);
        }
    }

    private static ExampleTable table(List<ExampleTable> tables, String method) {
        return tables.stream().filter(t -> t.finding().methodName().equals(method)).findFirst().orElseThrow();
    }

    @Test
    void recordsResultsAndExceptions() throws Exception {
        ExampleTable fee = table(sample(build(SOURCE_V1)), "fee");
        assertTrue(fee.sampled());
        assertEquals(List.of("amount", "result"), fee.headers());
        assertTrue(fee.rows().contains(List.of("2501.00", "12.51")), "half-cent tie rounds up");
        assertTrue(fee.rows().contains(List.of("0", "throws IllegalArgumentException: amount must be positive")));
    }

    @Test
    void neverRunsMethodsWithSideEffects() throws Exception {
        ExampleTable store = table(sample(build(SOURCE_V1)), "store");
        assertFalse(store.sampled());
        assertTrue(store.skipReason().contains("touches state"));
    }

    @Test
    void diffFindsTheChangedRoundingRule() throws Exception {
        Path baseline = Files.createTempDirectory("rk-base");
        Path current = Files.createTempDirectory("rk-current");
        ReportWriter.write(baseline, new MoneyScanner().scan(build(SOURCE_V1)[0]), sample(build(SOURCE_V1)));
        Path[] changedProject = build(SOURCE_V1.replace("HALF_UP", "HALF_EVEN"));
        ReportWriter.write(current, new MoneyScanner().scan(changedProject[0]), sample(changedProject));

        BehaviorDiff.Result result = BehaviorDiff.compare(baseline.resolve("examples"), current.resolve("examples"));
        assertTrue(result.hasChanges());
        BehaviorDiff.Change change = result.changes().stream()
                .filter(c -> c.inputs().equals("amount=2501.00")).findFirst().orElseThrow();
        assertEquals("12.51", change.before());
        assertEquals("12.50", change.after());
        assertEquals("fixture.Wire.fee(BigDecimal)", change.methodId());
    }

    @Test
    void identicalRunsShowNoChanges() throws Exception {
        Path first = Files.createTempDirectory("rk-a");
        Path second = Files.createTempDirectory("rk-b");
        Path[] project = build(SOURCE_V1);
        List<MethodFinding> findings = new MoneyScanner().scan(project[0]);
        ReportWriter.write(first, findings, sample(project));
        ReportWriter.write(second, findings, sample(project));
        assertFalse(BehaviorDiff.compare(first.resolve("examples"), second.resolve("examples")).hasChanges());
    }

    private static final String SERIALIZATION_ONLY = """
            package fixture;

            import java.math.BigDecimal;

            public class Wire {
                private final String currency;

                private Wire() {
                    this.currency = null;
                }

                public Wire(String currency) {
                    this.currency = currency;
                }

                public BigDecimal fee(BigDecimal amount) {
                    return amount.multiply(new BigDecimal("0.005"));
                }
            }
            """;

    @Test
    void doesNotRunOnObjectsMadeThroughAPrivateConstructor() throws Exception {
        ExampleTable fee = table(sample(build(SERIALIZATION_ONLY)), "fee");
        assertFalse(fee.sampled());
        assertEquals("not run: needs an object that cannot be created without arguments", fee.skipReason());
    }

    private static final String UNPRINTABLE = """
            package fixture;

            import java.math.BigDecimal;

            public class Wire {
                public static Object fee(BigDecimal amount) {
                    return new Object() {
                        @Override
                        public String toString() {
                            throw new IllegalStateException("broken toString");
                        }
                    };
                }
            }
            """;

    @Test
    void recordsAResultThatCannotBePrintedInsteadOfFailing() throws Exception {
        List<ExampleTable> tables = sample(build(UNPRINTABLE));
        ExampleTable fee = table(tables, "fee");
        assertTrue(fee.sampled(), String.valueOf(fee.skipReason()));
        assertTrue(fee.rows().stream().allMatch(r -> r.get(1).equals("result cannot be printed: IllegalStateException")));
    }
}
