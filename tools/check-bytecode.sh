#!/usr/bin/env bash
# Fails if any .class file under target/ (or inside built jars) has a major version > MAX_MAJOR (61 = Java 17).
# Also reports (never fails on) source constructs that need Java 18+.
# Usage: tools/check-bytecode.sh [root-dir]
set -u
MAX_MAJOR=${MAX_MAJOR:-61}
ROOT=${1:-$(cd "$(dirname "$0")/.." && pwd)}
cd "$ROOT" || exit 2
TMP=$(mktemp -d); trap 'rm -rf "$TMP"' EXIT
checked=0; bad=0; highest=0

major_of() { local hi lo; read -r hi lo < <(od -An -tu1 -j6 -N2 "$1"); echo $((hi*256+lo)); }

check_file() { # file label
  local m; m=$(major_of "$1"); checked=$((checked+1))
  [ "$m" -gt "$highest" ] && highest=$m
  if [ "$m" -gt "$MAX_MAJOR" ]; then echo "BAD  major=$m  $2"; bad=$((bad+1)); fi
}

echo "== Scanning .class files under target/ directories"
while IFS= read -r f; do check_file "$f" "$f"; done < <(find . -path '*/target/*' -name '*.class' -not -path './.git/*')

echo "== Scanning jars under target/ directories"
while IFS= read -r j; do
  d="$TMP/$(echo "$j" | tr '/ ' '__')"; mkdir -p "$d"
  unzip -q -o "$j" '*.class' -d "$d" 2>/dev/null || continue
  while IFS= read -r f; do check_file "$f" "$j!${f#$d/}"; done < <(find "$d" -name '*.class')
done < <(find . -path '*/target/*' -name '*.jar' -not -path './.git/*')

echo "class files checked: $checked, highest major: $highest, limit: $MAX_MAJOR, violations: $bad"

echo "== Source scan for Java 18+ constructs (report only)"
SRC=$(find . -name '*.java' -not -path '*/target/*' -not -path './.git/*' )
scan() { # description regex
  local out; out=$(echo "$SRC" | tr '\n' '\0' | xargs -0 grep -nE "$2" 2>/dev/null)
  if [ -n "$out" ]; then echo "[java18+?] $1"; echo "$out" | sed 's/^/    /'; fi
}
scan "record deconstruction pattern"              '(instanceof|case)[[:space:]]+[A-Z][A-Za-z0-9_<>]*\([A-Za-z]'
scan "switch pattern matching (case Type t ->)"  'case[[:space:]]+[A-Z][A-Za-z0-9_.<>]*[[:space:]]+[a-z][A-Za-z0-9_]*[[:space:]]*(->|:|when)'
scan "case null"                                  'case[[:space:]]+null'
scan "guarded pattern (when)"                     '\)[[:space:]]+when[[:space:]]|[a-z][A-Za-z0-9_]*[[:space:]]+when[[:space:]]'
scan "sequenced collections"                      '\.(getFirst|getLast|removeFirst|removeLast|addFirst|addLast|reversed)\(\)'
scan "virtual threads"                            'Thread\.(ofVirtual|startVirtualThread)|newVirtualThreadPerTaskExecutor'
scan "string templates / STR."                    'STR\."|\bSTR\.'
scan "unnamed variables/patterns (_)"             '(\(|,|[[:space:]])_[[:space:]]*(->|,|\)|=)'
scan "Java 21 APIs (Math.clamp, StringBuilder.repeat, String.indexOf(ch,from,to), Character.isEmoji)" 'Math\.clamp|\.repeat\(.*,.*\)|Character\.isEmoji|splitWithDelimiters'
scan "Java 18+ APIs (Files.mismatch is 12; URL.of, Duration.isPositive 18)" 'URL\.of\(|Runtime\.exec|HexFormat'
scan "implicit class / unnamed class main"        'void[[:space:]]+main\(\)'
echo "(source scan is heuristic; the compiler on JDK 17 is the authority)"

[ "$bad" -eq 0 ] && [ "$checked" -gt 0 ] || { [ "$checked" -eq 0 ] && echo "ERROR: no class files found (run mvn verify first)"; exit 1; }
echo "OK: all class files <= major $MAX_MAJOR"
