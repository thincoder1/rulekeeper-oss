package minibank.account;

import java.math.BigDecimal;

/** A deposit account and its current balance. */
public record Account(String id, BigDecimal balance, BigDecimal annualRatePercent) {

    public Account withBalance(BigDecimal newBalance) {
        return new Account(id, newBalance, annualRatePercent);
    }
}
