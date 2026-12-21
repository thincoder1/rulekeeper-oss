# RuleKeeper 0.1.0

The first public release. RuleKeeper finds the money rules hidden in Java code (rounding, interest, fees, limits),
records how they behave on boundary inputs, has people approve them, and turns approved rules into plain JUnit
checks, with signed evidence for auditors. AI may propose a rule; it never decides one.

Read [the write-up](https://github.com/thincoder1/rulekeeper-oss/blob/main/docs/write-up.md) for what it does and
how it did on real code.

## Try it

Needs only Java 21 or newer. Download `rulekeeper-core-0.1.0.jar` below and run:

```bash
java -jar rulekeeper-core-0.1.0.jar scan --src path/to/your/src/main/java --out rulekeeper-out
```

Then open `rulekeeper-out/report.md`. `java -jar rulekeeper-core-0.1.0.jar --help` lists every command.

The jar contains only RuleKeeper's own classes: no third-party code. The optional AI rule proposers (Claude,
Gemini) are separate modules; build them from source if you want them.

**Check the download:**

```bash
shasum -a 256 rulekeeper-core-0.1.0.jar
# 92af8e1092bcee48699954a829fd02053f50da7ff599ced46053565846b1adad
```

The build is reproducible: rebuilding the `v0.1.0` tag (`mvn -pl rulekeeper-core package -DskipTests`) with JDK
21.0.9 gives a file with the same fingerprint. Other JDK 21 builds may differ slightly in compiled bytes.

## What works in 0.1.0

| Command | What it does |
| --- | --- |
| `scan` | Finds money methods and classifies them: pure calculation, side effects, nondeterministic. Warns about money in `double` or `float` |
| `sample` | Runs the pure ones on boundary inputs (half-cent ties, sign changes, leap days, a cent either side of every constant) and records example tables |
| `diff` | Compares two recorded runs; exits 1 if any behavior changed |
| `rules`, `checks` | Draft one rule file per method; turn decided rules into plain JUnit 5 tests that need nothing from RuleKeeper |
| `propose` | Optional: an AI model you choose proposes a rule sentence and properties; every guess is checked against the code and the examples |
| `review` | A local page (127.0.0.1 only) to answer keep / bug / don't know; a bug claim needs a second, different person, and both dates are recorded |
| `mutation-targets`, `mutation` | Mutation gate with PIT: do the checks for changed methods notice changes? |
| `keygen`, `evidence`, `verify-evidence` | Ed25519-signed evidence for auditors, verifiable by anyone with the public key |

A GitHub Actions workflow (`.github/workflows/rulekeeper.yml`) runs all of this on every pull request.

## Known limits

- **Running real code is limited.** Only pure methods whose inputs are `BigDecimal`, `int`, `long`, `double`,
  `boolean`, `LocalDate` or enums can run, and instance methods only on classes that can be created without
  arguments. Code built around value types
  (`Money`), entities or Spring services is found and reported, but not run. On Apache Fineract, 61 of 574 loan
  methods ran, and about 7 gave meaningful results. See [the benchmark](https://github.com/thincoder1/rulekeeper-oss/blob/main/docs/benchmark/README.md).
- Java source only. Kotlin and Scala are not supported.
- Generated checks skip private methods.
- Reviewer names in the review page are self-declared; the commit and pull request record who decided.
- Not yet on Maven Central.

## Next

Input generators for a project's own value types (like `Money`), declared settings (like the rounding mode a
server would supply), and builders for domain objects. Teams in banking, lending, payments or insurance who want
to try RuleKeeper on their own code: please say hello in
[Discussions](https://github.com/thincoder1/rulekeeper-oss/discussions).
