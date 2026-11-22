#!/usr/bin/env bash
# =====================================================================
#  DRP - Escenario: caida definitiva de la base de datos PRIMARIA
#  Failover manual: la replica se convierte en la nueva primaria y la
#  aplicacion se reconfigura para usarla. RTO objetivo: < 5 minutos.
#    1. detiene la replicacion y quita el modo solo lectura en db-replica
#    2. reinicia las replicas de la app apuntando a db-replica
#  En GCP este paso lo hace Cloud SQL HA automaticamente (failover regional).
# =====================================================================
set -euo pipefail
cd "$(dirname "$0")/.."
set -a; [ -f .env ] && . ./.env; set +a
echo ">>> $(date +%T) Promoviendo db-replica a primaria"
docker compose exec -T db-replica sh -c 'mysql -uroot -p"$MYSQL_ROOT_PASSWORD" -e "
  STOP REPLICA;
  RESET REPLICA ALL;
  SET PERSIST super_read_only = OFF;
  SET PERSIST read_only = OFF;
  SELECT @@hostname AS nueva_primaria, @@read_only AS solo_lectura;"'

echo ">>> $(date +%T) Reconfigurando la aplicacion (DB_HOST=db-replica)"
DB_HOST=db-replica docker compose -f docker-compose.yml -f infra/drp/compose.failover.yml \
  up -d --no-deps app
echo ">>> $(date +%T) Listo. Verificar en Grafana y en http://localhost"
echo "    Para volver a la normalidad: reconstruir la primaria como replica de la nueva primaria (ver docs/)."
