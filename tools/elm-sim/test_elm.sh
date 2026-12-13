#!/bin/sh
# Build and run the ELM327 bus tests against the emulator: tools/elm-sim/test_elm.sh -> "ALL ELM TESTS PASSED"
set -e
here=$(cd "$(dirname "$0")" && pwd)
c++ -std=c++17 -O1 -I"$here/../../app/src/main/cpp" -I"$here" "$here/test_elm.cpp" -o "$here/test_elm"
exec "$here/test_elm"
