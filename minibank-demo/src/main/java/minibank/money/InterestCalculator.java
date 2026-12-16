package minibank.money;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;

/**
 * Savings-account interest rules.
 *
 * <p>Business rules (as the bank's product sheet states them):
 * <ul>
 *   <li>Interest accrues daily on the closing balance.</li>
 *   <li>The daily rate is the annual rate divided by the actual number of days in the year
 *       (366 in a leap year).</li>
 *   <li>Each day's interest is rounded to cents with banker's rounding (HALF_EVEN).</li>
 *   <li>Zero or negative balances earn no interest.</li>
 * </ul>
 */
public final class InterestCalculator {

    private static final int CENTS = 2;
    private static final BigDecimal HUNDRED = new BigDecimal("100");

    /** Interest earned for one day on {@code balance} at {@code annualRatePercent} (for example 4.93). */
    public BigDecimal dailyInterest(BigDecimal balance, BigDecimal annualRatePercent, LocalDate day) {
        if (balance.signum() <= 0) {
            return BigDecimal.ZERO.setScale(CENTS);
        }
        int daysInYear = day.lengthOfYear();
        return balance.multiply(annualRatePercent)
                .divide(HUNDRED.multiply(BigDecimal.valueOf(daysInYear)), 10, RoundingMode.HALF_EVEN)
                .setScale(CENTS, RoundingMode.HALF_EVEN);
    }

    /** Annual percentage yield when daily interest is compounded for {@code days} days. */
    public BigDecimal effectiveAnnualYield(BigDecimal annualRatePercent, int days) {
        if (days <= 0) {
            throw new IllegalArgumentException("days must be positive");
        }
        BigDecimal dailyRate = annualRatePercent.divide(HUNDRED.multiply(BigDecimal.valueOf(days)), 12, RoundingMode.HALF_EVEN);
        BigDecimal growth = BigDecimal.ONE.add(dailyRate).pow(days);
        return growth.subtract(BigDecimal.ONE).multiply(HUNDRED).setScale(4, RoundingMode.HALF_EVEN);
    }
}
