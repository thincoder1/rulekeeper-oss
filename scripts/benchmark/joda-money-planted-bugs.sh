#!/usr/bin/env bash
# Benchmark: do recorded examples catch changed money rules in Joda-Money, a library of money types?
#
# Plants each bug from joda-money-bugs/ in its own copy of Joda-Money, builds it, and looks for it two ways:
#   diff    the examples recorded before and after differ
#   checks  a JUnit check generated from the unchanged code's examples fails
# The rules are marked "unknown" by this script. That locks today's behavior; it is not a person's approval.
# The clone itself is only read.
#
# Usage: scripts/benchmark/joda-money-planted-bugs.sh <path to a clone of JodaOrg/joda-money> [work dir]
# Needs `patch`, Perl, a JDK and Maven, with JUnit 5.11.4 and joda-convert 3.0.1 already in the local Maven repository
# (run `mvn verify` here and `mvn compile` in the clone once).
set -euo pipefail

JODA=${1:?usage: $0 <joda-money clone> [work dir]}
ROOT=$(cd "$(dirname "$0")/../.." && pwd)
WORK=${2:-$ROOT/target/benchmark/joda-money-bugs}
RK="$ROOT/rulekeeper-core/target/rulekeeper-core-0.2.0-SNAPSHOT.jar"
TYPES="$ROOT/docs/benchmark/types/joda-money-types.yaml"
[ -f "$RK" ] || { echo "Build RuleKeeper first: mvn -q package -pl rulekeeper-core"; exit 2; }
rm -rf "$WORK" && mkdir -p "$WORK"
WORK=$(cd "$WORK" && pwd)

copy() {  # $1 = destination
    mkdir -p "$1/project/src/main" "$1/project/src/test/java"
    cp "$ROOT/pom.xml" "$1/pom.xml"
    cp -r "$JODA/src/main/java" "$JODA/src/main/resources" "$1/project/src/main/"
    rm -f "$1/project/src/main/java/module-info.java"
    find "$1/project/src/main/java" -name '*.java' -exec perl -pi -e 's/\r//g' {} +   # so patches apply everywhere
    cat > "$1/project/pom.xml" <<'POM'
<project xmlns="http://maven.apache.org/POM/4.0.0">
    <modelVersion>4.0.0</modelVersion>
    <parent><groupId>rulekeeper</groupId><artifactId>rulekeeper-parent</artifactId><version>0.2.0-SNAPSHOT</version></parent>
    <artifactId>joda-money-benchmark</artifactId>
    <dependencies>
        <dependency><groupId>org.joda</groupId><artifactId>joda-convert</artifactId><version>3.0.1</version></dependency>
        <dependency><groupId>org.junit.jupiter</groupId><artifactId>junit-jupiter</artifactId><scope>test</scope></dependency>
    </dependencies>
</project>
POM
}

sample() {  # $1 = copy
    java -jar "$RK" sample --src "$1/project/src/main/java" --classes "$1/project/target/classes" \
        --types "$TYPES" --out "$1/out" > "$1/sample.log"
}

BASE="$WORK/baseline"
copy "$BASE"
mvn -B -q -o -f "$BASE/project/pom.xml" compile > "$BASE/mvn.log" 2>&1
sample "$BASE"
sed -n 1p "$BASE/sample.log"
java -jar "$RK" rules --src "$BASE/project/src/main/java" --classes "$BASE/project/target/classes" \
    --types "$TYPES" --rules "$WORK/rules" > "$WORK/rules.log"
for rule in "$WORK"/rules/*.yaml; do
    sed -e 's/^status: draft/status: unknown/' \
        -e "s/^  by: \"\"/  by: \"benchmark setup, not a person's approval\"/" \
        -e 's/^  at: ""/  at: "2026-12-23"/' \
        -e 's/^  reason: ""/  reason: "Benchmark: locks what the code does today."/' "$rule" > "$rule.tmp"
    mv "$rule.tmp" "$rule"
done
java -jar "$RK" checks --src "$BASE/project/src/main/java" --rules "$WORK/rules" --types "$TYPES" \
    --out "$BASE/project/src/test/java" | tee "$WORK/checks.log"
echo "Running the generated checks on the unchanged code..."
if ! mvn -B -q -o -f "$BASE/project/pom.xml" test >> "$BASE/mvn.log" 2>&1; then
    echo "Generated checks fail on unchanged code; see $BASE/mvn.log" >&2
    exit 1
fi

printf '\n| Planted bug | Diff: methods whose examples changed | Generated checks that failed |\n| --- | ---: | ---: |\n' | tee "$WORK/results.md"
total=0; by_diff=0; by_checks=0
for patch in "$ROOT"/scripts/benchmark/joda-money-bugs/*.patch; do
    name=$(basename "$patch" .patch)
    dir="$WORK/$name"
    copy "$dir"
    (cd "$dir/project/src/main/java" && patch -s -p1 < "$patch")
    cp -r "$BASE/project/src/test/java" "$dir/project/src/test/"
    mvn -B -q -o -f "$dir/project/pom.xml" test > "$dir/mvn.log" 2>&1 || true
    [ -d "$dir/project/target/surefire-reports" ] || { echo "$name did not build; see $dir/mvn.log" >&2; exit 1; }
    sample "$dir"
    changed=0
    for f in "$BASE"/out/examples/*.tsv; do
        cmp -s "$f" "$dir/out/examples/$(basename "$f")" || changed=$((changed + 1))
    done
    failed=$(grep -lE '<(failure|error)[ >]' "$dir"/project/target/surefire-reports/TEST-*_RuleCheckTest.xml 2>/dev/null | wc -l | tr -d ' ' || true)
    total=$((total + 1))
    [ "$changed" -gt 0 ] && by_diff=$((by_diff + 1))
    [ "$failed" -gt 0 ] && by_checks=$((by_checks + 1))
    printf '| %s | %s | %s |\n' "$name" "$changed" "$failed" | tee -a "$WORK/results.md"
done
printf '\nOf %s planted bugs, the before/after diff caught %s and the generated checks caught %s.\n' "$total" "$by_diff" "$by_checks" | tee -a "$WORK/results.md"
