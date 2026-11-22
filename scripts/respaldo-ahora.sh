#!/usr/bin/env bash
# Respaldo manual inmediato (ademas del automatico cada hora). Queda en ./respaldos/
set -euo pipefail
cd "$(dirname "$0")/.."
docker compose run --rm --no-deps respaldo ahora
ls -lh respaldos/ | tail -5
