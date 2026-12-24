# RuleKeeper 0.2.0

RuleKeeper can now run methods built around a project's own value types, such as `Money`, and it checks much more
before it runs anything.

**If you use 0.1.0, please upgrade.** Version 0.1.0 looked for side effects only in the method's own class. In Apache
Fineract that let it run 17 of 89 methods that reach shared state, or change another object, through a different
class. Version 0.2.0 refuses all of them.

## Try it

Needs only Java 21 or newer. Download `rulekeeper-core-0.2.0.jar` below and run:

```bash
java -jar rulekeeper-core-0.2.0.jar scan --src path/to/your/src/main/java --out rulekeeper-out
```

Then open `rulekeeper-out/report.md`. `java -jar rulekeeper-core-0.2.0.jar --help` lists every command.

The jar contains only RuleKeeper's own classes: no third-party code. The optional AI rule proposers (Claude,
Gemini) are separate modules; build them from source if you want them.

**Check the download:**

```bash
shasum -a 256 rulekeeper-core-0.2.0.jar
# 108e9b6ae1079b597569abeaf79bfabf90999c07b8df687ab948b9173afe83e8
```

The build is reproducible: rebuilding the `v0.2.0` tag (`mvn -pl rulekeeper-core package -DskipTests`) with JDK
21.0.9 gives a file with the same fingerprint. Other JDK 21 builds may differ slightly in compiled bytes.

## What is new

- **Your own value types.** A small file (`--types`) says how a type such as `Money` is built and which method gives its
  amount. Rules, generated checks, the review page and evidence understand its parts. On Joda-Money, 72 of 79 money
  methods now run; with 0.1.0 it was 0. See
  [the README](https://github.com/thincoder1/rulekeeper-oss/blob/main/README.md#your-own-value-types-money-and-similar).
- **Every method is checked across classes before it runs.** RuleKeeper follows its calls through all project classes.
  A side effect anywhere means it is not run, and nobody can override that. Code that cannot be followed, such as a
  library, needs a named person to vouch for it, and reports and evidence show who did.
- **Every example is run twice, with new objects each time.** If an input changed, the results differ, or the result
  prints as a memory address, the method is listed as "run, but not recorded". Version 0.1.0 recorded memory
  addresses for 7 Fineract methods.
- **Scanner:** `amount.add(...)` on a `BigDecimal` field is no longer mistaken for a change to a collection.
- **Evidence** names the RuleKeeper version that made it, read from the jar.

## Upgrading from 0.1.0

- **Some methods may no longer run.** The report gives the reason for each, and `rules` lists existing rules whose
  method is no longer run, so a person can review them.
- **Is your code split into modules?** Add the other modules' source folders with `--follow-src` on `sample` and
  `rules`. Without it, methods that call into them are not run. The report and console say so.
- **Record a new baseline** before using `diff`. A method that 0.1.0 ran and 0.2.0 refuses counts as missing, and
  `diff` then exits 1.
- **Runs take longer:** 17 to 41 seconds per Fineract module, against 5 to 12 seconds with 0.1.0, on a busy laptop.
- Rule files and signed evidence from 0.1.0 still work. On the demo bank, the generated checks are identical.

## Known limits

- **Running real code is still limited.** Methods run only if their inputs are `BigDecimal`, `int`, `long`, `double`,
  `boolean`, `LocalDate`, enums or types you declare. Entities and Spring services are found and reported, but not
  run. In Fineract's two loan modules, with its core module's source given, 41 of 574 methods ran and 4 gave more than
  one result. Fineract's own `Money` is refused, because building one reads a server setting.
- **Of 6 real past Fineract bugs, running the code catches 0;** the scanner flags 3 from source. In copies of Joda-Money,
  5 of 6 planted bugs were caught. The first run caught 4, and one input rule was changed after seeing that. See
  [the benchmark](https://github.com/thincoder1/rulekeeper-oss/blob/main/docs/benchmark/README.md).
- Generated checks are ordinary JUnit tests and do not repeat the side-effect check. If a method later gains a side
  effect, its check runs it.
- A person can wrongly vouch for library code that has side effects.
- A method that only passes `Money` objects around is not found, so it is not listed as uncovered either.
- Java source only. Kotlin and Scala are not supported.
- Generated checks skip private methods.
- Reviewer names in the review page are self-declared; the commit and pull request record who decided.
- Not yet on Maven Central.

## Next

Declared settings, such as the rounding mode a server would supply, and then builders for domain objects. Teams in
banking, lending, payments or insurance who want to try RuleKeeper on their own code: please say hello in
[Discussions](https://github.com/thincoder1/rulekeeper-oss/discussions).
