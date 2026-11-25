#!/usr/bin/env bash
# Prueba de elasticidad: genera carga con k6 contra el balanceador.
#   ./scripts/prueba-carga.sh            (50 usuarios virtuales en el pico)
#   USUARIOS=150 ./scripts/prueba-carga.sh
# Mientras corre, observar Grafana (CPU, peticiones por replica) y, en otra terminal,
# ./scripts/autoescalar.sh para ver como se agregan y quitan replicas.
set -euo pipefail
export MSYS_NO_PATHCONV=1   # Git Bash / MSYS2 en Windows: no convertir las rutas del -v de docker
cd "$(dirname "$0")/.."
leer_env() { [ -f .env ] && grep -m1 "^$1=" .env | cut -d= -f2- | tr -d '\r'; }
USUARIO="${USUARIO:-$(leer_env ADMIN_USERNAME || true)}"
CLAVE="${CLAVE:-$(leer_env ADMIN_PASSWORD || true)}"
docker run --rm -i --name k6-carga \
  --network panaderia-cloud_red-publica --ip 10.10.1.200 \
  -e BASE_URL=http://balanceador -e USUARIOS="${USUARIOS:-50}" \
  -e USUARIO="${USUARIO:-admin}" -e CLAVE="${CLAVE:-Admin123!}" \
  -v "$PWD/scripts/carga:/scripts:ro" \
  grafana/k6:1.2.2 run /scripts/prueba.js
