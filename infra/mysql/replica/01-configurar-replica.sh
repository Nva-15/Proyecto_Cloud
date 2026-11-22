#!/bin/bash
# Se ejecuta UNA sola vez, al crear el volumen de la replica.
# Configura la replicacion asincrona basada en GTID desde db-primaria.
# Al arrancar el servidor definitivo, MySQL inicia la replicacion automaticamente.
set -e
mysql -uroot -p"$MYSQL_ROOT_PASSWORD" <<SQL
CHANGE REPLICATION SOURCE TO
  SOURCE_HOST='${PRIMARIA_HOST:-db-primaria}',
  SOURCE_PORT=3306,
  SOURCE_USER='replicador',
  SOURCE_PASSWORD='${REPLICA_PASSWORD}',
  SOURCE_AUTO_POSITION=1,
  SOURCE_CONNECT_RETRY=10,
  GET_SOURCE_PUBLIC_KEY=1;
-- la replica es de solo lectura (ni root puede escribir); solo el hilo de replicacion aplica cambios
SET PERSIST super_read_only = ON;
SQL
echo "[replica] replicacion configurada desde ${PRIMARIA_HOST:-db-primaria}"
