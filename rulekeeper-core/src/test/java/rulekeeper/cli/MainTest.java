package rulekeeper.cli;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import javax.tools.ToolProvider;

import org.junit.jupiter.api.Test;

class MainTest {

    private static final String FEES = """
            package fixture;

            import java.math.BigDecimal;
            import java.math.RoundingMode;

            public class Fees {
                public static BigDecimal wireFee(BigDecimal amount) {
                    return amount.multiply(new BigDecimal("0.005")).setScale(2, RoundingMode.%s);
                }
            }
            """;

    @Test
    void helpNamesEveryCommand() throws Exception {
        String source = Files.readString(Path.of("src/main/java/rulekeeper/cli/Main.java"));
        Matcher m = Pattern.compile("case \"([a-z-]+)\" ->").matcher(source);
        List<String> commands = new ArrayList<>();
        while (m.find()) {
            commands.add(m.group(1));
        }
        assertEquals(12, commands.size(), commands.toString());
        for (String command : commands) {
            assertTrue(Main.usage().contains("rulekeeper " + command + " "), "help is missing " + command);
        }
    }

    @Test
    void exitCodesForHelpAndMistakes() {
        assertEquals(0, Main.run(new String[] {"--help"}));
        assertEquals(2, Main.run(new String[0]), "no command is a usage error");
        assertEquals(2, Main.run(new String[] {"no-such-command"}));
        assertEquals(2, Main.run(new String[] {"scan"}), "a missing required option is a usage error");
    }

    /** Builds the fixture with the given rounding mode: returns {sourceRoot, classesDir}. */
    private static Path[] build(String roundingMode) throws Exception {
        Path root = Files.createTempDirectory("rk-cli");
        Path file = root.resolve("src/fixture/Fees.java");
        Files.createDirectories(file.getParent());
        Files.writeString(file, FEES.formatted(roundingMode), StandardCharsets.UTF_8);
        Path classes = Files.createDirectories(root.resolve("classes"));
        assertEquals(0, ToolProvider.getSystemJavaCompiler().run(null, null, null, "-d", classes.toString(), file.toString()));
        return new Path[] {root.resolve("src"), classes, root};
    }

    private static Path sample(Path[] project, String name) {
        Path out = project[2].resolve(name);
        assertEquals(0, Main.run(new String[] {"sample", "--src", project[0].toString(), "--classes", project[1].toString(),
                "--out", out.toString()}));
        return out.resolve("examples");
    }

    @Test
    void scanSampleAndDiffEndToEnd() throws Exception {
        Path[] halfUp = build("HALF_UP");
        Path scanOut = halfUp[2].resolve("scan");
        assertEquals(0, Main.run(new String[] {"scan", "--src", halfUp[0].toString(), "--out", scanOut.toString()}));
        assertTrue(Files.readString(scanOut.resolve("report.md")).contains("Money methods found: **1**"));

        Path first = sample(halfUp, "run1");
        Path second = sample(halfUp, "run2");
        assertEquals(0, Main.run(new String[] {"diff", "--baseline", first.toString(), "--current", second.toString(),
                "--out", halfUp[2].resolve("same.md").toString()}), "same code, same behavior");

        Path changed = sample(build("HALF_EVEN"), "run3");
        assertEquals(1, Main.run(new String[] {"diff", "--baseline", first.toString(), "--current", changed.toString(),
                "--out", halfUp[2].resolve("changed.md").toString()}), "a changed rounding mode is a changed rule");
    }
}
