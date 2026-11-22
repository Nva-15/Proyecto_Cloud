#!/bin/bash
# Se ejecuta UNA sola vez, al crear el volumen de la base de datos primaria.
# Crea los usuarios tecnicos con el minimo privilegio necesario.
set -e
mysql -uroot -p"$MYSQL_ROOT_PASSWORD" <<SQL
-- replicacion asincrona hacia db-replica
CREATE USER IF NOT EXISTS 'replicador'@'%' IDENTIFIED BY '${REPLICA_PASSWORD}';
GRANT REPLICATION SLAVE ON *.* TO 'replicador'@'%';

-- metricas para Prometheus (mysqld-exporter)
CREATE USER IF NOT EXISTS 'exporter'@'%' IDENTIFIED BY '${EXPORTER_PASSWORD}' WITH MAX_USER_CONNECTIONS 3;
GRANT PROCESS, REPLICATION CLIENT, SELECT ON *.* TO 'exporter'@'%';

-- respaldos logicos (mysqldump) desde la replica
CREATE USER IF NOT EXISTS 'respaldo'@'%' IDENTIFIED BY '${RESPALDO_PASSWORD}';
GRANT SELECT, SHOW VIEW, TRIGGER, LOCK TABLES, EVENT, PROCESS, RELOAD, REPLICATION CLIENT ON *.* TO 'respaldo'@'%';
FLUSH PRIVILEGES;
SQL
echo "[primaria] usuarios replicador, exporter y respaldo creados"
