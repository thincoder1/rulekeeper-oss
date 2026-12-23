# RuleKeeper scan report

Money methods found: **11**. Sampled with recorded examples: **7 of 11**.

| Category | Methods | Meaning |
| --- | --- | --- |
| Pure calculation | 8 | Its own class shows only inputs and constants; run only if everything it calls passes the same check |
| Side effects | 2 | Touches state, storage, network or console; never run automatically |
| Nondeterministic | 1 | Depends on the clock or randomness; results would change between runs |

## Methods

| Method | Location | Category | Money signals | Status |
| --- | --- | --- | --- | --- |
| `minibank.MiniBankApp.main(String)` | minibank/MiniBankApp.java:15 | Side effects | BigDecimal | not run: touches state or external systems (calls InMemoryAccountRepository.save() (storage or external system); performs input/output (System.out.println); calls InMemoryAccountRepository.findById() (storage or external system)) |
| `minibank.account.Account.withBalance(BigDecimal)` | minibank/account/Account.java:8 | Pure calculation | BigDecimal | not run: needs an object that cannot be created without arguments |
| `minibank.account.DailyInterestJob.postInterest(String, LocalDate)` | minibank/account/DailyInterestJob.java:24 | Side effects | BigDecimal | not run: touches state or external systems (calls AccountRepository.findById() (storage or external system); calls AccountRepository.save() (storage or external system)) |
| `minibank.account.DailyInterestJob.previewTodaysInterest(BigDecimal, BigDecimal)` | minibank/account/DailyInterestJob.java:33 | Nondeterministic | BigDecimal | not run: depends on the clock or randomness (reads the clock or randomness (LocalDate.now())) |
| `minibank.money.FeeCalculator.overdraftFee(BigDecimal)` | minibank/money/FeeCalculator.java:24 | Pure calculation | BigDecimal | 23 examples recorded |
| `minibank.money.FeeCalculator.wireTransferFee(BigDecimal)` | minibank/money/FeeCalculator.java:31 | Pure calculation | BigDecimal, setScale(2), RoundingMode.HALF_UP | 26 examples recorded |
| `minibank.money.InterestCalculator.dailyInterest(BigDecimal, BigDecimal, LocalDate)` | minibank/money/InterestCalculator.java:25 | Pure calculation | BigDecimal, setScale(CENTS), RoundingMode.HALF_EVEN | 58 examples recorded |
| `minibank.money.InterestCalculator.effectiveAnnualYield(BigDecimal, int)` | minibank/money/InterestCalculator.java:36 | Pure calculation | BigDecimal, RoundingMode.HALF_EVEN, setScale(4) | 48 examples recorded |
| `minibank.money.LoanCalculator.monthlyPayment(BigDecimal, BigDecimal, int)` | minibank/money/LoanCalculator.java:22 | Pure calculation | BigDecimal, RoundingMode.HALF_UP via payment() | 60 examples recorded |
| `minibank.money.LoanCalculator.biweeklyPayment(BigDecimal, BigDecimal, int)` | minibank/money/LoanCalculator.java:26 | Pure calculation | BigDecimal, RoundingMode.HALF_UP via payment() | 60 examples recorded |
| `minibank.money.LoanCalculator.payment(BigDecimal, BigDecimal, int, int)` | minibank/money/LoanCalculator.java:30 | Pure calculation | BigDecimal, RoundingMode.HALF_UP, setScale(2) | 59 examples recorded |

### `minibank.money.FeeCalculator.overdraftFee` examples (draft, not yet approved)

| balance | result |
| --- | --- |
| 1000.00 | 0.00 |
| -10.005 | 25.00 |
| -5.01 | 25.00 |
| -5.00 | 0.00 |
| -4.99 | 0.00 |
| -0.01 | 0.00 |
| 0 | 0.00 |
| 0.005 | 0.00 |
| 0.01 | 0.00 |
| 0.015 | 0.00 |
| 1.00 | 0.00 |
| 10.005 | 0.00 |
| 999.995 | 0.00 |
| 1001.00 | 0.00 |
| 2501.00 | 0.00 |
| 9999.99 | 0.00 |
| 10000.00 | 0.00 |
| 10000.01 | 0.00 |
| 1000000.00 | 0.00 |
| 0.00 | 0.00 |
| 24.99 | 0.00 |
| 25.00 | 0.00 |
| 25.01 | 0.00 |

### `minibank.money.FeeCalculator.wireTransferFee` examples (draft, not yet approved)

| amount | result |
| --- | --- |
| 1000.00 | 5.00 |
| -10.005 | throws IllegalArgumentException: amount must be positive |
| -5.01 | throws IllegalArgumentException: amount must be positive |
| -5.00 | throws IllegalArgumentException: amount must be positive |
| -4.99 | throws IllegalArgumentException: amount must be positive |
| -0.01 | throws IllegalArgumentException: amount must be positive |
| 0 | throws IllegalArgumentException: amount must be positive |
| 0.005 | 5.00 |
| 0.01 | 5.00 |
| 0.015 | 5.00 |
| 1.00 | 5.00 |
| 10.005 | 5.00 |
| 999.995 | 5.00 |
| 1001.00 | 5.01 |
| 2501.00 | 12.51 |
| 9999.99 | 50.00 |
| 10000.00 | 50.00 |
| 10000.01 | 50.00 |
| 1000000.00 | 50.00 |
| -0.005 | throws IllegalArgumentException: amount must be positive |
| 4.99 | 5.00 |
| 5.00 | 5.00 |
| 5.01 | 5.00 |
| 49.99 | 5.00 |
| 50.00 | 5.00 |
| 50.01 | 5.00 |

### `minibank.money.InterestCalculator.dailyInterest` examples (draft, not yet approved)

| balance | annualRatePercent | day | result |
| --- | --- | --- | --- |
| 1000.00 | 4.93 | 2025-06-30 | 0.14 |
| -10.005 | 4.93 | 2025-06-30 | 0.00 |
| -5.01 | 4.93 | 2025-06-30 | 0.00 |
| -5.00 | 4.93 | 2025-06-30 | 0.00 |
| -4.99 | 4.93 | 2025-06-30 | 0.00 |
| -0.01 | 4.93 | 2025-06-30 | 0.00 |
| 0 | 4.93 | 2025-06-30 | 0.00 |
| 0.005 | 4.93 | 2025-06-30 | 0.00 |
| 0.01 | 4.93 | 2025-06-30 | 0.00 |
| 0.015 | 4.93 | 2025-06-30 | 0.00 |
| 1.00 | 4.93 | 2025-06-30 | 0.00 |
| 10.005 | 4.93 | 2025-06-30 | 0.00 |
| 999.995 | 4.93 | 2025-06-30 | 0.14 |
| 1001.00 | 4.93 | 2025-06-30 | 0.14 |
| 2501.00 | 4.93 | 2025-06-30 | 0.34 |
| 9999.99 | 4.93 | 2025-06-30 | 1.35 |
| 10000.00 | 4.93 | 2025-06-30 | 1.35 |
| 10000.01 | 4.93 | 2025-06-30 | 1.35 |
| 1000000.00 | 4.93 | 2025-06-30 | 135.07 |
| 99.99 | 4.93 | 2025-06-30 | 0.01 |
| 100 | 4.93 | 2025-06-30 | 0.01 |
| 100.01 | 4.93 | 2025-06-30 | 0.01 |
| 1000.00 | 0 | 2025-06-30 | 0.00 |
| 1000.00 | 0.01 | 2025-06-30 | 0.00 |
| 1000.00 | 0.25 | 2025-06-30 | 0.01 |
| 1000.00 | 5.00 | 2025-06-30 | 0.14 |
| 1000.00 | 19.99 | 2025-06-30 | 0.55 |
| 1000.00 | 4.93 | 2024-02-28 | 0.13 |
| 1000.00 | 4.93 | 2024-02-29 | 0.13 |
| 1000.00 | 4.93 | 2024-03-01 | 0.13 |
| 1000.00 | 4.93 | 2024-12-31 | 0.13 |
| 1000.00 | 4.93 | 2025-01-01 | 0.14 |
| 2501.00 | 0 | 2024-02-28 | 0.00 |
| 100 | 0.01 | 2024-02-28 | 0.00 |
| -0.01 | 4.93 | 2024-02-28 | 0.00 |
| 10.005 | 5.00 | 2024-02-28 | 0.00 |
| 10000.00 | 19.99 | 2024-02-28 | 5.46 |
| -10.005 | 0.01 | 2024-02-29 | 0.00 |
| 0.005 | 0.25 | 2024-02-29 | 0.00 |
| 1000000.00 | 5.00 | 2024-02-29 | 136.61 |
| -5.00 | 0 | 2024-03-01 | 0.00 |
| 0.015 | 0.01 | 2024-03-01 | 0.00 |
| 2501.00 | 0.25 | 2024-03-01 | 0.02 |
| 100 | 4.93 | 2024-03-01 | 0.01 |
| -0.01 | 19.99 | 2024-03-01 | 0.00 |
| 10.005 | 0 | 2024-12-31 | 0.00 |
| 10000.00 | 0.01 | 2024-12-31 | 0.00 |
| -10.005 | 4.93 | 2024-12-31 | 0.00 |
| 0.005 | 5.00 | 2024-12-31 | 0.00 |
| 1000.00 | 19.99 | 2024-12-31 | 0.55 |
| 1000000.00 | 0 | 2025-01-01 | 0.00 |
| -5.00 | 0.25 | 2025-01-01 | 0.00 |
| 0.015 | 4.93 | 2025-01-01 | 0.00 |
| 2501.00 | 5.00 | 2025-01-01 | 0.34 |
| 100 | 19.99 | 2025-01-01 | 0.05 |
| -0.01 | 0.01 | 2025-06-30 | 0.00 |
| 10.005 | 0.25 | 2025-06-30 | 0.00 |
| -10.005 | 19.99 | 2025-06-30 | 0.00 |

### `minibank.money.InterestCalculator.effectiveAnnualYield` examples (draft, not yet approved)

| annualRatePercent | days | result |
| --- | --- | --- |
| 4.93 | 12 | 5.0429 |
| 0 | 12 | 0.0000 |
| 0.01 | 12 | 0.0100 |
| 0.25 | 12 | 0.2503 |
| 5.00 | 12 | 5.1162 |
| 19.99 | 12 | 21.9271 |
| 4.93 | -1 | throws IllegalArgumentException: days must be positive |
| 4.93 | 0 | throws IllegalArgumentException: days must be positive |
| 4.93 | 1 | 4.9300 |
| 4.93 | 2 | 4.9908 |
| 4.93 | 30 | 5.0493 |
| 4.93 | 60 | 5.0514 |
| 4.93 | 360 | 5.0532 |
| 0 | -1 | throws IllegalArgumentException: days must be positive |
| 0.01 | -1 | throws IllegalArgumentException: days must be positive |
| 0.25 | -1 | throws IllegalArgumentException: days must be positive |
| 5.00 | -1 | throws IllegalArgumentException: days must be positive |
| 19.99 | -1 | throws IllegalArgumentException: days must be positive |
| 0 | 0 | throws IllegalArgumentException: days must be positive |
| 0.01 | 0 | throws IllegalArgumentException: days must be positive |
| 0.25 | 0 | throws IllegalArgumentException: days must be positive |
| 5.00 | 0 | throws IllegalArgumentException: days must be positive |
| 19.99 | 0 | throws IllegalArgumentException: days must be positive |
| 0 | 1 | 0.0000 |
| 0.01 | 1 | 0.0100 |
| 0.25 | 1 | 0.2500 |
| 5.00 | 1 | 5.0000 |
| 19.99 | 1 | 19.9900 |
| 0 | 2 | 0.0000 |
| 0.01 | 2 | 0.0100 |
| 0.25 | 2 | 0.2502 |
| 5.00 | 2 | 5.0625 |
| 19.99 | 2 | 20.9890 |
| 0 | 30 | 0.0000 |
| 0.01 | 30 | 0.0100 |
| 0.25 | 30 | 0.2503 |
| 5.00 | 30 | 5.1227 |
| 19.99 | 30 | 22.0471 |
| 0 | 60 | 0.0000 |
| 0.01 | 60 | 0.0100 |
| 0.25 | 60 | 0.2503 |
| 5.00 | 60 | 5.1249 |
| 19.99 | 60 | 22.0875 |
| 0 | 360 | 0.0000 |
| 0.01 | 360 | 0.0100 |
| 0.25 | 360 | 0.2503 |
| 5.00 | 360 | 5.1267 |
| 19.99 | 360 | 22.1213 |

### `minibank.money.LoanCalculator.monthlyPayment` examples (draft, not yet approved)

| principal | annualRatePercent | months | result |
| --- | --- | --- | --- |
| 1000.00 | 4.93 | 12 | 85.58 |
| -10.005 | 4.93 | 12 | throws IllegalArgumentException: principal must be positive |
| -5.01 | 4.93 | 12 | throws IllegalArgumentException: principal must be positive |
| -5.00 | 4.93 | 12 | throws IllegalArgumentException: principal must be positive |
| -4.99 | 4.93 | 12 | throws IllegalArgumentException: principal must be positive |
| -0.01 | 4.93 | 12 | throws IllegalArgumentException: principal must be positive |
| 0 | 4.93 | 12 | throws IllegalArgumentException: principal must be positive |
| 0.005 | 4.93 | 12 | 0.00 |
| 0.01 | 4.93 | 12 | 0.00 |
| 0.015 | 4.93 | 12 | 0.00 |
| 1.00 | 4.93 | 12 | 0.09 |
| 10.005 | 4.93 | 12 | 0.86 |
| 999.995 | 4.93 | 12 | 85.57 |
| 1001.00 | 4.93 | 12 | 85.66 |
| 2501.00 | 4.93 | 12 | 214.02 |
| 9999.99 | 4.93 | 12 | 855.75 |
| 10000.00 | 4.93 | 12 | 855.75 |
| 10000.01 | 4.93 | 12 | 855.75 |
| 1000000.00 | 4.93 | 12 | 85575.41 |
| 1000.00 | 0 | 12 | 83.33 |
| 1000.00 | 0.01 | 12 | 83.34 |
| 1000.00 | 0.25 | 12 | 83.45 |
| 1000.00 | 5.00 | 12 | 85.61 |
| 1000.00 | 19.99 | 12 | 92.63 |
| 1000.00 | 4.93 | -1 | throws IllegalArgumentException: term must be positive |
| 1000.00 | 4.93 | 0 | throws IllegalArgumentException: term must be positive |
| 1000.00 | 4.93 | 1 | 1004.11 |
| 1000.00 | 4.93 | 2 | 503.08 |
| 1000.00 | 4.93 | 30 | 35.50 |
| 1000.00 | 4.93 | 60 | 18.84 |
| 1000.00 | 4.93 | 360 | 5.33 |
| 9999.99 | 0 | -1 | throws IllegalArgumentException: term must be positive |
| 0.015 | 0.25 | -1 | throws IllegalArgumentException: term must be positive |
| -5.01 | 5.00 | -1 | throws IllegalArgumentException: term must be positive |
| 1001.00 | 19.99 | -1 | throws IllegalArgumentException: term must be positive |
| 0.005 | 0.01 | 0 | throws IllegalArgumentException: term must be positive |
| 1000000.00 | 0.25 | 0 | throws IllegalArgumentException: term must be positive |
| 999.995 | 5.00 | 0 | throws IllegalArgumentException: term must be positive |
| -0.01 | 0 | 1 | throws IllegalArgumentException: principal must be positive |
| 10000.00 | 0.01 | 1 | 10000.08 |
| 1.00 | 4.93 | 1 | 1.00 |
| -5.00 | 19.99 | 1 | throws IllegalArgumentException: principal must be positive |
| 2501.00 | 0 | 2 | 1250.50 |
| 0.01 | 0.25 | 2 | 0.01 |
| -10.005 | 5.00 | 2 | throws IllegalArgumentException: principal must be positive |
| 1000.00 | 19.99 | 2 | 512.53 |
| 0 | 0.01 | 12 | throws IllegalArgumentException: principal must be positive |
| 10000.01 | 0.25 | 12 | 834.46 |
| 10.005 | 5.00 | 12 | 0.86 |
| -4.99 | 0 | 30 | throws IllegalArgumentException: principal must be positive |
| 9999.99 | 0.01 | 30 | 333.38 |
| 0.015 | 4.93 | 30 | 0.00 |
| -5.01 | 19.99 | 30 | throws IllegalArgumentException: principal must be positive |
| 1001.00 | 0 | 60 | 16.68 |
| 0.005 | 0.25 | 60 | 0.00 |
| 1000000.00 | 4.93 | 60 | 18839.18 |
| 999.995 | 19.99 | 60 | 26.49 |
| -0.01 | 0.01 | 360 | throws IllegalArgumentException: principal must be positive |
| 10000.00 | 0.25 | 360 | 28.84 |
| 1.00 | 5.00 | 360 | 0.01 |

### `minibank.money.LoanCalculator.biweeklyPayment` examples (draft, not yet approved)

| principal | annualRatePercent | years | result |
| --- | --- | --- | --- |
| 1000.00 | 4.93 | 12 | 4.25 |
| -10.005 | 4.93 | 12 | throws IllegalArgumentException: principal must be positive |
| -5.01 | 4.93 | 12 | throws IllegalArgumentException: principal must be positive |
| -5.00 | 4.93 | 12 | throws IllegalArgumentException: principal must be positive |
| -4.99 | 4.93 | 12 | throws IllegalArgumentException: principal must be positive |
| -0.01 | 4.93 | 12 | throws IllegalArgumentException: principal must be positive |
| 0 | 4.93 | 12 | throws IllegalArgumentException: principal must be positive |
| 0.005 | 4.93 | 12 | 0.00 |
| 0.01 | 4.93 | 12 | 0.00 |
| 0.015 | 4.93 | 12 | 0.00 |
| 1.00 | 4.93 | 12 | 0.00 |
| 10.005 | 4.93 | 12 | 0.04 |
| 999.995 | 4.93 | 12 | 4.25 |
| 1001.00 | 4.93 | 12 | 4.25 |
| 2501.00 | 4.93 | 12 | 10.63 |
| 9999.99 | 4.93 | 12 | 42.49 |
| 10000.00 | 4.93 | 12 | 42.49 |
| 10000.01 | 4.93 | 12 | 42.49 |
| 1000000.00 | 4.93 | 12 | 4249.10 |
| 1000.00 | 0 | 12 | 3.21 |
| 1000.00 | 0.01 | 12 | 3.21 |
| 1000.00 | 0.25 | 12 | 3.25 |
| 1000.00 | 5.00 | 12 | 4.27 |
| 1000.00 | 19.99 | 12 | 8.46 |
| 1000.00 | 4.93 | -1 | throws IllegalArgumentException: term must be positive |
| 1000.00 | 4.93 | 0 | throws IllegalArgumentException: term must be positive |
| 1000.00 | 4.93 | 1 | 39.45 |
| 1000.00 | 4.93 | 2 | 20.21 |
| 1000.00 | 4.93 | 30 | 2.46 |
| 1000.00 | 4.93 | 60 | 2.00 |
| 1000.00 | 4.93 | 360 | 1.90 |
| 9999.99 | 0 | -1 | throws IllegalArgumentException: term must be positive |
| 0.015 | 0.25 | -1 | throws IllegalArgumentException: term must be positive |
| -5.01 | 5.00 | -1 | throws IllegalArgumentException: term must be positive |
| 1001.00 | 19.99 | -1 | throws IllegalArgumentException: term must be positive |
| 0.005 | 0.01 | 0 | throws IllegalArgumentException: term must be positive |
| 1000000.00 | 0.25 | 0 | throws IllegalArgumentException: term must be positive |
| 999.995 | 5.00 | 0 | throws IllegalArgumentException: term must be positive |
| -0.01 | 0 | 1 | throws IllegalArgumentException: principal must be positive |
| 10000.00 | 0.01 | 1 | 384.64 |
| 1.00 | 4.93 | 1 | 0.04 |
| -5.00 | 19.99 | 1 | throws IllegalArgumentException: principal must be positive |
| 2501.00 | 0 | 2 | 48.10 |
| 0.01 | 0.25 | 2 | 0.00 |
| -10.005 | 5.00 | 2 | throws IllegalArgumentException: principal must be positive |
| 1000.00 | 19.99 | 2 | 23.40 |
| 0 | 0.01 | 12 | throws IllegalArgumentException: principal must be positive |
| 10000.01 | 0.25 | 12 | 32.54 |
| 10.005 | 5.00 | 12 | 0.04 |
| -4.99 | 0 | 30 | throws IllegalArgumentException: principal must be positive |
| 9999.99 | 0.01 | 30 | 12.84 |
| 0.015 | 4.93 | 30 | 0.00 |
| -5.01 | 19.99 | 30 | throws IllegalArgumentException: principal must be positive |
| 1001.00 | 0 | 60 | 0.64 |
| 0.005 | 0.25 | 60 | 0.00 |
| 1000000.00 | 4.93 | 60 | 2000.31 |
| 999.995 | 19.99 | 60 | 7.69 |
| -0.01 | 0.01 | 360 | throws IllegalArgumentException: principal must be positive |
| 10000.00 | 0.25 | 360 | 1.62 |
| 1.00 | 5.00 | 360 | 0.00 |

### `minibank.money.LoanCalculator.payment` examples (draft, not yet approved)

| principal | annualRatePercent | periods | periodsPerYear | result |
| --- | --- | --- | --- | --- |
| 1000.00 | 4.93 | 12 | 12 | 85.58 |
| -10.005 | 4.93 | 12 | 12 | throws IllegalArgumentException: principal must be positive |
| -5.01 | 4.93 | 12 | 12 | throws IllegalArgumentException: principal must be positive |
| -5.00 | 4.93 | 12 | 12 | throws IllegalArgumentException: principal must be positive |
| -4.99 | 4.93 | 12 | 12 | throws IllegalArgumentException: principal must be positive |
| -0.01 | 4.93 | 12 | 12 | throws IllegalArgumentException: principal must be positive |
| 0 | 4.93 | 12 | 12 | throws IllegalArgumentException: principal must be positive |
| 0.005 | 4.93 | 12 | 12 | 0.00 |
| 0.01 | 4.93 | 12 | 12 | 0.00 |
| 0.015 | 4.93 | 12 | 12 | 0.00 |
| 1.00 | 4.93 | 12 | 12 | 0.09 |
| 10.005 | 4.93 | 12 | 12 | 0.86 |
| 999.995 | 4.93 | 12 | 12 | 85.57 |
| 1001.00 | 4.93 | 12 | 12 | 85.66 |
| 2501.00 | 4.93 | 12 | 12 | 214.02 |
| 9999.99 | 4.93 | 12 | 12 | 855.75 |
| 10000.00 | 4.93 | 12 | 12 | 855.75 |
| 10000.01 | 4.93 | 12 | 12 | 855.75 |
| 1000000.00 | 4.93 | 12 | 12 | 85575.41 |
| 99.99 | 4.93 | 12 | 12 | 8.56 |
| 100 | 4.93 | 12 | 12 | 8.56 |
| 100.01 | 4.93 | 12 | 12 | 8.56 |
| 1000.00 | 0 | 12 | 12 | 83.33 |
| 1000.00 | 0.01 | 12 | 12 | 83.34 |
| 1000.00 | 0.25 | 12 | 12 | 83.45 |
| 1000.00 | 5.00 | 12 | 12 | 85.61 |
| 1000.00 | 19.99 | 12 | 12 | 92.63 |
| 1000.00 | 4.93 | -1 | 12 | throws IllegalArgumentException: term must be positive |
| 1000.00 | 4.93 | 0 | 12 | throws IllegalArgumentException: term must be positive |
| 1000.00 | 4.93 | 1 | 12 | 1004.11 |
| 1000.00 | 4.93 | 2 | 12 | 503.08 |
| 1000.00 | 4.93 | 30 | 12 | 35.50 |
| 1000.00 | 4.93 | 60 | 12 | 18.84 |
| 1000.00 | 4.93 | 360 | 12 | 5.33 |
| 1000.00 | 4.93 | 12 | -1 | 59.09 |
| 1000.00 | 4.93 | 12 | 0 | throws ArithmeticException: Division by zero |
| 1000.00 | 4.93 | 12 | 1 | 112.38 |
| 1000.00 | 4.93 | 12 | 2 | 97.28 |
| 1000.00 | 4.93 | 12 | 30 | 84.23 |
| 1000.00 | 4.93 | 12 | 60 | 83.78 |
| 1000.00 | 4.93 | 12 | 360 | 83.41 |
| -5.00 | 5.00 | 0 | -1 | throws IllegalArgumentException: term must be positive |
| 0.005 | 0 | 30 | -1 | 0.00 |
| 10.005 | 0.25 | -1 | 0 | throws IllegalArgumentException: term must be positive |
| 2501.00 | 5.00 | 2 | 0 | throws ArithmeticException: Division by zero |
| 1000000.00 | 0 | 360 | 0 | 2777.78 |
| -10.005 | 4.93 | 1 | 1 | throws IllegalArgumentException: principal must be positive |
| -0.01 | 19.99 | 30 | 1 | throws IllegalArgumentException: principal must be positive |
| 0.015 | 0.01 | 0 | 2 | throws IllegalArgumentException: term must be positive |
| 10000.00 | 19.99 | 360 | 2 | 999.50 |
| 100 | 0.01 | 2 | 12 | 50.00 |
| -5.00 | 5.00 | 60 | 12 | throws IllegalArgumentException: principal must be positive |
| 0.005 | 0 | 1 | 30 | 0.01 |
| 10.005 | 0.25 | 30 | 30 | 0.33 |
| 2501.00 | 5.00 | -1 | 60 | throws IllegalArgumentException: term must be positive |
| 1000000.00 | 0 | 12 | 60 | 83333.33 |
| -10.005 | 4.93 | 360 | 60 | throws IllegalArgumentException: principal must be positive |
| -0.01 | 19.99 | 1 | 360 | throws IllegalArgumentException: principal must be positive |
| 0.015 | 0.01 | 60 | 360 | 0.00 |
