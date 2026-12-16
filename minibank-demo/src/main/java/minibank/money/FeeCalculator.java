package minibank.money;

import java.math.BigDecimal;
import java.math.RoundingMode;

/**
 * Account fee rules.
 *
 * <ul>
 *   <li>Overdraft fee: $25.00 when the balance is below -$5.00. Overdrafts of $5.00 or less are free
 *       (grace amount).</li>
 *   <li>Wire transfer fee: 0.5% of the amount, rounded half-up to cents, never less than $5.00 and
 *       never more than $50.00.</li>
 * </ul>
 */
public final class FeeCalculator {

    private static final BigDecimal OVERDRAFT_FEE = new BigDecimal("25.00");
    private static final BigDecimal GRACE_LIMIT = new BigDecimal("-5.00");
    private static final BigDecimal WIRE_RATE = new BigDecimal("0.005");
    private static final BigDecimal WIRE_MIN = new BigDecimal("5.00");
    private static final BigDecimal WIRE_MAX = new BigDecimal("50.00");

    public BigDecimal overdraftFee(BigDecimal balance) {
        if (balance.compareTo(GRACE_LIMIT) >= 0) {
            return new BigDecimal("0.00");
        }
        return OVERDRAFT_FEE;
    }

    public BigDecimal wireTransferFee(BigDecimal amount) {
        if (amount.signum() <= 0) {
            throw new IllegalArgumentException("amount must be positive");
        }
        BigDecimal fee = amount.multiply(WIRE_RATE).setScale(2, RoundingMode.HALF_UP);
        if (fee.compareTo(WIRE_MIN) < 0) {
            return WIRE_MIN;
        }
        if (fee.compareTo(WIRE_MAX) > 0) {
            return WIRE_MAX;
        }
        return fee;
    }
}
