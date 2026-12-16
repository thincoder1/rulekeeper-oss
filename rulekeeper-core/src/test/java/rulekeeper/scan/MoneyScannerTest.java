package rulekeeper.scan;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import org.junit.jupiter.api.Test;

class MoneyScannerTest {

    private static final String FIXTURE = """
            package fixture;

            import java.math.BigDecimal;
            import java.math.RoundingMode;
            import java.time.LocalDate;
            import java.util.HashMap;
            import java.util.Map;

            public class Fees {
                private static final BigDecimal LIMIT = new BigDecimal("-5.00");
                private final PaymentClient client = null;
                private final Map<String, BigDecimal> ledger = new HashMap<>();
                private BigDecimal lastFee;

                public BigDecimal pure(BigDecimal amount) {
                    if (amount.compareTo(LIMIT) < 0) {
                        return new BigDecimal("25.00");
                    }
                    return amount.multiply(BigDecimal.valueOf(0.005)).setScale(2, RoundingMode.HALF_UP);
                }

                public BigDecimal callsClient(BigDecimal amount) {
                    return client.charge(amount);
                }

                public BigDecimal usesClock(BigDecimal amount) {
                    return LocalDate.now().isLeapYear() ? amount : BigDecimal.ZERO;
                }

                public void recordsFee(BigDecimal fee) {
                    ledger.put("x", fee);
                }

                public BigDecimal remembers(BigDecimal fee) {
                    lastFee = fee;
                    return fee;
                }

                public double interestAsDouble(double balance) {
                    return balance * 0.05;
                }

                public String notMoney(String name) {
                    return name.trim();
                }

                interface PaymentClient {
                    BigDecimal charge(BigDecimal amount);
                }
            }
            """;

    private List<MethodFinding> scanFixture() throws IOException {
        Path root = Files.createTempDirectory("rk-scan");
        Path file = root.resolve("fixture/Fees.java");
        Files.createDirectories(file.getParent());
        Files.writeString(file, FIXTURE);
        return new MoneyScanner().scan(root);
    }

    private static MethodFinding find(List<MethodFinding> findings, String method) {
        return findings.stream().filter(f -> f.methodName().equals(method)).findFirst()
                .orElseThrow(() -> new AssertionError("not found: " + method));
    }

    @Test
    void classifiesPureCalculation() throws IOException {
        MethodFinding pure = find(scanFixture(), "pure");
        assertEquals(MethodFinding.Category.PURE_CALCULATION, pure.category());
        assertTrue(pure.moneySignals().contains("RoundingMode.HALF_UP"));
        assertTrue(pure.moneySignals().contains("setScale(2)"));
        assertEquals("fixture.Fees", pure.binaryClassName());
        assertEquals("fixture/Fees.java", pure.sourceFile());
        assertTrue(pure.classHasNoArgConstructor());
    }

    @Test
    void harvestsDecimalLiteralsIncludingConstants() throws IOException {
        List<String> literals = find(scanFixture(), "pure").decimalLiterals();
        assertTrue(literals.contains("-5.00"), "constant field value: " + literals);
        assertTrue(literals.contains("25.00"), "inline literal: " + literals);
        assertTrue(literals.contains("0.005"), "valueOf literal: " + literals);
    }

    @Test
    void flagsCallsToExternalClients() throws IOException {
        MethodFinding finding = find(scanFixture(), "callsClient");
        assertEquals(MethodFinding.Category.SIDE_EFFECTS, finding.category());
        assertTrue(finding.reasons().get(0).contains("PaymentClient.charge"));
    }

    @Test
    void flagsClockAsNondeterministic() throws IOException {
        MethodFinding finding = find(scanFixture(), "usesClock");
        assertEquals(MethodFinding.Category.NONDETERMINISTIC, finding.category());
    }

    @Test
    void flagsFieldMutation() throws IOException {
        List<MethodFinding> findings = scanFixture();
        assertEquals(MethodFinding.Category.SIDE_EFFECTS, find(findings, "recordsFee").category());
        assertEquals(MethodFinding.Category.SIDE_EFFECTS, find(findings, "remembers").category());
    }

    @Test
    void warnsAboutMoneyInDouble() throws IOException {
        MethodFinding finding = find(scanFixture(), "interestAsDouble");
        assertFalse(finding.warnings().isEmpty());
    }

    @Test
    void ignoresMethodsWithoutMoneyLogic() throws IOException {
        assertTrue(scanFixture().stream().noneMatch(f -> f.methodName().equals("notMoney")));
    }

    @Test
    void skipsInterfaceMethodsWithoutBodies() throws IOException {
        assertTrue(scanFixture().stream().noneMatch(f -> f.methodName().equals("charge")));
    }
}
