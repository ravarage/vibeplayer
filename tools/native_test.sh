#!/bin/sh
# Tests the part of the native code that does not need Android, with any C compiler.
set -e
cd "$(dirname "$0")/.."
out=$(mktemp)
trap 'rm -f "$out"' EXIT
"${CC:-cc}" -std=c11 -D_GNU_SOURCE -Wall -Wextra -Werror -g -fsanitize=address,undefined player/src/test/cpp/text_test.c -o "$out"
"$out"
