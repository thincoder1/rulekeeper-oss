#!/usr/bin/env bash
# Benchmark: does RuleKeeper's scanner flag real, later-fixed money bugs in Apache Fineract?
#
# For each fix commit it scans the touched module twice, using only the source (nothing is built or run):
#   before = the parent of the fix (the buggy code), after = the fix itself.
# A bug counts as flagged when a warning names a method in a file the fix touched before the fix,
# and that warning is gone after it.
#
# Usage: scripts/benchmark/fineract-real-bugs-static.sh <path to a full clone of apache/fineract> [out dir]
set -euo pipefail

FINERACT=${1:?usage: $0 <fineract clone> [out dir]}
OUT=${2:-target/benchmark/fineract-real-bugs}
ROOT=$(cd "$(dirname "$0")/../.." && pwd)
RK="$ROOT/rulekeeper-core/target/rulekeeper-core-0.1.0-SNAPSHOT.jar"
[ -f "$RK" ] || { echo "Build RuleKeeper first: mvn -q package -pl rulekeeper-core"; exit 2; }

# fix commit | Jira issue | module | what was wrong
FIXES=(
  "cacfdcac6f|FINERACT-3328|fineract-loan|early-termination interest: daily rate rounded before multiplying"
  "ff9f04f8e8|FINERACT-3311|fineract-loan|foreclosure interest prorated in double"
  "3deaddd879|FINERACT-3352|fineract-loan|cumulative accrual interest prorated in double"
  "e02420f998|FINERACT-1981|fineract-progressive-loan|interest rounded per sub-period instead of once"
  "dd05ca2195|FINERACT-2955|fineract-provider|prorated charge tax not rounded to the currency scale"
  "96870c7c98|FINERACT-3346|fineract-provider|share dividends computed in double did not add up"
)

mkdir -p "$OUT"
flagged=0
printf '| Fix | Issue | What was wrong | Flagged before the fix | Warning gone after |\n| --- | --- | --- | --- | --- |\n' > "$OUT/results.md"
for entry in "${FIXES[@]}"; do
  IFS='|' read -r commit issue module what <<< "$entry"
  files=$(git -C "$FINERACT" show --format= --name-only "$commit" -- '*/src/main/*' | xargs -n1 basename | sed 's/\.java$//' | paste -sd'|' -)
  counts=()
  for side in before after; do
    rev=$commit; [ "$side" = before ] && rev="$commit^"
    src="$OUT/src-$commit-$side"
    rm -rf "$src" && mkdir -p "$src"
    git -C "$FINERACT" archive "$rev" "$module/src/main/java" | tar -x -C "$src"
    java -jar "$RK" scan --src "$src/$module/src/main/java" --out "$OUT/scan-$commit-$side" > /dev/null
    n=$(sed -n '/## Warnings/,/## Methods/p' "$OUT/scan-$commit-$side/report.md" | grep -E "^- \`[^\`]*($files)\." | grep -c . || true)
    counts+=("$n")
    rm -rf "$src"
  done
  before=${counts[0]}; after=${counts[1]}
  yes_before=no; gone=n/a
  if [ "$before" -gt 0 ]; then
    yes_before="yes ($before)"
    if [ "$after" -lt "$before" ]; then gone=yes; else gone="no ($after left)"; fi
    [ "$after" -lt "$before" ] && flagged=$((flagged + 1))
  fi
  printf '| %s | %s | %s | %s | %s |\n' "$commit" "$issue" "$what" "$yes_before" "$gone" >> "$OUT/results.md"
done
cat "$OUT/results.md"
echo
echo "Flagged by the scanner alone: $flagged of ${#FIXES[@]}"
