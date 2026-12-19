#!/usr/bin/env bash
# Run the reachability probe in JVMs separate from the full SpaceConfig script.
set -euo pipefail
exec bash tools/tests/spaceconfig-platform.sh "${1:?specify a new output directory}" probe
