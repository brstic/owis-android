#!/bin/sh
# Build and run the PDK 3000 tests against a simulated control unit: tools/pdk-test/test_pdk.sh -> "ALL PDK TESTS PASSED"
set -e
here=$(cd "$(dirname "$0")" && pwd); out=${TMPDIR:-/tmp}/owis_test_pdk
c++ -std=c++17 -O1 -I"$here/../../app/src/main/cpp" "$here/test_pdk.cpp" -o "$out"
exec "$out"
