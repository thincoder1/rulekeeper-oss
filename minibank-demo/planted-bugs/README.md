# Planted bugs

Five small, realistic changes to the mini-bank's money rules. Each one is modeled on a kind of error that has reached real banks. They test whether a tool can catch rule changes that ordinary unit tests miss.

| Patch | What changes | Real-world pattern | Existing tests | RuleKeeper |
| --- | --- | --- | --- | --- |
| `01-leap-year-ignored` | Daily interest always divides by 365, even in 2024 | Leap-year and day-count errors in interest calculations | Pass (missed) | Caught: 6 examples changed |
| `02-wire-fee-rounding-changed` | Wire fee rounds half-even instead of half-up | Rounding-convention differences in loan and fee calculations | Pass (missed) | Caught: 2 examples changed |
| `03-wire-fee-cap-removed` | The $50.00 maximum wire fee is no longer applied | Fee caps promised in terms but not enforced in code | Pass (missed) | Caught: 1 example changed |
| `04-overdraft-grace-boundary` | An overdraft of exactly $5.00 is now charged | Off-by-one at a threshold (`>` instead of `>=`) | Pass (missed) | Caught: 1 example changed |
| `05-biweekly-period-count` | Biweekly loans use 24 payments a year instead of 26 | Wrong formula after a repayment-frequency change | Pass (missed) | Caught: 27 examples changed |

Measured on 2026-12-15: the demo's 6 existing tests passed against every bug; RuleKeeper's before-and-after comparison flagged all 5.

## Try one by hand

From the `minibank-demo` folder (on Windows, use Git Bash):

```bash
patch -p1 < planted-bugs/01-leap-year-ignored.patch      # plant the bug
mvn -q test                                             # existing tests still pass
patch -p1 -R < planted-bugs/01-leap-year-ignored.patch   # remove it again
```

Or with git, from the repository root:

```bash
git apply --directory=minibank-demo minibank-demo/planted-bugs/01-leap-year-ignored.patch
git apply -R --directory=minibank-demo minibank-demo/planted-bugs/01-leap-year-ignored.patch
```

## Check all five automatically

```bash
./scripts/check-planted-bugs.sh
```
