package minibank.account;

import java.math.BigDecimal;
import java.time.LocalDate;

import minibank.money.InterestCalculator;

/**
 * Posts each day's interest to an account.
 *
 * <p>These methods read and write the repository, so a scanner must not run them to collect
 * examples. The money rule itself lives in {@link InterestCalculator}, which is pure.
 */
public final class DailyInterestJob {

    private final AccountRepository repository;
    private final InterestCalculator calculator = new InterestCalculator();

    public DailyInterestJob(AccountRepository repository) {
        this.repository = repository;
    }

    /** Adds one day's interest to the account and saves it. Returns the interest posted. */
    public BigDecimal postInterest(String accountId, LocalDate day) {
        Account account = repository.findById(accountId)
                .orElseThrow(() -> new IllegalArgumentException("unknown account " + accountId));
        BigDecimal interest = calculator.dailyInterest(account.balance(), account.annualRatePercent(), day);
        repository.save(account.withBalance(account.balance().add(interest)));
        return interest;
    }

    /** Today's interest preview. Depends on the system clock, so its output changes by date. */
    public BigDecimal previewTodaysInterest(BigDecimal balance, BigDecimal annualRatePercent) {
        return calculator.dailyInterest(balance, annualRatePercent, LocalDate.now());
    }
}
