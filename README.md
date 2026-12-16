# RuleKeeper (working name)

RuleKeeper finds the money rules hidden in Java code (rounding, interest, fees, limits), records how they behave on boundary inputs, and flags every change to that behavior.

It is being built for regulated Java teams (banks, insurers, fintechs) whose code is now partly written by AI, and who must show auditors that changes still follow the business rules. The verdict never comes from AI: examples are produced by running the code, and comparisons are computed.

> **Status: milestone M1 of 6.** The scanner, behavior sampler and before/after comparison work. AI rule proposals, approval screens and signed evidence come in later milestones (see Roadmap).

## What it does today

| Step | What happens | Uses AI? |
| --- | --- | --- |
| Scan | Parses Java source with the JDK's own parser and finds methods that handle money (BigDecimal, rounding modes, rate/fee/interest names, money in `double`) | No |
| Classify | Marks each method as a *pure calculation*, *side effects* (repositories, clients, console, field writes) or *nondeterministic* (clock, randomness). Only pure methods are ever run | No |
| Sample | Runs pure methods on boundary inputs: half-cent ties, sign changes, leap days, and one cent either side of every constant in the method | No |
| Record | Writes draft example tables (YAML for people, TSV for machines) and a Markdown report with honest coverage | No |
| Compare | Diffs two recorded runs and lists every input whose result changed | No |

No third-party runtime dependencies. RuleKeeper needs only a JDK (21+).

## Result on the demo bank

The `minibank-demo` module is a small bank with interest, fee and loan rules, plus five [planted bugs](minibank-demo/planted-bugs/README.md) modeled on real banking errors (leap-year interest, rounding conventions, a missing fee cap, an off-by-one threshold, a wrong payment frequency).

| | Leap year | Rounding | Fee cap | Threshold | Frequency |
| --- | --- | --- | --- | --- | --- |
| Demo's existing unit tests | missed | missed | missed | missed | missed |
| RuleKeeper before/after diff | caught | caught | caught | caught | caught |

See [a sample report](docs/sample-report.md) and [the diff for the leap-year bug](docs/sample-behavior-diff-leap-year.md).

## Build and run

Requirements: JDK 21 or newer, Maven 3.9 or newer.

```bash
mvn verify
```

Scan and sample the demo bank:

```bash
java -jar rulekeeper-core/target/rulekeeper-core-0.1.0-SNAPSHOT.jar sample \
  --src minibank-demo/src/main/java \
  --classes minibank-demo/target/classes \
  --out target/rulekeeper-out
```

Open `target/rulekeeper-out/report.md`. Example tables are in `target/rulekeeper-out/examples/`.

Compare two runs (exit code 1 means recorded behavior changed, which is useful in CI):

```bash
java -jar rulekeeper-core/target/rulekeeper-core-0.1.0-SNAPSHOT.jar diff \
  --baseline old-run/examples --current target/rulekeeper-out/examples --out behavior-diff.md
```

Run the planted-bug check (needs only a JDK and `patch`; on Windows use Git Bash):

```bash
./scripts/check-planted-bugs.sh
```

## Commands

```
rulekeeper scan   --src <dir> [--out <dir>]
rulekeeper sample --src <dir> --classes <dir> --out <dir> [--max-cases 60]
rulekeeper diff   --baseline <examples dir> --current <examples dir> [--out <file.md>]
```

## Project layout

```
rulekeeper-core/     scanner, input generator, sampler, diff, reports, command line
minibank-demo/       demo bank with money rules, typical tests, and planted-bugs/
scripts/             check-planted-bugs.sh
docs/                sample outputs
```

## Known limits (version 0.1)

- Only methods whose parameters are BigDecimal, int, long, double, boolean, LocalDate or enums are sampled. Others are listed as "not run" with the reason.
- Instance methods are sampled only when the class has a no-argument constructor.
- Side-effect detection is name-based (types ending in Repository, Client, Dao and similar; field writes; console and file I/O). It errs toward *not* running a method.
- Rules that span several methods or need a database are out of scope until recorded scenarios arrive in a later version.
- Example tables are drafts. Nothing is approved until a person reviews it (milestone M3).

## Roadmap

| Milestone | Scope | Status |
| --- | --- | --- |
| M0 | Validate the problem | Done through desk research; user interviews deferred to M4/M5 |
| M1 | Demo app, scanner, behavior sampler, before/after diff | **Done** |
| M2 | AI rule proposer (customer's own model), YAML rule format, JUnit check generator, PIT mutation gate | Next |
| M3 | Review screen (keep / bug / don't know), maker-checker approvals, GitHub Actions step | |
| M4 | Signed evidence report, open-source release, benchmark, public write-up | |
| M5 | Pilots with 2 to 3 teams | |

## License

To be chosen before the public release at M4. The current recommendation is Apache 2.0 for this core.
