#!/usr/bin/env bash
# =====================================================================
#  Publica el entorno simulado en Internet con HTTPS, sin abrir puertos,
#  sin cuenta y sin tarjeta: Cloudflare Quick Tunnel.
#    ./scripts/publicar-tunel.sh          -> muestra https://xxxx.trycloudflare.com
#    ./scripts/publicar-tunel.sh detener  -> cierra el tunel
#  Flujo: usuario -> red de Cloudflare (HTTPS) -> contenedor "tunel" -> Nginx -> replicas
#  La URL cambia cada vez que se reinicia el tunel (es una URL temporal de demostracion).
# =====================================================================
set -euo pipefail
cd "$(dirname "$0")/.."

if [ "${1:-}" = "detener" ]; then
  docker compose --profile tunel stop tunel && docker compose --profile tunel rm -f tunel
  exit 0
fi

docker compose ps balanceador --status running -q | grep -q . \
  || { echo "Primero levanta el sistema: docker compose up -d"; exit 1; }

docker compose --profile tunel up -d tunel
echo "Esperando la URL publica del tunel..."
for i in $(seq 1 30); do
  url=$(docker compose --profile tunel logs tunel 2>/dev/null | grep -o 'https://[a-z0-9-]*\.trycloudflare\.com' | tail -1 || true)
  [ -n "$url" ] && break
  sleep 2
done
if [ -z "${url:-}" ]; then
  echo "No se obtuvo la URL. Revisa: docker compose --profile tunel logs tunel"; exit 1
fi
cat <<FIN

=====================================================================
 Sistema publicado en Internet (HTTPS):   $url
 Compartela o genera un QR para abrirla desde el celular.
 Para cerrarla:  ./scripts/publicar-tunel.sh detener
=====================================================================
FIN
