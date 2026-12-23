#!/usr/bin/env bash
# M2 mutation gate: can the generated checks fail?
#
#   ./scripts/check-mutation-gate.sh            judge every rule-covered money method in the demo bank
#   ./scripts/check-mutation-gate.sh main       judge only rule-covered methods changed since the git ref "main"
#
# PIT (a mutation testing tool) makes small deliberate changes to the money code and runs only the checks
# RuleKeeper generated. RuleKeeper then reads PIT's report. The gate fails (exit 4) if a touched
# rule-covered method has checks that notice none of the changes. Checks that never fail and changes no
# check noticed are listed in the report for a person to judge. The generated checks must pass first.
# Needs a JDK, Maven and git; the first run downloads PIT.
set -euo pipefail

ROOT="$(cd "$(dirname "$0")/.." && pwd)"
SRC="$ROOT/minibank-demo/src/main/java"
RULES="$ROOT/minibank-demo/rules"
OUT="$ROOT/target/mutation-gate"
RK=(java -jar "$ROOT/rulekeeper-core/target/rulekeeper-core-0.2.0-SNAPSHOT.jar")
mkdir -p "$OUT"

diff_args=()
targets=""
if [ $# -ge 1 ]; then
    git -C "$ROOT" diff -U0 "$1" -- minibank-demo/src/main/java > "$OUT/change.diff"
    diff_args=(--diff "$OUT/change.diff")
    targets="$("${RK[@]}" mutation-targets --src "$SRC" --rules "$RULES" "${diff_args[@]}")"
    if [ -z "$targets" ]; then
        echo "No rule-covered money method changed since $1; nothing to mutate."
        exit 0
    fi
    echo "Mutating classes with rule-covered methods changed since $1: $targets"
fi

pit=(mvn -B -q -f "$ROOT/minibank-demo/pom.xml" -Pmutation test-compile org.pitest:pitest-maven:mutationCoverage)
if [ -n "$targets" ]; then
    pit+=("-Drulekeeper.mutate=$targets")
fi
if ! "${pit[@]}" > "$OUT/pit.log" 2>&1; then
    echo "PIT did not finish (do the generated checks pass?). See $OUT/pit.log" >&2
    exit 2
fi

"${RK[@]}" mutation --src "$SRC" --rules "$RULES" \
    --pit-report "$ROOT/minibank-demo/target/pit-reports/mutations.xml" ${diff_args[@]+"${diff_args[@]}"} --out "$OUT/report.md"
