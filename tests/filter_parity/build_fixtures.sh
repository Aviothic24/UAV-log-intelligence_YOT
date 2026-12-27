#!/usr/bin/env bash
# Generates the parity cases: synthetic logs, their caches, and the official tool's output.
# Usage: build_fixtures.sh <output-dir> [webtools-checkout]     (needs git, node and python)
set -euo pipefail
root=$(cd "$(dirname "$0")/../.." && pwd)
out=${1:?output directory}
web=${2:-$out/.webtools}
commit=3e58f09a3bb01bae2160f170f41a16a75239057c
if [ ! -f "$web/FilterReview/FilterReview.js" ]; then
  git init -q "$web"
  git -C "$web" fetch -q --depth 1 https://github.com/ArduPilot/WebTools "$commit"
  git -C "$web" checkout -q FETCH_HEAD
  git -C "$web" submodule update -q --init --depth 1 modules/JsDataflashParser modules/fft.js
fi
python3 "$root/tests/filter_parity/synth.py" "$out"
for d in "$out"/*/; do
  node "$root/tools/webtools_oracle/oracle.js" "$web" "$d"
  PYTHONPATH="$root/engine" python3 -c 'import sys; from uavlog.filterdata import extract; extract(sys.argv[1] + "log.bin", sys.argv[1] + "cache")' "$d"
  test -s "$d/expected.tsv"
done
