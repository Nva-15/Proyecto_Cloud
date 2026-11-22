#!/usr/bin/env bash
# =====================================================================
#  Autoescalador horizontal para Docker Compose (equivale al HPA de Kubernetes
#  y al autoescalado de grupos de instancias de GCP).
#
#  Politica (configurable por variables de entorno):
#    - Cada INTERVALO s consulta en Prometheus la CPU promedio de las replicas.
#    - CPU > OBJETIVO_SUBIR  (70 %) -> agrega 1 replica  (hasta MAX_REPLICAS)
#    - CPU < OBJETIVO_BAJAR  (25 %) durante 3 lecturas -> quita 1 replica (hasta MIN_REPLICAS)
#    - Tras cada cambio espera ENFRIAMIENTO s (evita oscilaciones / "flapping").
#  Uso: ./scripts/autoescalar.sh      (Ctrl+C para detener)
# =====================================================================
set -uo pipefail
cd "$(dirname "$0")/.."

PROMETHEUS="${PROMETHEUS:-http://localhost:9090}"
MIN_REPLICAS="${MIN_REPLICAS:-2}"
MAX_REPLICAS="${MAX_REPLICAS:-5}"
OBJETIVO_SUBIR="${OBJETIVO_SUBIR:-0.70}"
OBJETIVO_BAJAR="${OBJETIVO_BAJAR:-0.25}"
INTERVALO="${INTERVALO:-15}"
ENFRIAMIENTO="${ENFRIAMIENTO:-60}"

consulta() {
  curl -s --data-urlencode "query=$1" "$PROMETHEUS/api/v1/query" \
    | python3 -c "import json,sys; r=json.load(sys.stdin)['data']['result']; print(r[0]['value'][1] if r else 'NaN')"
}
replicas() { docker compose ps app --status running -q | wc -l; }
escalar() {
  echo "$(date +%T)  >>> escalando app de $(replicas) a $1 replicas"
  docker compose up -d --no-deps --no-recreate --scale app="$1" app >/dev/null 2>&1
}

bajas=0
echo "Autoescalador: min=$MIN_REPLICAS max=$MAX_REPLICAS subir>$OBJETIVO_SUBIR bajar<$OBJETIVO_BAJAR"
while true; do
  cpu=$(consulta 'avg(avg_over_time(process_cpu_usage{job="app"}[1m]))')
  n=$(replicas)
  printf "%s  replicas=%s  cpu_promedio=%s\n" "$(date +%T)" "$n" "$cpu"
  if [ "$cpu" != "NaN" ]; then
    if python3 -c "import sys; sys.exit(0 if $cpu > $OBJETIVO_SUBIR else 1)" && [ "$n" -lt "$MAX_REPLICAS" ]; then
      escalar $((n + 1)); bajas=0; sleep "$ENFRIAMIENTO"; continue
    elif python3 -c "import sys; sys.exit(0 if $cpu < $OBJETIVO_BAJAR else 1)" && [ "$n" -gt "$MIN_REPLICAS" ]; then
      bajas=$((bajas + 1))
      if [ "$bajas" -ge 3 ]; then escalar $((n - 1)); bajas=0; sleep "$ENFRIAMIENTO"; continue; fi
    else
      bajas=0
    fi
  fi
  sleep "$INTERVALO"
done
