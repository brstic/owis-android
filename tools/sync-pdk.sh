#!/bin/sh
# Copy the PDK 3000 knowledge headers from the PdkTool repository (github.com/brstic/pdk-3000-tool):
#   tools/sync-pdk.sh ../pdk-3000-tool
# Only its published, data-free headers; never src/pdk_key_local.h or src/mittenbin.h (both stay private).
set -e
src=${1:?path to pdk-3000-tool}/src; dst=$(cd "$(dirname "$0")/.." && pwd)/app/src/main/cpp/pdk
for f in bits3063 clutch_decode dtc_ff dtc_table eeprom_decode env_signals platforms teachin_conditions usage_decode; do cp "$src/$f.h" "$dst/$f.h"; done
echo "synced to $dst"
