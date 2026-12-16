# Behavior changes

**6 recorded examples changed** across 7 compared methods. Each change needs an approved rule update, or it is a bug.

| Method | Inputs | Before | After |
| --- | --- | --- | --- |
| `minibank.money.InterestCalculator.dailyInterest(BigDecimal,BigDecimal,LocalDate)` | balance=1000.00, annualRatePercent=4.93, day=2024-02-28 | 0.13 | 0.14 |
| `minibank.money.InterestCalculator.dailyInterest(BigDecimal,BigDecimal,LocalDate)` | balance=1000.00, annualRatePercent=4.93, day=2024-02-29 | 0.13 | 0.14 |
| `minibank.money.InterestCalculator.dailyInterest(BigDecimal,BigDecimal,LocalDate)` | balance=1000.00, annualRatePercent=4.93, day=2024-03-01 | 0.13 | 0.14 |
| `minibank.money.InterestCalculator.dailyInterest(BigDecimal,BigDecimal,LocalDate)` | balance=1000.00, annualRatePercent=4.93, day=2024-12-31 | 0.13 | 0.14 |
| `minibank.money.InterestCalculator.dailyInterest(BigDecimal,BigDecimal,LocalDate)` | balance=10000.00, annualRatePercent=19.99, day=2024-02-28 | 5.46 | 5.48 |
| `minibank.money.InterestCalculator.dailyInterest(BigDecimal,BigDecimal,LocalDate)` | balance=1000000.00, annualRatePercent=5.00, day=2024-02-29 | 136.61 | 136.99 |
