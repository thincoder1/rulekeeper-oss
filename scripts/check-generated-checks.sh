#!/usr/bin/env bash
# M2 gate: applies each planted bug to a copy of the demo bank and runs the demo's tests, including the
# checks RuleKeeper generated from minibank-demo/rules. A bug counts as caught when at least one
# generated check fails. Needs a JDK, Maven and `patch`; run `mvn verify` once first so that Maven
# has everything it needs offline. On Windows, run it from Git Bash.
set -euo pipefail

ROOT="$(cd "$(dirname "$0")/.." && pwd)"
WORK="${WORK:-$ROOT/target/generated-check-gate}"
DEMO="$ROOT/minibank-demo"

rm -rf "$WORK"
mkdir -p "$WORK"

run_demo_tests() {  # $1 = folder holding pom.xml and minibank-demo/
    set +e
    mvn -B -q -o -f "$1/minibank-demo/pom.xml" test > "$1/mvn.log" 2>&1
    local status=$?
    set -e
    return $status
}

failing_checks() {  # $1 = folder; prints generated check classes with failures or errors
    grep -lE '<(failure|error)[ >]' "$1"/minibank-demo/target/surefire-reports/TEST-*_RuleCheckTest.xml 2>/dev/null \
        | sed -E 's/.*TEST-minibank\.money\.(.*)_RuleCheckTest\.xml/\1/' || true
}

copy_demo() {  # $1 = destination
    mkdir -p "$1"
    cp "$ROOT/pom.xml" "$1/pom.xml"
    mkdir -p "$1/minibank-demo"
    cp -r "$DEMO/pom.xml" "$DEMO/src" "$1/minibank-demo/"
}

echo "Checking that the generated checks pass on the unmodified demo bank..."
copy_demo "$WORK/baseline"
if ! run_demo_tests "$WORK/baseline"; then
    echo "Generated checks fail on unmodified code; see $WORK/baseline/mvn.log" >&2
    exit 1
fi

printf '\n%-32s %-18s %s\n' "Planted bug" "Existing tests" "Generated checks that failed"
printf '%-32s %-18s %s\n' "-----------" "--------------" "----------------------------"
caught=0
total=0
for patch in "$DEMO"/planted-bugs/*.patch; do
    name="$(basename "$patch" .patch)"
    copy="$WORK/$name"
    copy_demo "$copy"
    (cd "$copy/minibank-demo" && patch -s -p1 < "$patch")
    run_demo_tests "$copy" || true
    failed="$(failing_checks "$copy" | tr '\n' ' ')"
    existing="passed (missed)"
    if grep -lE '<(failure|error)[ >]' "$copy"/minibank-demo/target/surefire-reports/TEST-*.xml 2>/dev/null \
            | grep -qv '_RuleCheckTest.xml'; then
        existing="failed (caught)"
    fi
    total=$((total + 1))
    if [ -n "$failed" ]; then
        caught=$((caught + 1))
        printf '%-32s %-18s %s(caught)\n' "$name" "$existing" "$failed"
    else
        printf '%-32s %-18s none (MISSED)\n' "$name" "$existing"
    fi
done
echo
echo "Generated checks caught $caught of $total planted bugs. Details: $WORK/<bug>/minibank-demo/target/surefire-reports/"
[ "$caught" -eq "$total" ]
