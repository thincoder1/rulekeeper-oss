package minibank.money;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.math.BigDecimal;
import java.time.LocalDate;

import org.junit.jupiter.api.Test;

/**
 * The kind of tests a team typically already has: a few happy-path cases.
 * They pass, yet several planted bugs in planted-bugs/ slip past them.
 */
class InterestCalculatorTest {

    private final InterestCalculator calculator = new InterestCalculator();

    @Test
    void dailyInterestOnTypicalBalance() {
        BigDecimal interest = calculator.dailyInterest(new BigDecimal("10000.00"), new BigDecimal("5.00"), LocalDate.of(2025, 6, 1));
        assertEquals(new BigDecimal("1.37"), interest);
    }

    @Test
    void zeroBalanceEarnsNothing() {
        assertEquals(new BigDecimal("0.00"), calculator.dailyInterest(BigDecimal.ZERO, new BigDecimal("5.00"), LocalDate.of(2025, 6, 1)));
    }
}
