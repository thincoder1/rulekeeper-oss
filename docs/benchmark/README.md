# Benchmark: RuleKeeper on real open-source money code

Run 21 December 2026. RuleKeeper was pointed at two real Java projects it had never seen. It was not tuned for
either project, apart from the scanner changes listed under "What the benchmark changed in RuleKeeper", which are
reported openly because they were made after seeing these projects.

| Project | What it is | Version used |
| --- | --- | --- |
| [Apache Fineract](https://github.com/apache/fineract) | Open-source core banking (loans, savings, shares), used by microfinance banks | `94ea7ca5c0` (20 Dec 2026) |
| [Joda-Money](https://github.com/JodaOrg/joda-money) | Small library of money types (`Money`, `BigMoney`, `CurrencyUnit`) | `39d5bbf91c` (14 Dec 2025) |

> **Update, 23 December 2026:** RuleKeeper can now build a project's own value types from a types file. On
> Joda-Money that takes the methods that ran from 0 to 72 of 79; on Fineract it changes little. It also showed that
> some figures and one safety claim below were wrong. See [Update: declared value types](#update-23-december-2026-declared-value-types).
> Sections 1 to 3 are the results of version 0.1.0 and are left as they were measured.

Three questions:

1. **Find:** how many money methods does the scanner find, and are its warnings worth reading?
2. **Run:** how many can be run safely, and why not the rest?
3. **Real bugs:** six money bugs that Fineract's developers later fixed. Would RuleKeeper have noticed them?

## Summary

| Question | Result |
| --- | --- |
| Find | Fineract: **2,200 money methods** in 14 modules; **16 warnings** on 13 methods. A person read all 13: 9 are worth review (money calculated in `double` or `float`), 4 are harmless |
| Run | Joda-Money: **0 of 79** could run. Fineract loan modules: **61 of 574** ran, but only **about 7** gave meaningful results (the loan payment formula, charge percentage and cap, rounding helpers) |
| Real bugs, read from source | **3 of 6** flagged before the fix, warning gone after it |
| Real bugs, by running the code | **0 of 6**: none of the methods the fixes touched can be run outside a running Fineract |

The honest reading: on real banking code, **the scanner is useful today; the run-and-compare part mostly is not yet.**
Real money logic lives inside objects (a loan, an installment, a `Money` value) and depends on settings from the
running server (Fineract's rounding mode comes from the tenant's configuration). RuleKeeper today can only run
standalone calculations with plain inputs, like the demo bank's. What that needs is listed under "What this means".

## 1. Find

Fineract, every module with a `src/main/java` folder (34, of which 14 have money code):

| Module | Money methods | Pure calculation | Side effects | Nondeterministic | Warnings |
| --- | ---: | ---: | ---: | ---: | ---: |
| fineract-provider | 630 | 343 | 286 | 1 | 3 |
| fineract-loan | 480 | 316 | 164 | 0 | 7 |
| fineract-working-capital-loan | 317 | 197 | 120 | 0 | 0 |
| fineract-savings | 315 | 233 | 82 | 0 | 0 |
| fineract-core | 225 | 192 | 33 | 0 | 4 |
| fineract-progressive-loan | 94 | 64 | 30 | 0 | 0 |
| fineract-shares | 43 | 26 | 17 | 0 | 1 |
| fineract-accounting | 21 | 16 | 5 | 0 | 1 |
| fineract-investor | 18 | 7 | 11 | 0 | 0 |
| fineract-account-transfer | 17 | 14 | 3 | 0 | 0 |
| fineract-tax | 14 | 12 | 2 | 0 | 0 |
| fineract-branch | 12 | 9 | 3 | 0 | 0 |
| fineract-rates | 10 | 5 | 5 | 0 | 0 |
| fineract-charge | 4 | 4 | 0 | 0 | 0 |
| **Total** | **2,200** | **1,438** | **761** | **1** | **16** |

"Pure calculation" means the scanner saw no side effects. It does not mean the method can be run: see section 2.

### The 16 warnings, read by a person

Every warning is about money handled in binary floating point (`double` or `float`), which cannot hold cents exactly.
The judgement below is the founder's reading of the code, not a confirmed bug; none has been reported upstream.

| Method | What the code does | Judgement |
| --- | --- | --- |
| `FinanicalFunctions.pmt` (2 warnings) | Computes the loan installment amount in `double` | Worth review |
| `FinanicalFunctions.nop` (2) | Computes the number of payments from an installment amount in `double` | Worth review |
| `LoanApplicationTerms.paymentPerPeriod` (2) | Converts the balance and rate to `double` and calls `pmt` | Worth review |
| `LoanApplicationTerms.calculateTotalDueForEqualInstallmentRepaymentPeriod` | Turns the `double` installment back into money | Worth review |
| `EndOfDayBalance.calculateInterestOnBalanceAndInterest` | Compounds savings interest with `Math.pow` on `double` | Worth review |
| `Money.roundToMultiplesOf` | Rounds an amount to a multiple (for example 50) in `double` | Worth review |
| `AccountTransfersWritePlatformServiceImpl.refundByTransfer` | Compares two amounts as `float` (about 7 significant digits: 1,234,567.89 and 1,234,567.88 can compare equal) | Worth review |
| `LoanTransactionWritePlatformServiceImpl.checkIfLoanIsPaidInAdvance` | Same `float` comparison | Worth review |
| `ShareAccountTransaction.createRedeemTransaction` | `new BigDecimal(amount.doubleValue())`, which turns 0.1 into 0.1000000000000000055511151231257827… | Worth review |
| `SavingsTransactionDTO.isOverdraftTransaction` | `amount.doubleValue() > 0` | Harmless |
| `AbstractWorkbookPopulator.writeBigDecimal` | Writes a number into a spreadsheet export | Harmless |
| `Money.copy(double)` | Accepts an amount as `double` | Harmless here (style) |
| `Money.plus(double)` | Accepts an amount as `double` | Harmless here (style) |

9 of 13 methods worth a person's time is a good rate for a warning list; 16 warnings in 2,200 methods is short
enough to read in an afternoon.

Joda-Money: 79 money methods (71 pure, 8 side effects) and 14 warnings, all on methods that accept an amount as
`double` for convenience (for example `BigMoney.of(currency, double)`, which converts it with `BigDecimal.valueOf`).
For a library that offers such methods on purpose, these are noise.

## 2. Run

RuleKeeper only runs methods it classifies as pure, on generated boundary inputs, in a separate class loader.

**Joda-Money: 0 of 79 ran.**

| Reason not run | Methods |
| --- | ---: |
| Needs an object (a `Money`) that cannot be created without arguments | 47 |
| No input generator for a parameter type (`CurrencyUnit` 19, other 5) | 24 |
| Touches state | 8 |

**Fineract, loan modules (`fineract-loan`, `fineract-progressive-loan`): 61 of 574 ran.**

| Reason not run | fineract-loan | fineract-progressive-loan |
| --- | ---: | ---: |
| No input generator for a parameter type (`Loan` 58, `String` 21, `MathContext` 20, `MonetaryCurrency` 11, `LoanTransaction` 11, …) | 185 | 59 |
| Touches state or external systems | 164 | 30 |
| Needs an object that cannot be created without arguments | 48 | 3 |
| Could not create an input object | 22 | 0 |
| Failed while loading (a generated class missing from the build) | 2 | 0 |
| **Ran** | **59** | **2** |

Of the 61 that ran, only some results mean anything:

| What the recorded results are | Methods |
| --- | ---: |
| Real results on varied inputs | 16 |
| One result with no inputs (a getter on an empty object) | 31 |
| Every input threw `NullPointerException` (empty object) | 10 |
| Every input threw "No tenant context available" | 3 |
| Every input threw for another reason | 1 |

About 7 of the 16 are money rules: `FinanicalFunctions.pmt` and `nop` (the loan payment formula),
`LoanCharge.percentageOf`, `LoanCharge.minimumAndMaximumCap`, `LoanCharge.isGreaterThanZero`,
`LoanRepaymentScheduleInstallment.setScaleAndDefaultToNullIfZero` and `zeroIfNull`. The rest build data objects.

## 3. Real bugs

Six fixes from Fineract's history, each a money calculation that gave wrong results:

| Fix | Issue | What was wrong | Flagged before the fix | Warning gone after |
| --- | --- | --- | --- | --- |
| cacfdcac6f | FINERACT-3328 | Early-termination interest: daily rate rounded before multiplying | no | n/a |
| ff9f04f8e8 | FINERACT-3311 | Foreclosure interest prorated in `double` | yes (2) | yes |
| 3deaddd879 | FINERACT-3352 | Cumulative accrual interest prorated in `double` | yes (1) | yes |
| e02420f998 | FINERACT-1981 | Interest rounded per sub-period instead of once | no | n/a |
| dd05ca2195 | FINERACT-2955 | Prorated charge tax not rounded to the currency scale | no | n/a |
| 96870c7c98 | FINERACT-3346 | Share dividends computed in `double` did not add up | yes (1) | yes |

**From source alone: 3 of 6.** The three it catches are all `double` arithmetic, and each warning names the method
the fix later changed. The three it misses are rounding-order and missing-rounding mistakes in correct
`BigDecimal` code: nothing in the text looks wrong; only running the code shows them.

Caveat: the rule that catches FINERACT-3352 and FINERACT-3346 (money converted to `double` *inside* a method) was
added during this benchmark, after RuleKeeper missed them. With the scanner as it was before, the score is
**1 of 6** (only FINERACT-3311, whose method returns `double`). The rule is general, not written for these
methods, and it produced 11 of the 16 warnings above on today's code, but the 3 of 6 is not an unseen test.

**By running the code: 0 of 6.** RuleKeeper finds a changed rule by recording a method's behavior and comparing.
For that it must run the method, and none of the methods these fixes touched can be run in isolation:

| Fix | Method today | Why it cannot run |
| --- | --- | --- |
| FINERACT-3328 | `ProratedInterestCalculator.calculate(Money, LocalDate, …)` | No input generator for `Money`; also reads the tenant's rounding |
| FINERACT-3311 | `LoanBalanceService.calculateInterestForDays(int, BigDecimal, int)` | Belongs to a Spring service built with injected collaborators |
| FINERACT-3352 | `AbstractCumulativeLoanScheduleGenerator.getPeriodInterestTillDate(LoanRepaymentScheduleInstallment, LocalDate)` | Needs a repayment installment entity |
| FINERACT-1981 | `InterestPeriod.getCalculatedDueInterest()` and callers | Result depends on the object's mutable state |
| FINERACT-2955 | `LoanJournalEntryPosterImpl.prorateChargeTaxes(LoanTransaction)` | Reads earlier payments from the database |
| FINERACT-3346 | `ShareProductDividendAssembler.calculateDividends(…)` | Reads share accounts from the database |

Four of the six call `MoneyHelper.getMathContext()` directly, and all six work with Fineract's `Money` type, which
falls back to it when no rounding is passed in. It reads the rounding mode configured for the current tenant and
throws "No tenant context available" outside a running server. So the rounding these bugs are about is a
setting, not code: a check that runs the method must say which rounding mode it assumes.

Because none could run, re-introducing the bugs and rebuilding Fineract would show nothing; that step was not done.

## What the benchmark changed in RuleKeeper

The benchmark found five problems in RuleKeeper itself. All are fixed in the same change, with tests:

1. **One failing method stopped the whole run** (Joda-Money: a result whose `toString` threw). Now that method
   is reported as not run, with the reason, and a result that cannot be printed is recorded as such.
2. **Objects were created through private constructors** meant only for serialization (Joda-Money), giving
   half-built objects and meaningless results. A private no-argument constructor no longer counts.
3. **Money converted to `double` inside a method body was not flagged**, only `double` in the signature.
4. **Calls to other services were treated as pure** (Fineract's `*ReadPlatformService` reads the database), and
   Lombok's `@RequiredArgsConstructor` was invisible, so Spring services looked creatable. Calls to a `…Service` or
   `…Handler` now count as side effects, and Lombok constructor annotations are read.
5. **A method that changes state through a setter was run.** `LoanRepaymentScheduleInstallment.updatePrincipal`
   calls `setPrincipal`, which Lombok writes; the scanner only looked for direct field writes, so it called the
   method pure and RuleKeeper ran it. No harm came of it (it ran on a throwaway object made for the run), but it
   broke the rule that only pure code is ever run. A method that calls a same-class method with side effects, or a
   setter the source does not declare, now counts as having side effects.

After these fixes, 107 + 153 Fineract methods moved from "pure" to "side effects" (1,698 → 1,438), and all
RuleKeeper tests, both planted-bug checks (5 of 5) and the demo still pass.

Known gaps that remain:

- Hidden global state in *other* classes (such as Fineract's tenant context) is not detected; the sampler records
  the exception instead, which is honest but not useful.
- Loading a class runs its static initializer. Fineract's were not reviewed one by one.
- Lombok `@Setter` is recognized only by the `setX` naming convention.

## What this means

For RuleKeeper to run real banking code, three things are needed, in this order of value:

1. **Input generators for the customer's own value types**, such as `Money`, `MonetaryCurrency` and
   `CurrencyUnit`, declared once per project (for example "a `Money` is built with `Money.of(currency, amount)`").
   *Built since; see the update below. This line used to say it would cover 19 Joda-Money methods and
   `ProratedInterestCalculator`. Both were wrong: it covers 66 Joda-Money methods, and `ProratedInterestCalculator`
   also needs the next item.*
2. **A declared context**, such as "run with a tenant whose rounding mode is HALF_EVEN", so settings read from the
   server become an explicit, recorded part of each example.
3. **Builders for domain objects** (a loan, an installment) from a small description, for the stateful methods.

Until then, on code like Fineract the scanner's warnings and coverage list are the main value, and the
run-and-compare checks apply to code written as standalone calculations.

## Update, 23 December 2026: declared value types

A project can now say in a small file how its value types are built, for example "a `Money` is made with
`Money.of(currency, amount)`". The files used here are [`types/joda-money-types.yaml`](types/joda-money-types.yaml) and
[`types/fineract-types.yaml`](types/fineract-types.yaml). Before building a type, RuleKeeper follows the code that
builds and prints it through every class of the project, and refuses the type if that code has side effects. The
same versions of both projects were used.

### Methods that ran

"Two or more results" counts methods that gave at least two different results that are not errors. The rest ran, but
their examples say little about a rule.

| Code | Money methods | Version 0.1.0: ran | Two or more results | With a types file: ran | Two or more results |
| --- | ---: | ---: | ---: | ---: | ---: |
| Joda-Money | 79 | 0 | 0 | **72** | **72** |
| fineract-core | 225 | 35 | 29 | 34 | 32 |
| fineract-loan | 480 | 59 | 5 | 41 | 4 |
| fineract-progressive-loan | 94 | 2 | 0 | 0 | 0 |

**Joda-Money.** 66 of the 72 come from the types file. The other 6 (`BigMoney.plus` and relatives) come from a
separate scanner fix: `amount.add(…)` on a `BigDecimal` field was taken for a change to a collection. That fix also
moved 7 Fineract methods from "side effects" to "pure". The 7 methods that still do not run take a text, an
interface or a parser object (5), or change state (2). Of the 3,653 recorded examples, 185 are errors.

One vouch was needed: `CurrencyUnit` loads its list of currencies when first used, which RuleKeeper cannot judge.
The file names the benchmark setup, not a person, as the one who vouched.

**Fineract.** Its `Money` is **refused**, as it should be: building one reads the current tenant's rounding mode
through a cache and a `ThreadLocal`. 36 methods in `fineract-core` and `fineract-loan` are now listed with that as
the reason. Four `MathUtil` methods that take a `MathContext` are new. None of the six real bugs can be caught by
running yet: still **0 of 6**. The next step is the declared context (item 2 above).

### Fewer Fineract methods run, on purpose

Two mistakes in version 0.1.0 made its Fineract numbers look better than they were:

- **7 tables held memory addresses** such as `EmiChangeOperation@4db4c89`, which differ on every run (1 in
  `fineract-core`, 4 in `fineract-loan`, 2 in `fineract-progressive-loan`). So 6 of the "61 of 574 that ran" recorded
  nothing usable, and the output was not the same on every run, which RuleKeeper promises. Such methods are now
  listed as "run, but not recorded".
- **17 of the 89 other methods that ran reach state outside their own class**, such as the tenant's settings or a field
  of another object (4 in `fineract-core`, 13 in `fineract-loan`). Version 0.1.0 looks for side effects only in the
  method's own class, so it ran them, against its own rule that only pure code is ever run. "Known gaps" above
  mentions this; it had not been counted. In 10 of the 17, most inputs ended in "No tenant context available", which
  shows the tenant's settings were being looked up.

Both are fixed after version 0.1.0. Every method is now followed through all project classes before it is run, with or
without a types file. The 17 are refused, and so is one more whose calls could not be followed.

| Without a types file | Version 0.1.0: ran | Now: ran | Two or more results |
| --- | ---: | ---: | ---: |
| fineract-core | 35 | 30 | 28 |
| fineract-loan, with `fineract-core`'s source given | 59 | 41 | 4 |
| fineract-loan on its own | 59 | 9 | 4 |
| fineract-progressive-loan, with both others' source given | 2 | 0 | 0 |

A project split into modules has to name the other modules' source folders with `--follow-src`. Otherwise calls into
them cannot be followed and those methods are not run; the report says so. Following calls also takes time: on a
busy laptop these modules took 17 to 41 seconds, against 5 to 12 seconds with version 0.1.0.

### Do the examples catch changed rules?

Six bugs were planted in copies of Joda-Money: a conversion that ignores the rounding mode, two methods that assume
two decimals, `Money.of` rounding twice, a subtraction that rounds too early, and a negative conversion rate
accepted. The list was fixed before the first run. The generated checks are plain JUnit (3,593 tests for 71 methods)
and pass on the unchanged code.

| | Before/after diff | Generated checks |
| --- | --- | --- |
| First run | 4 of 6 | 4 of 6 |
| After one change to the generated inputs | **5 of 6** | **5 of 6** |

**5 of 6 is not an unseen result.** The first run missed the negative rate, because the starting example converted euros
to euros, which always fails. A currency passed next to a `Money` now starts at a different currency; the change is
general, but it was made after seeing the miss. The bug still missed is the double rounding: it only shows on
amounts with four or more decimals (such as 0.0045), and the generated amounts have at most three. These bugs were
also chosen by the maker of the tool, and Joda-Money's own tests were not run against them.

### What is still missing

- The scanner finds a money method by `BigDecimal`, rounding and money names in that method. A method whose money is
  only visible through a type, such as `plus(Money other) { return new Money(amount.add(other.amount)); }`, is not
  found, so it is not listed as uncovered either. How many there are was not counted.
- A person can vouch for library code that does have side effects. If that code changes an input or gives a
  different result the second time, the table is thrown away; other effects are not noticed.
- A vouch names a class, not a version of it. Evidence records who vouched and the types file's fingerprint.

## How to reproduce

Needs RuleKeeper built (`mvn -q package -pl rulekeeper-core`), git, and for Fineract a full clone:

```bash
git clone https://github.com/apache/fineract.git ~/rulekeeper-bench/fineract
scripts/benchmark/fineract-real-bugs-static.sh ~/rulekeeper-bench/fineract
```

The real-bug check reads source only and needs no Fineract build. The other numbers come from:

```bash
# scan one module
java -jar rulekeeper-core/target/rulekeeper-core-0.2.0-SNAPSHOT.jar scan \
  --src ~/rulekeeper-bench/fineract/fineract-loan/src/main/java --out out/fineract-loan
# Joda-Money: build with mvn compile, then
java -jar rulekeeper-core/target/rulekeeper-core-0.2.0-SNAPSHOT.jar sample \
  --src joda-money/src/main/java --classes joda-money/target/classes --out out/joda
```

The jar name is that of the current source; the numbers in sections 1 to 3 need the
[v0.1.0 release](https://github.com/thincoder1/rulekeeper-oss/releases/tag/v0.1.0). For the update, add `--types docs/benchmark/types/joda-money-types.yaml` to the Joda-Money command. For
`fineract-loan`, add `--types docs/benchmark/types/fineract-types.yaml --follow-src` with `fineract-core`'s source
folder, because `Money` lives there. The planted bugs:

```bash
scripts/benchmark/joda-money-planted-bugs.sh ~/rulekeeper-bench/joda-money
```

Running Fineract's code needed its build: Gradle 9.9 with Docker running (its build starts a PostgreSQL container
to generate database query classes). Fineract asks for a Java 25 toolchain; the machine had Java 21 and 26, so in
the local copy only, `build.gradle` was changed from `JavaLanguageVersion.of(25)` to `of(26)`, and RuleKeeper ran
on Java 26 with `--classes` set to the module's classes plus its runtime classpath from Gradle. Machine: Apple M1,
macOS, Docker 29.4 (arm64).
