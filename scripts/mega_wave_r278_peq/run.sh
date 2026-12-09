#!/usr/bin/env bash
set -Eeuo pipefail
# Canonical integrated runner; includes the historical PEQ/OPRA/readback cases.
exec bash "$(dirname "$0")/run_float_bus.sh"
