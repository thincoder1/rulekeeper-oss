# RuleKeeper (working name)

RuleKeeper finds the money rules hidden in Java code (rounding, interest, fees, limits), records how they behave on boundary inputs, and flags every change to that behavior.

It is being built for regulated Java teams (banks, insurers, fintechs) whose code is now partly written by AI, and who must show auditors that changes still follow the business rules. The verdict never comes from AI: examples are produced by running the code, and comparisons are computed.

> **Status: early, milestone M4 done.** The scanner, behavior sampler, before/after comparison, rule files, JUnit check generator, AI rule proposer, mutation gate, review screen with maker-checker, GitHub Actions workflow and signed evidence work. Read [the write-up](docs/write-up.md) for what it does and what it found on real code (see Roadmap).

## What it does today

| Step | What happens | Uses AI? |
| --- | --- | --- |
| Scan | Parses Java source with the JDK's own parser and finds methods that handle money (BigDecimal, rounding modes, rate/fee/interest names, money in `double`) | No |
| Classify | Marks each method as a *pure calculation*, *side effects* (repositories, clients, console, field writes) or *nondeterministic* (clock, randomness). Only pure methods are run, after following their calls through the project's other classes | No |
| Sample | Runs pure methods on boundary inputs: half-cent ties, sign changes, leap days, and one cent either side of every constant in the method | No |
| Record | Writes draft example tables (YAML for people, TSV for machines) and a Markdown report with honest coverage | No |
| Compare | Diffs two recorded runs and lists every input whose result changed | No |
| Draft rules | Writes one rule file per sampled method under `rules/`, with status `draft`. Never changes a rule a person has decided | No |
| Propose rules (optional) | Asks an AI model you choose to guess a one-sentence rule and properties for each draft. Every guess is checked: cited lines must exist, properties must hold for every recorded example. Nothing is ever approved | Yes, only to propose |
| Evidence | Writes `evidence.json` for auditors (who decided each rule and when, fingerprints of the rule, the code and its check, test and mutation results, every method not covered, the tool's limits), signed with your own Ed25519 key, plus a readable `evidence.md` | No |
| Generate checks | Turns `approved` and `unknown` rules into plain JUnit 5 tests that need nothing from RuleKeeper to run. Invalid rules (missing approver, a property the recorded examples contradict, a rounding mode the source no longer uses) stop the run | No |

No third-party runtime dependencies. RuleKeeper needs only a JDK (21+).

## Result on the demo bank

The `minibank-demo` module is a small bank with interest, fee and loan rules, plus five [planted bugs](minibank-demo/planted-bugs/README.md) modeled on real banking errors (leap-year interest, rounding conventions, a missing fee cap, an off-by-one threshold, a wrong payment frequency).

| | Leap year | Rounding | Fee cap | Threshold | Frequency |
| --- | --- | --- | --- | --- | --- |
| Demo's existing unit tests | missed | missed | missed | missed | missed |
| RuleKeeper before/after diff | caught | caught | caught | caught | caught |
| Checks generated from rules (M2) | caught | caught | caught | caught | caught |

See [a sample report](docs/sample-report.md) and [the diff for the leap-year bug](docs/sample-behavior-diff-leap-year.md).

## Try it without building

Needs only Java 21 or newer. Download `rulekeeper-core-0.1.0.jar` from the [v0.1.0 release](https://github.com/thincoder1/rulekeeper-oss/releases/tag/v0.1.0), then point it at your own code:

```bash
java -jar rulekeeper-core-0.1.0.jar scan --src path/to/your/src/main/java --out rulekeeper-out
```

Open `rulekeeper-out/report.md`: every money method found, how each is classified, and warnings. To also run the pure calculations, use `sample` and add `--classes` with your compiled classes and their libraries (see below).

> The 0.1.0 jar does not have `--types` or the check that follows calls into other classes (see Known limits). Build from source to get them.

## Build and run

Requirements: JDK 21 or newer, Maven 3.9 or newer.

```bash
mvn verify
```

Scan and sample the demo bank:

```bash
java -jar rulekeeper-core/target/rulekeeper-core-0.2.0-SNAPSHOT.jar sample \
  --src minibank-demo/src/main/java \
  --classes minibank-demo/target/classes \
  --out target/rulekeeper-out
```

Open `target/rulekeeper-out/report.md`. Example tables are in `target/rulekeeper-out/examples/`.

**Before a method is run, its code is checked.** RuleKeeper follows its calls through every class of the project. A side effect anywhere (shared state, clock, files, a changed object) means it is not run, and nobody can override that. If your code is split into modules, add the other modules' source folders with `--follow-src`; otherwise methods that call into them are not run, and the report says so.

Compare two runs (exit code 1 means recorded behavior changed, which is useful in CI):

```bash
java -jar rulekeeper-core/target/rulekeeper-core-0.2.0-SNAPSHOT.jar diff \
  --baseline old-run/examples --current target/rulekeeper-out/examples --out behavior-diff.md
```

Run the planted-bug check (needs only a JDK and `patch`; on Windows use Git Bash):

```bash
./scripts/check-planted-bugs.sh
```

Run the M2 gate: the generated checks in `minibank-demo/src/test/java` must fail for every planted bug (needs Maven; run `mvn verify` once first):

```bash
./scripts/check-generated-checks.sh
```

## Rules and checks

Draft a rule file for every sampled method, then generate checks from the decided ones:

```bash
java -jar rulekeeper-core/target/rulekeeper-core-0.2.0-SNAPSHOT.jar rules \
  --src minibank-demo/src/main/java --classes minibank-demo/target/classes --rules minibank-demo/rules
java -jar rulekeeper-core/target/rulekeeper-core-0.2.0-SNAPSHOT.jar checks \
  --src minibank-demo/src/main/java --rules minibank-demo/rules --out minibank-demo/src/test/java
```

### Your own value types (Money and similar)

Methods that take, return or belong to a type such as `Money` need to know how to build one. Say so once, in a file such as `rulekeeper-types.yaml`, and pass it with `--types` to `sample`, `rules`, `checks`, `review`, `evidence` and `verify-evidence`:

```yaml
types:
  - type: "org.joda.money.CurrencyUnit"
    build: "of(String currencyCode)"              # one public static factory, or "new CurrencyUnit(...)"
    values: {currencyCode: ["EUR", "JPY", "BHD"]} # values to try; required for text, optional for the rest
    show: "getCode()"                             # what to record for a result; toString() if left out
  - type: "org.joda.money.Money"
    build: "of(CurrencyUnit currency, BigDecimal amount)"
    amount: "getAmount()"                         # lets scale, minimum and similar apply to a Money result
vouched:
  - code: "org.joda.money.CurrencyUnit"
    by: "Your Name"
    at: "2026-12-23"
    reason: "Loads its currency list from its own jar when first used; nothing changes it."
```

- Examples record the parts (`price.currency`, `price.amount`; `this.amount` for the object a method is called on), so generated checks rebuild the objects in plain Java, without RuleKeeper.
- **Before anything is built, the code is checked.** The factory, `show` and `amount` are followed in the same way as the methods. If one has a side effect, the type is refused, and so is every method that needs it.
- **Code it cannot follow** (a library, or code a class runs when first used) is refused unless a named person vouches for it, with a date and a reason. Reports and evidence show who vouched for what.
- Every example gets new objects and is run twice. If an input changed, the results differ, or the result prints as a memory address, the method is listed as "run, but not recorded".
- The file is optional, and it is also where a person vouches for code when no type needs declaring (`types:` may be left empty).

Optionally, have an AI model propose a sentence and properties for each draft first. Each proposer is a separate module, so `rulekeeper-core` keeps no third-party dependencies. All proposers send the same instructions and are checked the same way.

With Claude (`rulekeeper-ai-claude`):

```bash
ant auth login   # or set ANTHROPIC_API_KEY; ANTHROPIC_BASE_URL can point at your own gateway
java -cp "rulekeeper-core/target/rulekeeper-core-0.2.0-SNAPSHOT.jar:rulekeeper-ai-claude/target/rulekeeper-ai-claude-0.2.0-SNAPSHOT.jar:rulekeeper-ai-claude/target/lib/*" \
  rulekeeper.cli.Main propose --src minibank-demo/src/main/java --rules minibank-demo/rules --proposer claude
```

With Gemini (`rulekeeper-ai-gemini`), using a Gemini API key from Google AI Studio:

```bash
export GOOGLE_API_KEY=...   # create one at https://aistudio.google.com/apikey
java -cp "rulekeeper-core/target/rulekeeper-core-0.2.0-SNAPSHOT.jar:rulekeeper-ai-gemini/target/rulekeeper-ai-gemini-0.2.0-SNAPSHOT.jar:rulekeeper-ai-gemini/target/lib/*" \
  rulekeeper.cli.Main propose --src minibank-demo/src/main/java --rules minibank-demo/rules --proposer gemini
```

- Sent per draft method: its source lines, its class's field declarations, the methods of the same class it calls (so a method that only delegates can be described), and up to 40 recorded examples. Nothing else from the codebase: no other classes, no callers.
- Default mode is one Message Batch (half price, usually done within an hour). Stopping and rerunning collects the same batch instead of paying again. `--mode sync` asks one method at a time, with server-side refusal fallbacks on. `--model` (default `claude-opus-5-5`) and `--effort` (default `high`) are optional.
- Gemini asks one method at a time, pausing `--pause-seconds` (default 5) between requests to stay under free-tier rate limits; a method that hits a limit is asked again on the next run. `--model` defaults to `gemini-3.8-flash`. **On Google's free tier, what you send may be used to improve Google's products and read by human reviewers:** use it only for code you may share, such as this demo. Customer code needs a paid tier or an on-premises model.
- Each guess lands in the rule's `proposal:` section with who proposed it, when, and the cited lines. Properties that a recorded example contradicts are dropped and listed under `proposal.rejected`. A guess with no real cited line is discarded. The status stays `draft`.

A person decides each rule in the review screen (below) or by editing its file: `approved`, `unknown` (not sure, but behavior stays locked) or `bug`. A bug claim needs a reason, and it keeps behavior locked until a second, different person confirms it (maker-checker): one person alone can never unlock recorded behavior. Approved rules, unknown rules and unconfirmed bug claims become checks; a confirmed bug does not. A rule may also state a few fixed properties (rounding, scale, minimum, maximum, never negative, never decreases in an input); each must hold for every recorded example or the rule is rejected.

The demo's rules are marked `unknown` by the demo setup, not approved by a person, so they lock current behavior without claiming it is correct.

## Review screen

```bash
java -jar rulekeeper-core/target/rulekeeper-core-0.2.0-SNAPSHOT.jar review \
  --src minibank-demo/src/main/java --rules minibank-demo/rules --reviewer "Your Name"
# open http://127.0.0.1:8765/
```

- Lists rules waiting for a decision, bug claims waiting for a second person, rules locked as "don't know", decided rules, and money methods with no rule (with the reason each was not run).
- Each rule page shows the rule sentence (marked as an AI guess when it is one, with its cited lines), its properties, the recorded examples, the method's code and the same-class methods it calls.
- Three answers: **keep**, **bug** (needs a reason) and **don't know**. The person may correct the sentence. A bug claim shows "confirm bug" and "not a bug" to anyone except the person who made it.
- Answers are written to the rule files; regenerate the checks and commit both. Approved rules and confirmed bugs are final in the screen: changing them means editing the file, which the change history records.
- Listens on 127.0.0.1 only, uses only the JDK's built-in web server, refuses forms not made by the screen itself and requests addressed to another host, and refuses an answer to a page that changed since it was opened.
- The reviewer name is self-declared. The commit and the pull request review are the stronger record of who decided; signed evidence proves the record was not changed afterwards.

## On every change (GitHub Actions)

`.github/workflows/rulekeeper.yml` runs on every pull request and every push to `main`:

1. Builds and runs all tests.
2. Fails if a rule is invalid or the generated checks are out of date with the rule files.
3. Runs both planted-bug checks.
4. Runs the mutation gate: on a pull request, only for rule-covered methods the pull request changes. Its report goes in the run summary and the run's artifacts.
5. Writes the evidence for auditors into the run summary and the run's artifacts, signed if the repository has a `RULEKEEPER_SIGNING_KEY` secret (see below).

To use it in another Java project, copy the workflow and point `--src`, `--rules` and `--out` at that project's folders (a packaged GitHub Action is planned).

## Can the checks fail? (mutation gate)

A check that cannot fail proves nothing. The mutation gate uses PIT, a mutation testing tool, to make small deliberate changes to rule-covered money methods (`<` to `<=`, a scale of 2 to 3, `add` to `subtract`) and runs only the generated checks against each one:

```bash
./scripts/check-mutation-gate.sh        # every rule-covered money method in the demo bank
./scripts/check-mutation-gate.sh main   # only rule-covered methods changed since the git ref main
```

- **The gate fails (exit 4)** if a touched rule-covered method has checks that notice none of the changes.
- **Warnings** name each single check (for example a property) that never noticed a change. The rule is still protected by its other checks.
- **Changes no check noticed** are listed for a person to judge. Some give the same result as the original, such as `<` to `<=` where both branches return $5.00 at exactly $5.00. Others are gaps that need another recorded example.
- A change that only makes a method return null is not counted: any check notices it.
- Private helper methods count as covered when the checks of a public method reach them.

On the demo bank: the checks noticed 42 of 47 changes. Of the 5 they missed, 4 give the same result as the original code, and the fifth (a 10-place to 11-place step inside daily interest) very likely does too. Five property checks never failed; the recorded examples did the catching. PIT is configured only in the demo's `mutation` Maven profile, not in `rulekeeper-core`.

## Evidence for auditors (signed)

An auditor needs to know which rules the code must follow, who decided each one, and whether the checks ran and could fail, and to trust that nobody edited the record afterwards.

```bash
# once: make a key pair (Ed25519, the JDK's own implementation; no outside service)
java -jar rulekeeper-core/target/rulekeeper-core-0.2.0-SNAPSHOT.jar keygen --out ~/rulekeeper-keys

# after the build: write evidence.json, evidence.md and the signature evidence.json.sig
java -jar rulekeeper-core/target/rulekeeper-core-0.2.0-SNAPSHOT.jar evidence \
  --src minibank-demo/src/main/java --rules minibank-demo/rules --checks minibank-demo/src/test/java \
  --test-reports minibank-demo/target/surefire-reports --pit-report minibank-demo/target/pit-reports/mutations.xml \
  --commit "$(git rev-parse HEAD)" --private-key ~/rulekeeper-keys/private-key.pem --out target/evidence

# the auditor: is it signed by the expected key, and do today's files still match it?
java -jar rulekeeper-core/target/rulekeeper-core-0.2.0-SNAPSHOT.jar verify-evidence \
  --evidence target/evidence/evidence.json --public-key public-key.pem \
  --rules minibank-demo/rules --src minibank-demo/src/main/java --checks minibank-demo/src/test/java
```

- **For each rule**, the evidence records: its state (approved, unknown, bug claimed, bug confirmed, draft); who decided it, when and why, and, for a bug, the second person who confirmed it and when; whether AI proposed it; SHA-256 fingerprints of the rule file, the source file and the generated check; whether the check is up to date; its test results; and, if given, how many of the mutation gate's changes its checks noticed.
- **Every money method without a check** is listed with the reason (not run because of side effects or the clock, no rule, rule still a draft).
- **The tool's limits** are written into the evidence itself, so the record never claims more than it proves.
- **The same inputs give byte-identical evidence and signature**, so anyone can rebuild it from the commit and compare.
- **Verifying** checks the signature and re-fingerprints the files. It exits 5 if the signature does not match, the key is a different one, or a file changed. The signature is a standard Ed25519 signature over the exact bytes of `evidence.json`, so it can be checked without RuleKeeper: `openssl pkeyutl -verify -pubin -inkey public-key.pem -rawin -in evidence.json -sigfile sig.bin` (with the base64 `signature:` line decoded into `sig.bin`).
- **Keys stay with you.** The private key file is written readable only by you; in GitHub Actions store its contents as the repository secret `RULEKEEPER_SIGNING_KEY` (`gh secret set RULEKEEPER_SIGNING_KEY < private-key.pem`). Give auditors `public-key.pem`. Without a key the evidence is written unsigned and says so.
- **This repository's key:** CI signs with the key in [`rulekeeper-public-key.pem`](rulekeeper-public-key.pem), fingerprint `dc5cab1030e44a5377340240fcb151d61b1d6685130d2abd6225871d22cbc6ce`. To check a run's evidence, download its `rulekeeper-reports` artifact, check out the commit named in `evidence.json`, and run `verify-evidence` with `--public-key rulekeeper-public-key.pem`. On a pull request that commit is GitHub's temporary merge commit; use the pull request's branch instead.

## Commands

```
rulekeeper scan   --src <dir> [--out <dir>]
rulekeeper sample --src <dir> --classes <dir> --out <dir> [--max-cases 60] [--types <file>] [--follow-src <dirs>]
rulekeeper diff   --baseline <examples dir> --current <examples dir> [--out <file.md>]
rulekeeper rules  --src <dir> --classes <dir> --rules <dir> [--max-cases 60] [--types <file>] [--follow-src <dirs>]
rulekeeper checks --src <dir> --rules <dir> --out <test source dir> [--types <file>]
rulekeeper propose --src <dir> --rules <dir> --proposer <name> [--max-examples 40] [--mode batch|sync] [--model id] [--effort high] [--pause-seconds 5]
rulekeeper review --src <dir> --rules <dir> --reviewer <your name> [--port 8765] [--types <file>]
rulekeeper mutation-targets --src <dir> --rules <dir> [--diff <unified diff>]
rulekeeper keygen --out <folder>
rulekeeper evidence --src <dir> --rules <dir> --checks <test source dir> --out <folder> [--test-reports <dir>] [--pit-report <mutations.xml>] [--commit <id>] [--date yyyy-mm-dd] [--private-key <file> | --private-key-env <VARIABLE>] [--types <file>]
rulekeeper verify-evidence --evidence <evidence.json> --public-key <file> [--signature <file>] [--rules <dir> --src <dir> --checks <dir>] [--types <file>]
rulekeeper mutation --src <dir> --rules <dir> --pit-report <mutations.xml> [--diff <unified diff>] [--out <file.md>]
```

Exit codes: 0 success, 1 recorded behavior changed (`diff`), 2 usage or input error, 3 invalid rules (`checks`), 4 a touched rule-covered method has checks that notice no change (`mutation`), 5 evidence not verified (`verify-evidence`).

## Project layout

```
rulekeeper-core/     scanner, input generator, value types, sampler, diff, rules, check generator, reports, command line
rulekeeper-ai-claude/ optional AI rule proposer for Claude (third-party dependencies stay in the ai modules)
rulekeeper-ai-gemini/ optional AI rule proposer for Gemini
minibank-demo/       demo bank with money rules, typical tests, planted-bugs/, rules/ and generated *_RuleCheckTest checks
scripts/             check-planted-bugs.sh (diff, M1), check-generated-checks.sh (generated checks, M2), check-mutation-gate.sh (can checks fail, M2)
docs/                sample outputs
rulekeeper-public-key.pem  public key that checks this repository's CI evidence (the private key is a repository secret)
.github/workflows/   rulekeeper.yml: build, rule checks current, planted-bug checks, mutation gate and evidence on every change
```

## Known limits

- Only methods whose parameters are BigDecimal, int, long, double, boolean, LocalDate, enums or a type declared in your types file are sampled. Others are listed as "not run" with the reason.
- Instance methods are sampled only when the class has a no-argument constructor or is declared in your types file.
- Before a method is run, its calls are followed through every class whose source is given, and it is refused if in doubt. This has limits: a person can wrongly vouch for library code that has side effects, and calls into the JDK are judged from a fixed list.
- **Generated checks do not repeat that check.** They are ordinary JUnit tests, so they run the method as it is that day. If a method later gains a side effect, its check runs it. Run `rules` again to see which rules belong to methods that are no longer run.
- **Version 0.1.0 looks for side effects only in the method's own class.** A method that reaches shared state through another class can be run: in Apache Fineract this happened for 17 of 89 methods. Fixed after 0.1.0.
- A money method is found by BigDecimal, rounding and money names in that method. One that only passes `Money` objects around is not found, and so not listed.
- The generated amounts have at most three decimals, so a mistake that only shows on finer amounts (such as rounding twice) is missed unless you list such values.
- Rules that span several methods or need a database are out of scope until recorded scenarios arrive in a later version.
- Example tables are drafts. Nothing is approved until a person decides it in the review screen or in the rule file.
- Reviewer names are self-declared in the review screen; the commit and pull request review identify people. The evidence signature proves the record was not changed after signing and which key signed it, not who typed each name.
- The evidence trusts the test and mutation reports it is given; rebuild it from the commit to confirm them.
- Generated checks cannot call private methods; those rules are listed as skipped. Decide the rules of the public methods that use them.
- A stated rounding mode is checked against the method's own source only, so a method that hands rounding to a helper cannot state it.
- The mutation gate judges only the kinds of change PIT makes. Passing it shows that the checks notice those changes, not every possible one. Customers' builds need PIT added the way the demo's `mutation` profile does.

## Roadmap

| Milestone | Scope | Status |
| --- | --- | --- |
| M0 | Validate the problem | Done through desk research; user interviews come with M5 pilots |
| M1 | Demo app, scanner, behavior sampler, before/after diff | **Done** |
| M2 | YAML rule format, JUnit check generator, AI rule proposer, PIT mutation gate | **Done** |
| M3 | Review screen (keep / bug / don't know), maker-checker approvals, GitHub Actions step | **Done** |
| M4 | Signed evidence report, open-source release, benchmark, public write-up | **Done**: signed evidence, Apache 2.0 license, [benchmark on real code](docs/benchmark/README.md), [write-up](docs/write-up.md) |
| M5 | Pilots with 2 to 3 teams | Planned: [get in touch](https://github.com/thincoder1/rulekeeper-oss/discussions) if your team wants to try it |

## License

Apache License 2.0: see [LICENSE](LICENSE). It covers everything in this repository: the core, the optional AI adapters, the demo bank and the scripts.

The optional AI adapters download third-party SDKs (Anthropic, Google) under those projects' own licenses; `rulekeeper-core` has no third-party runtime dependencies.
