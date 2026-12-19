#!/usr/bin/env bash
# Run the full User Macro endpoint in isolated javax and jakarta JVMs.
set -euo pipefail
exec bash tools/tests/spaceconfig-platform.sh "${1:?specify a new output directory}" macros
