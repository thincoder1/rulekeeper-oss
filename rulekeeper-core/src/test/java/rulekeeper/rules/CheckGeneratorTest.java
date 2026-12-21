package rulekeeper.rules;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.File;
import java.lang.reflect.Method;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

import javax.tools.JavaCompiler;
import javax.tools.ToolProvider;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import rulekeeper.scan.MethodFinding;

class CheckGeneratorTest {

    @TempDir
    Path dir;

    /** The code under test: 1% fee, 5.00 minimum, 50.00 maximum, zero or less throws. */
    private static final String FEES = """
            package demo;

            import java.math.BigDecimal;
            import java.math.RoundingMode;

            public class Fees {
                public BigDecimal wireFee(BigDecimal amount) {
                    if (amount.signum() <= 0) {
                        throw new IllegalArgumentException("amount must be positive");
                    }
                    BigDecimal fee = amount.multiply(new BigDecimal("0.01")).setScale(2, RoundingMode.HALF_UP);
                    return fee.max(new BigDecimal("5.00")).min(new BigDecimal("50.00"));
                }
            }
            """;

    @Test
    void generatedCheckCompilesAndReproducesTheRecordedResults() throws Exception {
        Rule rule = RuleFixtures.rule(Rule.Status.APPROVED, RuleFixtures.DECIDED,
                new Rule.Properties("HALF_UP", 2, "5.00", "50.00", true, "amount"));
        CheckGenerator.Generated g = CheckGenerator.generate(rule, "fees.yaml", RuleFixtures.feeFinding());
        assertTrue(g.generated(), g.skipReason());
        assertEquals("demo/Fees_wireFee_BigDecimal_RuleCheckTest.java", g.relativePath());
        assertTrue(g.source().startsWith(CheckGenerator.MARKER));
        assertTrue(g.source().contains("// Status: approved by Ana on 2026-12-16"));

        ClassLoader loader = compile(g, FEES);
        Class<?> check = loader.loadClass("demo.Fees_wireFee_BigDecimal_RuleCheckTest");
        Method outcome = check.getDeclaredMethod("outcome", String.class);
        outcome.setAccessible(true);
        for (Rule.Example e : rule.examples()) {
            assertEquals(e.result(), outcome.invoke(null, e.inputs().get("amount")));
        }
        for (String property : List.of("scale", "minimum", "maximum", "neverNegative", "neverDecreases")) {
            Method test = check.getDeclaredMethod(property);
            test.setAccessible(true);
            var ctor = check.getDeclaredConstructor();
            ctor.setAccessible(true);
            test.invoke(ctor.newInstance());
        }
    }

    @Test
    void generatedCheckSeesAChangedResult() throws Exception {
        Rule rule = RuleFixtures.rule(Rule.Status.UNKNOWN, RuleFixtures.DECIDED, Rule.Properties.NONE);
        CheckGenerator.Generated g = CheckGenerator.generate(rule, "fees.yaml", RuleFixtures.feeFinding());
        assertTrue(g.source().contains("current behavior is locked until someone decides"));
        ClassLoader loader = compile(g, FEES.replace("\"50.00\"", "\"60.00\""));
        Method outcome = loader.loadClass("demo.Fees_wireFee_BigDecimal_RuleCheckTest").getDeclaredMethod("outcome", String.class);
        outcome.setAccessible(true);
        assertEquals("60.00", outcome.invoke(null, "9999.99"), "the recorded result was 50.00, so the check would fail");
    }

    @Test
    void draftsAndConfirmedBugsDoNotBecomeChecks() {
        Rule.Decision confirmed = new Rule.Decision("Ana", "2026-12-16", "cap is wrong", "Ben", "2026-12-17");
        for (Rule rule : List.of(RuleFixtures.rule(Rule.Status.DRAFT, Rule.Decision.NONE, Rule.Properties.NONE),
                RuleFixtures.rule(Rule.Status.BUG, confirmed, Rule.Properties.NONE))) {
            CheckGenerator.Generated g = CheckGenerator.generate(rule, "f.yaml", RuleFixtures.feeFinding());
            assertFalse(g.generated());
            assertNull(g.source());
        }
    }

    @Test
    void anUnconfirmedBugClaimStillLocksBehavior() {
        CheckGenerator.Generated g = CheckGenerator.generate(
                RuleFixtures.rule(Rule.Status.BUG, RuleFixtures.DECIDED, Rule.Properties.NONE), "f.yaml", RuleFixtures.feeFinding());
        assertTrue(g.generated());
        assertTrue(g.source().contains("awaiting a second, different approver"), g.source());
    }

    @Test
    void privateMethodsAndUnsupportedTypesAreSkippedWithAReason() {
        Rule rule = RuleFixtures.rule(Rule.Status.APPROVED, RuleFixtures.DECIDED, Rule.Properties.NONE);
        MethodFinding privateMethod = RuleFixtures.finding("demo.Fees", "wireFee", false, true, List.of(),
                new MethodFinding.Param("BigDecimal", "amount"));
        assertTrue(CheckGenerator.generate(rule, "f.yaml", privateMethod).skipReason().startsWith("private method"));

        MethodFinding enumParam = RuleFixtures.finding("demo.Fees", "wireFee", false, false, List.of(),
                new MethodFinding.Param("Currency", "currency"));
        assertTrue(CheckGenerator.generate(rule, "f.yaml", enumParam).skipReason().contains("Currency"));
    }

    @Test
    void javaStringsNeverUseUnicodeEscapes() {
        assertEquals("\"a\\\"b\\\\c\\n\\001\"", CheckGenerator.javaString("a\"b\\c\n\u0001"));
    }

    private ClassLoader compile(CheckGenerator.Generated g, String fees) throws Exception {
        Path src = dir.resolve("src");
        Path out = dir.resolve("out");
        Files.createDirectories(src.resolve("demo"));
        Files.createDirectories(out);
        Path feesFile = src.resolve("demo/Fees.java");
        Path checkFile = src.resolve(g.relativePath());
        Files.writeString(feesFile, fees);
        Files.writeString(checkFile, g.source());

        List<String> classpath = new ArrayList<>();
        for (Class<?> c : List.of(org.junit.jupiter.api.Test.class, org.junit.jupiter.params.ParameterizedTest.class,
                org.opentest4j.AssertionFailedError.class, org.apiguardian.api.API.class)) {
            classpath.add(Path.of(c.getProtectionDomain().getCodeSource().getLocation().toURI()).toString());
        }
        JavaCompiler javac = ToolProvider.getSystemJavaCompiler();
        int status = javac.run(null, null, null, "-d", out.toString(), "-cp", String.join(File.pathSeparator, classpath),
                "-Xlint:none", feesFile.toString(), checkFile.toString());
        assertEquals(0, status, "generated check must compile:\n" + g.source());
        return new URLClassLoader(new URL[]{out.toUri().toURL()}, getClass().getClassLoader());
    }
}
