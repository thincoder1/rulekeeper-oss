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
    void addingToABigDecimalFieldChangesNothingButAddingToAListFieldDoes() throws IOException {
        Path root = Files.createTempDirectory("rk-scan");
        Files.writeString(root.resolve("Total.java"), """
                import java.math.BigDecimal;
                import java.util.ArrayList;
                import java.util.List;

                public class Total {
                    private final BigDecimal amount = BigDecimal.ONE;
                    private final List<BigDecimal> parts = new ArrayList<>();
                    public BigDecimal plus(BigDecimal more) { return amount.add(more); }
                    public BigDecimal plusThis(BigDecimal more) { return this.amount.add(more); }
                    public BigDecimal keep(BigDecimal more) { parts.add(more); return more; }
                }
                """);
        List<MethodFinding> findings = new MoneyScanner().scan(root);
        assertEquals(MethodFinding.Category.PURE_CALCULATION, find(findings, "plus").category());
        assertEquals(MethodFinding.Category.PURE_CALCULATION, find(findings, "plusThis").category());
        assertEquals(MethodFinding.Category.SIDE_EFFECTS, find(findings, "keep").category());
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

    @Test
    void warnsWhenMoneyIsConvertedToDoubleInsideTheBody() throws IOException {
        Path root = Files.createTempDirectory("rk-scan-float");
        Path file = root.resolve("bank/Accrual.java");
        Files.createDirectories(file.getParent());
        Files.writeString(file, """
                package bank;

                import java.math.BigDecimal;

                public class Accrual {
                    public BigDecimal prorate(BigDecimal interest, int totalDays, int days) {
                        double interestPerDay = interest.doubleValue() / totalDays;
                        return BigDecimal.valueOf(interestPerDay * days);
                    }

                    public BigDecimal prorateExactly(BigDecimal interest, int totalDays, int days) {
                        return interest.multiply(BigDecimal.valueOf(days)).divide(BigDecimal.valueOf(totalDays), 10, java.math.RoundingMode.HALF_EVEN);
                    }

                    public double ratio(int a, int b) {
                        double share = (double) a / b;
                        return share;
                    }
                }
                """);
        List<MethodFinding> findings = new MoneyScanner().scan(root);
        MethodFinding prorate = find(findings, "prorate");
        assertEquals(1, prorate.warnings().size());
        assertTrue(prorate.warnings().get(0).contains("local variable 'interestPerDay' is double"));
        assertTrue(prorate.warnings().get(0).contains("BigDecimal 'interest' converted with doubleValue()"));
        assertTrue(find(findings, "prorateExactly").warnings().isEmpty());
        assertTrue(findings.stream().noneMatch(f -> f.methodName().equals("ratio")), "plain ratios are not money");
    }

    @Test
    void treatsServiceCallsAsSideEffectsAndSeesLombokConstructors() throws IOException {
        Path root = Files.createTempDirectory("rk-scan-service");
        Path file = root.resolve("bank/Dividends.java");
        Files.createDirectories(file.getParent());
        Files.writeString(file, """
                package bank;

                import java.math.BigDecimal;
                import lombok.RequiredArgsConstructor;

                @RequiredArgsConstructor
                public class Dividends {
                    private final AccountReadPlatformService accounts;

                    public BigDecimal perShare(Long productId, BigDecimal amount) {
                        int shares = accounts.countShares(productId);
                        return amount.divide(BigDecimal.valueOf(shares));
                    }
                }
                """);
        MethodFinding perShare = find(new MoneyScanner().scan(root), "perShare");
        assertEquals(MethodFinding.Category.SIDE_EFFECTS, perShare.category());
        assertTrue(perShare.reasons().get(0).contains("AccountReadPlatformService.countShares()"));
        assertFalse(perShare.classHasNoArgConstructor());
    }

    @Test
    void seesStateChangesMadeThroughSameClassMethodsAndGeneratedSetters() throws IOException {
        Path root = Files.createTempDirectory("rk-scan-self");
        Path file = root.resolve("bank/Installment.java");
        Files.createDirectories(file.getParent());
        Files.writeString(file, """
                package bank;

                import java.math.BigDecimal;
                import lombok.Setter;

                @Setter
                public class Installment {
                    private BigDecimal principal;
                    private BigDecimal interest;

                    public void updatePrincipal(BigDecimal principal) {
                        setPrincipal(principal);
                    }

                    public void updateInterest(BigDecimal interest) {
                        store(interest);
                    }

                    private void store(BigDecimal value) {
                        this.interest = value;
                    }

                    public BigDecimal half(BigDecimal amount) {
                        return scaled(amount.divide(new BigDecimal("2")));
                    }

                    private BigDecimal scaled(BigDecimal value) {
                        return value.setScale(2, java.math.RoundingMode.HALF_EVEN);
                    }
                }
                """);
        List<MethodFinding> findings = new MoneyScanner().scan(root);
        MethodFinding principal = find(findings, "updatePrincipal");
        assertEquals(MethodFinding.Category.SIDE_EFFECTS, principal.category());
        assertTrue(principal.reasons().contains("calls setPrincipal() in the same class, which sets a property of the object"));
        MethodFinding interest = find(findings, "updateInterest");
        assertEquals(MethodFinding.Category.SIDE_EFFECTS, interest.category());
        assertTrue(interest.reasons().get(0).startsWith("calls store() in the same class, which writes field 'interest'"),
                interest.reasons().toString());
        assertEquals(MethodFinding.Category.PURE_CALCULATION, find(findings, "half").category(), "calling a pure helper stays pure");
    }

    @Test
    void followsRoundingIntoSameClassHelpers() throws IOException {
        Path root = Files.createTempDirectory("rk-scan-rounding");
        Path file = root.resolve("bank/Fees.java");
        Files.createDirectories(file.getParent());
        Files.writeString(file, """
                package bank;

                import java.math.BigDecimal;
                import java.math.RoundingMode;

                public class Fees {
                    public BigDecimal wireFee(BigDecimal amount) {
                        return cents(amount.multiply(new BigDecimal("0.005")));
                    }

                    private BigDecimal cents(BigDecimal value) {
                        return value.setScale(2, RoundingMode.HALF_UP);
                    }
                }
                """);
        MethodFinding wireFee = find(new MoneyScanner().scan(root), "wireFee");
        assertTrue(wireFee.moneySignals().contains("RoundingMode.HALF_UP via cents()"), wireFee.moneySignals().toString());
        assertFalse(wireFee.moneySignals().contains("RoundingMode.HALF_UP"), "the method itself does not name the mode");
    }
}
