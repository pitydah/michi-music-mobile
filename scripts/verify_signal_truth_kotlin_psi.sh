#!/usr/bin/env bash
# Pure-syntax smoke test. Does NOT compile Android symbols, run Lint or validate binary compatibility.
set -Eeuo pipefail
ROOT="$(cd -- "$(dirname -- "${BASH_SOURCE[0]}")/.." && pwd -P)"
for c in kotlinc java git mktemp; do command -v "$c" >/dev/null || { echo "KOTLIN_PSI=BLOCKED: missing $c" >&2; exit 3; }; done
KOTLIN_LIB="$(dirname "$(dirname "$(realpath "$(command -v kotlinc)")")")/lib"
[[ -f "$KOTLIN_LIB/kotlin-compiler.jar" ]] || { echo 'KOTLIN_PSI=BLOCKED: Kotlin PSI compiler unavailable'; exit 3; }
OUT="$(mktemp -d)"
trap 'rm -rf -- "$OUT"' EXIT
kotlinc -cp "$KOTLIN_LIB/kotlin-compiler.jar" \
    "$ROOT/scripts/signal-truth-psi/SourcePsiCheck.kt" -d "$OUT/psi.jar"
mapfile -d '' files < <(git -C "$ROOT" diff --cached --name-only --diff-filter=ACMR -z -- '*.kt')
(( ${#files[@]} > 0 )) || { echo 'KOTLIN_PSI=BLOCKED: empty staged source set'; exit 3; }
paths=()
for f in "${files[@]}"; do paths+=("$ROOT/$f"); done
java -cp "$OUT/psi.jar:$KOTLIN_LIB/*" org.michimusic.signaltruth.verification.SourcePsiCheckKt "${paths[@]}"
