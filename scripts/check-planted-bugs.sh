#!/usr/bin/env bash
# Applies each planted bug to a copy of the demo bank, records its behavior with RuleKeeper,
# and compares it with the unmodified version. Needs only a JDK (javac, java) and `patch`.
# On Windows, run it from Git Bash.
set -euo pipefail

ROOT="$(cd "$(dirname "$0")/.." && pwd)"
WORK="${WORK:-$ROOT/target/planted-bug-check}"
DEMO="$ROOT/minibank-demo"

rm -rf "$WORK"
mkdir -p "$WORK"

echo "Building RuleKeeper..."
javac -d "$WORK/rulekeeper" $(find "$ROOT/rulekeeper-core/src/main/java" -name '*.java')
RK=(java -cp "$WORK/rulekeeper" rulekeeper.cli.Main)

echo "Recording baseline behavior of the unmodified demo bank..."
javac -d "$WORK/baseline/classes" $(find "$DEMO/src/main/java" -name '*.java')
"${RK[@]}" sample --src "$DEMO/src/main/java" --classes "$WORK/baseline/classes" --out "$WORK/baseline/out" > /dev/null

printf '\n%-32s %s\n' "Planted bug" "Recorded examples that changed"
printf '%-32s %s\n' "-----------" "------------------------------"
caught=0
total=0
for patch in "$DEMO"/planted-bugs/*.patch; do
    name="$(basename "$patch" .patch)"
    copy="$WORK/$name"
    mkdir -p "$copy"
    cp -r "$DEMO/src" "$copy/src"
    (cd "$copy" && patch -s -p1 < "$patch")
    javac -d "$copy/classes" $(find "$copy/src/main/java" -name '*.java')
    "${RK[@]}" sample --src "$copy/src/main/java" --classes "$copy/classes" --out "$copy/out" > /dev/null
    set +e
    "${RK[@]}" diff --baseline "$WORK/baseline/out/examples" --current "$copy/out/examples" --out "$copy/behavior-diff.md" > /dev/null
    status=$?
    set -e
    changed=$(grep -c '^| `' "$copy/behavior-diff.md" || true)
    total=$((total + 1))
    if [ "$status" -eq 1 ]; then
        caught=$((caught + 1))
        printf '%-32s %s (caught)\n' "$name" "$changed"
    else
        printf '%-32s %s (MISSED)\n' "$name" "$changed"
    fi
done
echo
echo "Caught $caught of $total planted bugs. Details: $WORK/<bug>/behavior-diff.md"
[ "$caught" -eq "$total" ]
