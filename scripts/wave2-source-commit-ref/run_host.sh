#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")"
build=$(mktemp -d)
trap 'rm -rf "$build"' EXIT
${CC:-cc} -std=c11 -O2 -Wall -Wextra -Werror -fsanitize=undefined \
  -DMW2P_TEST_TINYUSB -Ihost_stubs source_commit.c stream_scheduler.c tinyusb_ingress.c test_source_commit.c -o "$build/test"
"$build/test"
