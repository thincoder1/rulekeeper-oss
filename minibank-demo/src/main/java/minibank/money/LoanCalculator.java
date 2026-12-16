package minibank.money;

import java.math.BigDecimal;
import java.math.MathContext;
import java.math.RoundingMode;

/**
 * Installment loan payment rules.
 *
 * <ul>
 *   <li>Payments follow the standard amortization formula P * r / (1 - (1 + r)^-n).</li>
 *   <li>A zero-rate loan is repaid in equal parts of the principal.</li>
 *   <li>Payments are rounded half-up to cents.</li>
 *   <li>Biweekly loans have 26 payments per year, each at 1/26 of the annual rate.</li>
 * </ul>
 */
public final class LoanCalculator {

    private static final MathContext MC = new MathContext(20, RoundingMode.HALF_EVEN);
    private static final BigDecimal HUNDRED = new BigDecimal("100");

    public BigDecimal monthlyPayment(BigDecimal principal, BigDecimal annualRatePercent, int months) {
        return payment(principal, annualRatePercent, months, 12);
    }

    public BigDecimal biweeklyPayment(BigDecimal principal, BigDecimal annualRatePercent, int years) {
        return payment(principal, annualRatePercent, years * 26, 26);
    }

    private BigDecimal payment(BigDecimal principal, BigDecimal annualRatePercent, int periods, int periodsPerYear) {
        if (periods <= 0) {
            throw new IllegalArgumentException("term must be positive");
        }
        if (principal.signum() <= 0) {
            throw new IllegalArgumentException("principal must be positive");
        }
        if (annualRatePercent.signum() == 0) {
            return principal.divide(BigDecimal.valueOf(periods), 2, RoundingMode.HALF_UP);
        }
        BigDecimal r = annualRatePercent.divide(HUNDRED.multiply(BigDecimal.valueOf(periodsPerYear)), MC);
        BigDecimal discount = BigDecimal.ONE.add(r, MC).pow(-periods, MC);
        BigDecimal denominator = BigDecimal.ONE.subtract(discount, MC);
        return principal.multiply(r, MC).divide(denominator, MC).setScale(2, RoundingMode.HALF_UP);
    }
}
