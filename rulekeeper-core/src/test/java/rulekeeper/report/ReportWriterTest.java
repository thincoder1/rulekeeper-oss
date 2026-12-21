package rulekeeper.report;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;

import rulekeeper.sample.ExampleTable;
import rulekeeper.scan.MethodFinding;
import rulekeeper.scan.MoneyScanner;

class ReportWriterTest {

    private static List<MethodFinding> findings() throws Exception {
        Path root = Files.createTempDirectory("rk-report");
        Path file = root.resolve("bank/Fees.java");
        Files.createDirectories(file.getParent());
        Files.writeString(file, """
                package bank;

                import java.math.BigDecimal;
                import java.math.RoundingMode;

                public class Fees {
                    public static BigDecimal wireFee(BigDecimal amount) {
                        return amount.multiply(new BigDecimal("0.005")).setScale(2, RoundingMode.HALF_UP);
                    }

                    public static BigDecimal convert(BigDecimal amount, java.util.Currency to) {
                        return amount.setScale(2, RoundingMode.HALF_EVEN);
                    }
                }
                """);
        return new MoneyScanner().scan(root);
    }

    private static List<ExampleTable> tables(List<MethodFinding> findings) {
        return findings.stream().map(f -> f.methodName().equals("wireFee")
                ? new ExampleTable(f, List.of("amount", "result"), List.of(List.of("2501.00", "12.51")), null)
                : ExampleTable.skipped(f, "not run: no input generator for parameter type Currency")).toList();
    }

    private static List<Path> files(Path dir) throws Exception {
        try (Stream<Path> s = Files.walk(dir)) {
            return s.filter(Files::isRegularFile).map(dir::relativize).sorted().toList();
        }
    }

    @Test
    void sameInputGivesByteIdenticalReports() throws Exception {
        List<MethodFinding> findings = findings();
        Path a = Files.createTempDirectory("rk-report-a");
        Path b = Files.createTempDirectory("rk-report-b");
        ReportWriter.write(a, findings, tables(findings));
        ReportWriter.write(b, findings, tables(findings));
        assertEquals(files(a), files(b));
        assertTrue(files(a).size() > 2, files(a).toString());
        for (Path f : files(a)) {
            assertArrayEquals(Files.readAllBytes(a.resolve(f)), Files.readAllBytes(b.resolve(f)), f.toString());
        }
    }

    @Test
    void reportShowsCountsAndWhyAMethodWasNotRun() throws Exception {
        List<MethodFinding> findings = findings();
        Path out = Files.createTempDirectory("rk-report-out");
        ReportWriter.write(out, findings, tables(findings));
        String report = Files.readString(out.resolve("report.md"));
        assertTrue(report.contains("Sampled with recorded examples: **1 of 2**"), report);
        assertTrue(report.contains("not run: no input generator for parameter type Currency"), report);
    }
}
