#!/usr/bin/env bash
# =====================================================================
#  Demostracion de tolerancia a fallos (para la sustentacion):
#  1. inicia sesion y envia peticiones continuas al balanceador
#  2. a mitad de la prueba "apaga" una replica de golpe
#  3. muestra cuantas peticiones fallaron (deberian ser 0) y que replica atendio cada una
#  4. vuelve a levantar la replica (autorecuperacion)
# =====================================================================
set -uo pipefail
cd "$(dirname "$0")/.."
leer_env() { [ -f .env ] && grep -m1 "^$1=" .env | cut -d= -f2- | tr -d '\r'; }
URL="${URL:-http://localhost:$(leer_env PUERTO_PUBLICO || true)}"; URL="${URL%:}"; URL="${URL%:80}"
USUARIO="${USUARIO:-$(leer_env ADMIN_USERNAME || true)}"; USUARIO="${USUARIO:-admin}"
CLAVE="${CLAVE:-$(leer_env ADMIN_PASSWORD || true)}"; CLAVE="${CLAVE:-Admin123!}"
TOTAL="${TOTAL:-300}"
COOKIES=$(mktemp); RESULTADOS=$(mktemp)

curl -s -c "$COOKIES" -o /dev/null --data-urlencode "username=$USUARIO" --data-urlencode "password=$CLAVE" "$URL/login"
VICTIMA=$(docker compose ps app -q | head -1)
echo "Replicas activas:"; docker compose ps app --format '  {{.Name}}  {{.Status}}'
echo; echo "Enviando $TOTAL peticiones con sesion iniciada; en 2 s se apaga $(docker inspect -f '{{.Name}}' "$VICTIMA")..."

( for i in $(seq 1 "$TOTAL"); do
    curl -s -b "$COOKIES" -o /dev/null -D - -w "ESTADO %{http_code}\n" "$URL/principal/inicio" \
      | grep -E "^ESTADO|X-Servido-Por" | tr -d '\r' | paste -sd' '
  done > "$RESULTADOS" ) &
sleep 2
docker kill "$VICTIMA" > /dev/null && echo ">>> $(date +%T) replica apagada de golpe (simula caida de una maquina)"
wait

echo; echo "Resultado por codigo HTTP:"; awk '{print $NF}' "$RESULTADOS" | sort | uniq -c
echo; echo "Peticiones atendidas por cada replica (con ',' = fallo en la primera y el balanceador reintento en otra):"
sed -e 's/^X-Servido-Por: //' -e 's/ ESTADO.*//' "$RESULTADOS" | sort | uniq -c
echo; echo ">>> Autorecuperacion: se vuelve a iniciar la replica"
docker start "$VICTIMA" > /dev/null
sleep 5; docker compose ps app --format '  {{.Name}}  {{.Status}}'
rm -f "$COOKIES" "$RESULTADOS"
