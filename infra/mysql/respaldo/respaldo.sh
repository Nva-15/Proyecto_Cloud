#!/bin/bash
# Respaldos logicos periodicos (parte del Plan de Recuperacion ante Desastres).
# Se obtienen de la REPLICA para no cargar a la base de datos primaria.
# RPO = INTERVALO_RESPALDO (por defecto 1 hora); se conservan RETENCION_DIAS dias.
set -u
ORIGEN="${RESPALDO_HOST:-db-replica}"
INTERVALO="${INTERVALO_RESPALDO:-3600}"
RETENCION="${RETENCION_DIAS:-7}"
DESTINO=/respaldos

respaldar() {
  local archivo="$DESTINO/${MYSQL_DATABASE}_$(date +%Y%m%d_%H%M%S).sql.gz"
  if mysqldump -h "$ORIGEN" -u respaldo -p"$RESPALDO_PASSWORD" \
      --single-transaction --routines --triggers --set-gtid-purged=OFF --no-tablespaces \
      "$MYSQL_DATABASE" | gzip > "$archivo.tmp"; then
    mv "$archivo.tmp" "$archivo"
    echo "[respaldo] OK $archivo ($(du -h "$archivo" | cut -f1))"
  else
    rm -f "$archivo.tmp"
    echo "[respaldo] ERROR al respaldar desde $ORIGEN" >&2
  fi
  find "$DESTINO" -name "*.sql.gz" -mtime +"$RETENCION" -delete
}

# modo "una vez" para respaldos manuales: docker compose run --rm respaldo ahora
if [ "${1:-}" = "ahora" ]; then respaldar; exit 0; fi

echo "[respaldo] origen=$ORIGEN intervalo=${INTERVALO}s retencion=${RETENCION}d"
sleep 60   # espera a que la replica termine de sincronizar al iniciar
while true; do
  respaldar
  sleep "$INTERVALO"
done
