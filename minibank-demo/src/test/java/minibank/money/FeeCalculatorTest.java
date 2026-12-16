package minibank.money;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.math.BigDecimal;

import org.junit.jupiter.api.Test;

/** Typical existing tests: middle-of-the-range values only. */
class FeeCalculatorTest {

    private final FeeCalculator fees = new FeeCalculator();

    @Test
    void largeOverdraftIsCharged() {
        assertEquals(new BigDecimal("25.00"), fees.overdraftFee(new BigDecimal("-100.00")));
    }

    @Test
    void positiveBalanceIsFree() {
        assertEquals(new BigDecimal("0.00"), fees.overdraftFee(new BigDecimal("50.00")));
    }

    @Test
    void wireFeeIsHalfPercent() {
        assertEquals(new BigDecimal("12.50"), fees.wireTransferFee(new BigDecimal("2500.00")));
    }
}
