# The money rules in your code, and proof they still hold

*December 2026. RuleKeeper is an open-source (Apache 2.0) tool for Java teams that handle money. This is what it
does, what it found, and where it falls short, with every number measured and reproducible from this repository.*

## One character, 25 dollars

A bank's policy says an overdraft of five dollars or less is free. In the code (this is from the demo bank in
the repository), that is one comparison:

```java
private static final BigDecimal GRACE_LIMIT = new BigDecimal("-5.00");
...
if (balance.compareTo(GRACE_LIMIT) >= 0) {
    return BigDecimal.ZERO;
}
```

A developer, or an AI assistant tidying up, changes `>=` to `>`. Now every customer overdrawn by exactly five
dollars pays a 25-dollar fee, against the bank's own policy. The tests still pass, because none of them tried
exactly five dollars.

Money rules break like this all the time, and quietly: a rounding mode changes from half-up to half-even, interest
divides by 365 on a leap day, a fee cap stops being applied, a biweekly loan is computed with 24 payments a year
instead of 26. Each is a small diff that a reviewer can easily read past. More of that code is now written by AI,
and regulated teams (banks, credit unions, insurers, fintechs) still have to show auditors that every change kept
to the business rules.

The usual answer is "write better tests". But the rules are rarely written down anywhere except in the code, and
nobody knows which boundaries matter until something breaks.

## What RuleKeeper does

RuleKeeper works in five steps. AI is optional and only ever suggests; it never decides.

1. **Find.** It parses Java source with the JDK's own parser and lists every method that handles money
   (`BigDecimal`, rounding modes, rate, fee and interest names, money held in `double`). It sorts each one into
   *pure calculation*, *side effects* (storage, network, other services, changing state) or *nondeterministic*
   (clock, randomness).
2. **Record.** It runs only the pure calculations, on boundary inputs: half-cent ties, sign changes, leap days,
   and one cent either side of every constant in the method. The results become example tables that people can
   read. Methods it did not run are listed, each with the reason.
3. **Approve.** A person answers one question per rule: **keep**, **bug** or **don't know**. "Don't know" still
   locks today's behavior. A bug claim needs a second, different person to confirm it, so one person alone can
   never unlock recorded behavior. An AI model of your choice can propose a one-sentence rule for each method, but
   every proposal is checked against the code and the recorded examples, and it stays a draft until a person
   answers.
4. **Check.** Decided rules become plain JUnit 5 tests that need nothing from RuleKeeper to run. On every pull
   request, a mutation test confirms the checks for the changed methods can actually fail.
5. **Prove.** RuleKeeper writes evidence for auditors: who decided each rule and when, fingerprints of the rule,
   the code and its check, test and mutation results, every money method not covered and why, and the tool's own
   limits. It is signed with your key (Ed25519), and anyone can verify it.

Three design choices matter more than the features:

- **The verdict never comes from AI.** Examples come from running the code, checks are ordinary JUnit, and
  comparisons are computed. Anyone can re-run the proof.
- **Only pure code is ever run.** Methods with side effects or nondeterminism are reported, never executed.
- **Coverage is honest.** RuleKeeper never claims full verification; every money method it did not check is
  listed with the reason.

It is self-hosted, needs only a JDK, and its core has no third-party runtime dependencies. Code goes nowhere
except, if you choose to use AI proposals, to the AI endpoint you pick, which can be your own model.

## Result on a demo bank

The repository includes a small demo bank with interest, fee and loan rules, its own unit tests (deliberately
ordinary ones), and five [planted bugs](../minibank-demo/planted-bugs/README.md), each modeled on a kind of error
that reaches real banks:

| Planted bug | Demo's own tests | RuleKeeper's before/after comparison | Generated checks |
| --- | --- | --- | --- |
| Leap year ignored in daily interest | missed | caught (6 examples changed) | caught |
| Wire fee rounds half-even instead of half-up | missed | caught (2) | caught |
| $50 wire fee cap removed | missed | caught (1) | caught |
| Overdraft of exactly $5.00 now charged | missed | caught (1) | caught |
| Biweekly loans use 24 payments a year | missed | caught (27) | caught |

The scanner found 11 money methods and ran the 7 pure ones on 334 inputs. The checks generated from the demo's
rules noticed 42 of 47 small code changes made by a mutation testing tool; of the five they missed, three change
a boundary in a way that gives the same result and two very likely do too.

A demo built by the same person who built the tool proves little on its own. So the next step was real code.

## Result on real code

RuleKeeper was pointed at two open-source projects it had never seen: [Apache Fineract](https://github.com/apache/fineract),
a core banking system used by microfinance banks, and [Joda-Money](https://github.com/JodaOrg/joda-money), a small
library of money types. The [full benchmark](benchmark/README.md) has every number and how to reproduce it.

**Finding works.** In Fineract, the scanner found 2,200 money methods and raised 16 warnings, on 13 methods.
Reading all 13 by hand: 9 are worth a person's review (money calculated in `double` or `float`, including the loan
installment formula, savings interest compounding, and two places that compare payment amounts as `float`, which
keeps only about seven significant digits). The other 4 are harmless. These are readings of the code, not
confirmed bugs.

**Real bugs, from source: 3 of 6.** Six money bugs that Fineract's developers later fixed were replayed: scan the
code just before each fix and just after. RuleKeeper flagged three of them before the fix, and the warning
disappeared after it. All three did money arithmetic in `double`. It missed the other three, which were
rounding-order and missing-rounding mistakes in otherwise correct `BigDecimal` code.

One caveat, stated plainly: the rule that catches two of the three (money converted to `double` *inside* a method)
was added during the benchmark, after RuleKeeper missed them. With the scanner as it was before, the score is 1 of
6. The rule is general, and it also produced most of the warnings on today's code, but 3 of 6 is not a result on
unseen data.

**Running real code mostly does not work yet.** Joda-Money: 0 of 79 money methods could run. Fineract's loan
modules: 61 of 574 ran, and only about 7 of those gave meaningful results. None of the methods the six bug fixes
touched could run outside a live Fineract server, so the run-and-compare part would have caught 0 of 6.

The reason is how real money code is written. The logic lives inside objects: a `Money` value, a loan, a
repayment installment, a Spring service with injected collaborators. And it depends on settings from the running
system: Fineract takes its rounding mode from each customer's (tenant's) configuration, and outside the server the
code throws "No tenant context available". The rounding those bugs are about is a setting, not just code.

**The benchmark also found bugs in RuleKeeper.** Five, all fixed with tests. One crashed a run on a single bad
method. The serious one: a method that changed an object's state through a setter generated by Lombok was
classified as pure, and RuleKeeper ran it. It ran on a throwaway object, so nothing was harmed, but it broke the
rule that only pure code is ever run. The scanner now treats calls to same-class methods with side effects, and to
setters the source does not declare, as side effects.

**Update, 23 December 2026.** The first gap below is now partly closed: a project can declare how its value types are
built. Joda-Money went from 0 to 72 of 79 methods. Fineract hardly moved, because its `Money` reads the tenant's
settings when it is built, so RuleKeeper refuses it. The work also showed two mistakes in version 0.1.0: 6 of the 61
Fineract methods above had recorded memory addresses instead of results, and 13 of the others reached shared state or
changed another object through a different class, so they should not have been run. Both are fixed after 0.1.0. The
[benchmark update](benchmark/README.md#update-23-december-2026-declared-value-types) has the numbers.

## What this means

On real banking code today, RuleKeeper's scanner is useful on its own: a short, readable list of money methods,
how each is classified, warnings worth an afternoon, and an honest list of what was not checked. The full loop
(record, approve, check, prove) works on code written as standalone calculations, as in the demo.

To run real code like Fineract's, three things are needed, in this order:

1. **Inputs built from the project's own value types.** For example, "a `Money` is made with
   `Money.of(currency, amount)`", declared once per project. 66 of Joda-Money's 79 money methods did not run only
   because they need a `Money`, `BigMoney` or `CurrencyUnit`. *Built since: all 66 now run.*
2. **A declared context.** For example, "run with a tenant whose rounding mode is half-even", so settings the
   server normally supplies become an explicit, recorded part of every example. With the first item, this would
   open up the calculation behind one of the six Fineract bugs (early-termination interest).
3. **Builders for domain objects**, such as a loan or an installment, from a small description.

## Try it

You need JDK 21 or newer and Maven 3.9 or newer.

```bash
mvn verify
java -jar rulekeeper-core/target/rulekeeper-core-0.2.0-SNAPSHOT.jar sample \
  --src minibank-demo/src/main/java --classes minibank-demo/target/classes --out target/rulekeeper-out
./scripts/check-planted-bugs.sh
```

Open `target/rulekeeper-out/report.md` to see what was found and recorded. The [README](../README.md) covers rules,
the review screen, the GitHub Actions workflow and signed evidence. To try it on your own code, point `--src` at
your source folder and `--classes` at your compiled classes plus their libraries, and start with the report.

RuleKeeper is early, built by one person, and looking for two or three Java teams in regulated industries who
want to try it on their own money code. What matters most right now is learning which of the three gaps above
blocks real teams first.
