# RuleKeeper: project context for Claude Code

RuleKeeper finds the money rules hidden in Java code (rounding, interest, fees, limits), records how they behave on boundary inputs, has people approve them, and turns approved rules into checks that run on every change, producing signed evidence for auditors.

Built for regulated Java teams (insurers, credit unions, banks, fintechs) whose code is increasingly written by AI and who must prove to auditors that changes still follow the business rules.

The public write-up (`docs/write-up.md`) explains the problem, the approach and the results.

## Non-negotiable design principles

1. **AI never decides a verdict.** AI may only *propose* rules (M2). Examples come from running the code; checks are plain JUnit; comparisons are computed. Anyone must be able to re-run the proof.
2. **Never run code that isn't pure.** Only methods classified `PURE_CALCULATION` are executed, and only if `CallTracer` finds nothing unsafe in any project class they reach. Side effects (repositories, clients, I/O, field writes) and nondeterminism (clock, randomness) are reported, never run.
3. **Honest coverage.** Every method not sampled is listed with a reason. Never claim full verification.
4. **No third-party runtime dependencies in `rulekeeper-core`.** The scanner uses the JDK's own parser (`jdk.compiler`, `com.sun.source.*`). Test dependencies (JUnit) are fine. This matters for bank security reviews.
5. **Self-hosted only.** No code leaves the customer's network except to the AI endpoint the customer chooses (their own key or on-premises model).
6. A person approves rules with only three answers: keep / bug / don't know. "Don't know" still locks current behavior. "Bug" needs a second, different approver (maker-checker); until then the claim keeps behavior locked, so one person alone can never unlock it.

## Status

| Milestone | Status |
| --- | --- |
| M0 Validate | Done via desk research |
| M1 Demo app, scanner, sampler, before/after diff | Done (15 Dec 2026). `mvn verify` passes on Maven 3.9.11 / JDK 21.0.9 (macOS); planted-bug check: 5 of 5 caught |
| M2 Rules and checks | Done (19 Dec 2026): rule format, `rules`, `checks`, `propose` and `mutation` commands; generated checks catch 5 of 5; mutation gate passes on the demo. Claude adapter not yet run against the live API; Gemini adapter run live 19 Dec 2026 (see below) |
| M3 Review screen, maker-checker, GitHub Actions step | Done (19 Dec 2026): `review` command, bug claims stay locked until a second person confirms, `.github/workflows/rulekeeper.yml`. First CI runs passed on GitHub (1m19s; main: 1m29s, full mutation gate 42 of 47) |
| M4 Signed evidence, open-source release, benchmark, write-up | Done: `keygen`, `evidence`, `verify-evidence` (Ed25519, JDK only), evidence step in CI, signed with the maintainer's key (secret `RULEKEEPER_SIGNING_KEY`, public key `rulekeeper-public-key.pem`, fingerprint dc5cab10...c6ce); CI evidence verified 20 Dec 2026. Explainer video in `docs/video`. License: Apache 2.0 (21 Dec 2026). Benchmark done 21 Dec 2026 (`docs/benchmark`, see below). Write-up drafted (`docs/write-up.md`, 21 Dec 2026). Public release: this repository (21 Dec 2026) |
| M5 Pilots with 2 to 3 teams | Planned |

M1 results: scanner found 11 money methods in the demo bank and ran the 7 pure ones (334 examples). Against 5 planted bugs, the demo's existing tests caught 0 and the before/after diff caught 5.

M2 results so far (15 Dec 2026): 6 demo rules (marked `unknown` by demo setup, not a person's approval) generate 288 JUnit checks; they catch 5 of 5 planted bugs (`scripts/check-generated-checks.sh`). The rounding-source check also rejects the rule for bug 02 on its own. 40 core tests + 294 demo tests pass.

Mutation gate (19 Dec 2026, PIT 1.31.0 with STRONGER + EXPERIMENTAL_BIG_DECIMAL + INLINE_CONSTS + REMOVE_CONDITIONALS, ~8 s): checks noticed 42 of 47 real changes. Missed: 3 boundary changes that give the same result, and 2 intermediate-precision constants (10 to 11, 12 to 13), very likely the same result too. 5 property checks never failed (overdraftFee minimum / neverNegative / scale, both neverDecreases); the examples catch everything. Scratch trials: a harmless edit judged only the touched method; an edit with its check deleted failed the gate (exit 4).

Gemini trial (19 Dec 2026, free tier, `gemini-3.8-flash`, demo code only): proposed all 7 drafts; every cited line verified, no property rejected. Checks generated from the proposals (marked `unknown` in a scratch copy, not committed) pass on today's code and catch 5 of 5 planted bugs, almost all through the recorded examples; only the proposed wire-fee `maximum` caught a bug (03) on its own. First-run weak spot (sentences narrating code, "delegates to payment") fixed the same day: the instructions now ask for business language, and the proposer also sees same-class helper methods a method calls. Second run: 7 of 7 sentences in business terms, all citations verified, nothing rejected.

Benchmark (21 Dec 2026, `docs/benchmark/README.md`, Apache Fineract + Joda-Money): scanner finds 2,200 money methods
in Fineract with 16 warnings (9 of 13 methods worth review); flags 3 of 6 real past Fineract money bugs from source
(1 of 6 before the in-body `double` rule added during the benchmark). Running code: Joda-Money 0 of 79, Fineract loan
modules 61 of 574 ran but only ~7 meaningful; 0 of 6 real bugs catchable by running, because real money logic sits in
objects (`Money`, entities, Spring services) and reads tenant rounding settings. Next product needs, in order: input
generators for the customer's value types, a declared context (e.g. rounding mode), domain object builders.
The benchmark also fixed 5 RuleKeeper problems, including one breach of "only run pure code" (a method changing state
through a Lombok setter was run); see the write-up. Clones live outside the repo in `~/rulekeeper-bench`.

Declared value types (23 Dec 2026, PR #3): `--types rulekeeper-types.yaml` says how a project's `Money` is
built; `CallTracer` follows every method to be run through all project classes (EFFECT: never run; UNSEEN / START_UP: a
named person may vouch). Joda-Money 0 -> 72 of 79 (66 types, 6 from no longer reading `BigDecimal.add` as a collection
change); planted bugs in Joda-Money: 4 of 6 on the first run, 5 of 6 after one generator change. Fineract's `Money` is
refused (tenant rounding through a ThreadLocal), so real bugs by running stay 0 of 6: the declared context is next.
Found in v0.1.0: 7 Fineract tables recorded memory addresses, and 17 of 89 methods run reached shared state through
another class.

Every method followed (23 Dec 2026, branch `trace-every-method`): the `CallTracer` check now runs with or without
`--types`; enum constants are read only after the enum's own code is judged; `--follow-src` works on its own and the
report asks for it when source is missing. Without a types file Fineract core runs 30 methods, loan 41 (9 without
`--follow-src`), progressive-loan 0. Generated checks do not repeat the check. Version is now 0.2.0-SNAPSHOT, and
evidence takes the version from the jar.

## Layout

```
pom.xml                         parent (Java 21, JUnit 5.11.4 BOM)
rulekeeper-core/                scan/ sample/ report/ cli/
  scan/MoneyScanner             JDK-parser-based detection + classification
  scan/MethodFinding            one finding (category, signals, reasons, warnings, decimal literals)
  scan/CallTracer               follows a method through all project classes with the JDK type checker; reports side
                                effects, code it cannot see and start-up code. Refuses when in doubt
  types/TypesFile               rulekeeper-types.yaml: how value types are built, shown and vouched for (strict reader)
  types/YamlValues              the small YAML subset shared by rule files and the types file
  sample/ValueTypes             declared types found in the compiled classes and judged with CallTracer; builds them
  sample/ObjectState            did a call change its inputs; would a result print as a memory address
  sample/InputGenerator         deterministic boundary inputs (one-factor-at-a-time + spread, capped)
  sample/BehaviorSampler        runs pure methods via reflection, records example tables
  sample/BehaviorDiff           compares two recorded runs (TSV)
  report/ReportWriter           report.md, findings.json, examples/*.yaml (people) + *.tsv (machines)
  rules/Rule, RuleFile          rule model + strict reader/writer for the fixed YAML subset (no YAML library)
  rules/RuleValidator           decisions complete, maker-checker, properties hold on recorded examples, rounding in source
  rules/RuleDrafter             draft rule files from example tables; never touches decided rules
  rules/CheckGenerator          decided rule -> plain JUnit 5 *_RuleCheckTest (no RuleKeeper dependency)
  propose/RuleProposer          adapter interface (+ Factory found via ServiceLoader); core never links an AI SDK
  propose/ProposalSpec          shared instructions, JSON answer schema and answer reading for every adapter
  propose/ProposalRunner        drafts without a proposal -> proposer -> cited lines checked, properties validated
                                one by one, written to rule.proposal; never changes status; resumable
  scan/MethodSource             method lines + class field declarations (numbered): all a proposer ever sees
  mutation/MutationReport       reads PIT mutations.xml (fullMutationMatrix): per touched rule-covered method, changes
                                noticed / not noticed; per check, whether it ever failed. Null-return mutants not counted
  mutation/ChangedLines         touched lines from `git diff -U0`
  review/Review                 keep / don't know / bug / confirm bug / not a bug: who may answer what (maker-checker)
  review/ReviewServer           local review page: JDK HttpServer on 127.0.0.1 only, per-start form token, Host check,
                                stale-page check, HTML escaping; answers written to the rule files
  evidence/Evidence             evidence.json: per rule decision, SHA-256 of rule/code/check, test + mutation results;
                                every uncovered money method with a reason; limits. Byte-identical for same inputs
  evidence/Signing              Ed25519 keygen/sign/verify with the JDK only; PEM keys; signature file names key fingerprint
  evidence/EvidenceVerifier     signature + re-fingerprints files (refuses paths leaving their folder)
  evidence/Json                 deterministic writer + strict parser (no library)
  cli/Main                      scan | sample | diff | rules | checks | propose | review | mutation-targets | mutation |
                                keygen | evidence | verify-evidence ;
                                exit 1 diff changed, 3 invalid rules, 4 mutation gate failed, 5 evidence not verified
rulekeeper-ai-claude/           OPTIONAL adapter: anthropic-java SDK; batch (default, resumable via
                                rules/.rulekeeper-propose/claude-batch.tsv) or sync (server-side fallbacks on)
rulekeeper-ai-gemini/           OPTIONAL adapter: google-genai SDK, GOOGLE_API_KEY, one request per method
                                (default gemini-3.8-flash); free tier may use what is sent, demo code only
minibank-demo/                  demo bank + deliberately weak "typical" tests
  planted-bugs/*.patch          5 bugs modeled on real incidents (see its README)
  rules/*.yaml                  demo rule files; src/test/java/**/*_RuleCheckTest.java are generated from them
scripts/check-planted-bugs.sh   applies each bug, samples, diffs; expects "Caught 5 of 5"
scripts/check-generated-checks.sh  M2 gate: applies each bug, runs demo tests with Maven; generated checks must fail
.github/workflows/rulekeeper.yml  on PR and push to main: mvn verify, rules valid + generated checks current,
                                both planted-bug scripts, mutation gate (PR: only methods changed vs base)
scripts/check-mutation-gate.sh  [git ref]: PIT (demo `mutation` profile, only *_RuleCheckTest) on rule-covered
                                methods touched since the ref (all if none); exit 4 if their checks notice no change
scripts/benchmark/fineract-real-bugs-static.sh  <fineract clone>: scans before/after six real fixes; expects 3 of 6
scripts/benchmark/joda-money-planted-bugs.sh  <joda-money clone>: plants six bugs in copies; expects 5 of 6 (diff and checks)
docs/                           sample outputs; docs/benchmark (real-code benchmark, types files), docs/video (explainer)
```

## Commands

```bash
mvn verify
java -jar rulekeeper-core/target/rulekeeper-core-0.2.0-SNAPSHOT.jar sample \
  --src minibank-demo/src/main/java --classes minibank-demo/target/classes --out target/rulekeeper-out
./scripts/check-planted-bugs.sh
./scripts/check-generated-checks.sh
./scripts/check-mutation-gate.sh   # optional git ref: only methods changed since it
# after changing rules: regenerate checks
java -jar rulekeeper-core/target/rulekeeper-core-0.2.0-SNAPSHOT.jar checks \
  --src minibank-demo/src/main/java --rules minibank-demo/rules --out minibank-demo/src/test/java
```

## M2 plan (rules and checks)

- **Rule format (YAML, small and fixed):** id, source location, status (draft | approved | bug | unknown), approver + timestamp + reason, example table, and a few fixed properties only: rounding mode, scale, minimum, maximum, never negative, never decreases. Not a general rule language. Rules live in the customer's repo under `/rules`.
- **AI rule proposer:** behind an adapter interface; the customer supplies the model/key (default: Claude API, Batch for cost). Input = only the methods the scanner found (never the whole codebase). Output = a plain-English rule sentence + suggested properties, labelled as a guess with sources. Must be resumable (save progress per method) and must never mark anything approved.
- **Validation of AI output:** a proposed rule must compile into a check that passes on today's code, else it is rejected automatically. `RuleValidator.propertyProblems` already rejects properties the recorded examples contradict.
- **Check generator:** approved rules become JUnit 5 parameterized tests (no AI inside). Keep jqwik optional (it is in maintenance mode).
- **Mutation gate:** run PIT only on rule-covered methods touched by a change; a check that cannot fail is flagged.
- **M2 gate:** generated checks (not just the diff) catch all 5 planted bugs in the demo app.

## Conventions

- Java 21, records where natural, no Lombok, no frameworks in core.
- Deterministic output: same inputs give byte-identical reports.
- Tests for every new behavior; keep the planted-bug check green.
- Plain, specific wording in reports: they are read by analysts and auditors, not only developers.
