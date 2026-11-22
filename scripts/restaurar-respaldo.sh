#!/usr/bin/env bash
# =====================================================================
#  DRP - Escenario: perdida o corrupcion de datos (borrado accidental, error humano)
#  Restaura en la base PRIMARIA el respaldo indicado (o el mas reciente).
#  Los cambios se replican solos a db-replica.
#    ./scripts/restaurar-respaldo.sh                       (el mas reciente)
#    ./scripts/restaurar-respaldo.sh respaldos/archivo.sql.gz
# =====================================================================
set -euo pipefail
cd "$(dirname "$0")/.."
set -a; [ -f .env ] && . ./.env; set +a
ARCHIVO="${1:-$(ls -t respaldos/*.sql.gz | head -1)}"
BD="${MYSQL_DATABASE:-panaderia_los_andes}"
echo "Se restaurara '$ARCHIVO' sobre la base '$BD' de db-primaria."
read -r -p "Esto reemplaza los datos actuales. Escriba SI para continuar: " r
[ "$r" = "SI" ] || { echo "Cancelado"; exit 1; }
inicio=$(date +%s)
gunzip -c "$ARCHIVO" | docker compose exec -T db-primaria \
  sh -c 'mysql -uroot -p"$MYSQL_ROOT_PASSWORD" '"$BD"
echo "Restauracion completada en $(( $(date +%s) - inicio )) s (tiempo real de recuperacion = RTO)."
