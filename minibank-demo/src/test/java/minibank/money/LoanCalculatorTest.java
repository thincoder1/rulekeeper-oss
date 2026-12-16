package minibank.money;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.math.BigDecimal;

import org.junit.jupiter.api.Test;

/** Typical existing tests: one monthly case, nothing for biweekly or zero-rate loans. */
class LoanCalculatorTest {

    private final LoanCalculator loans = new LoanCalculator();

    @Test
    void monthlyPaymentForFiveYearLoan() {
        assertEquals(new BigDecimal("396.02"), loans.monthlyPayment(new BigDecimal("20000"), new BigDecimal("7"), 60));
    }
}
