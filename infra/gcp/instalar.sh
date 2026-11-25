#!/usr/bin/env bash
# =====================================================================
#  Instalacion del sistema en una VM de Google Cloud (Compute Engine, Ubuntu 24.04)
#  IaaS: la VM la da Google; Docker Compose levanta los 15 contenedores dentro.
#
#  Uso (en la terminal SSH de la VM):
#    repo publico:  curl -fsSL https://raw.githubusercontent.com/Nva-15/Proyecto_Cloud/main/infra/gcp/instalar.sh | bash
#    repo privado:  git clone https://github.com/Nva-15/Proyecto_Cloud.git && bash Proyecto_Cloud/infra/gcp/instalar.sh
#
#  Que hace:
#    1. Instala Docker Engine + Docker Compose (y git) si faltan
#    2. Agrega 2 GB de swap si la VM tiene menos de 12 GB de RAM (margen para la compilacion)
#    3. Clona o actualiza el repositorio en ~/Proyecto_Cloud
#    4. Crea .env con contrasenas ALEATORIAS (solo la primera vez) y publica Grafana para el firewall de GCP
#    5. Construye la imagen y levanta el sistema; espera a que todo este "healthy"
#    6. Muestra la IP publica, las URLs y las credenciales
#  Se puede ejecutar varias veces: no borra datos ni cambia contrasenas existentes.
# =====================================================================
set -euo pipefail

REPO_URL="${REPO_URL:-https://github.com/Nva-15/Proyecto_Cloud.git}"
DESTINO="${DESTINO:-$HOME/Proyecto_Cloud}"
paso() { printf '\n\033[1;36m== %s\033[0m\n' "$*"; }
ok()   { printf '  \033[32m[OK]\033[0m %s\n' "$*"; }
aviso(){ printf '  \033[33m[!]\033[0m  %s\n' "$*"; }

paso "1/6 Docker y git"
if ! command -v docker >/dev/null 2>&1; then
  curl -fsSL https://get.docker.com | sudo sh
  ok "Docker instalado"
else
  ok "Docker ya estaba instalado ($(docker --version | cut -d, -f1))"
fi
command -v git >/dev/null 2>&1 || { sudo apt-get update -qq && sudo apt-get install -y -qq git; }
sudo usermod -aG docker "$USER"
# en esta misma sesion el grupo "docker" aun no aplica: se usa sudo
if docker info >/dev/null 2>&1; then DOCKER="docker"; else DOCKER="sudo docker"; fi

paso "2/6 Memoria"
ram_gb=$(awk '/MemTotal/ {printf "%d", $2/1024/1024}' /proc/meminfo)
if [ "$ram_gb" -lt 12 ] && ! swapon --show | grep -q .; then
  sudo fallocate -l 2G /swapfile && sudo chmod 600 /swapfile && sudo mkswap -q /swapfile && sudo swapon /swapfile
  grep -q '/swapfile' /etc/fstab || echo '/swapfile none swap sw 0 0' | sudo tee -a /etc/fstab >/dev/null
  ok "RAM ${ram_gb} GB + 2 GB de swap"
else
  ok "RAM ${ram_gb} GB"
fi

paso "3/6 Codigo del proyecto"
if [ -f "./docker-compose.yml" ] && [ -d "./infra/gcp" ]; then
  DESTINO="$(pwd)"
elif [ -f "$(dirname "$0")/../../docker-compose.yml" ] 2>/dev/null; then
  DESTINO="$(cd "$(dirname "$0")/../.." && pwd)"
fi
if [ -d "$DESTINO/.git" ]; then
  git -C "$DESTINO" pull --ff-only || aviso "No se pudo actualizar (cambios locales): se usa la version actual"
  ok "Repositorio actualizado en $DESTINO"
else
  git clone "$REPO_URL" "$DESTINO"
  ok "Repositorio clonado en $DESTINO"
fi
cd "$DESTINO"

paso "4/6 Configuracion (.env)"
if [ ! -f .env ]; then
  cp .env.example .env
  for k in MYSQL_PASSWORD MYSQL_ROOT_PASSWORD REPLICA_PASSWORD EXPORTER_PASSWORD RESPALDO_PASSWORD RECORDARME_CLAVE; do
    sed -i "s|^$k=.*|$k=$(openssl rand -hex 12)|" .env
  done
  sed -i "s|^ADMIN_PASSWORD=.*|ADMIN_PASSWORD=Panaderia-$(openssl rand -hex 3)|" .env
  sed -i "s|^GRAFANA_PASSWORD=.*|GRAFANA_PASSWORD=Grafana-$(openssl rand -hex 4)|" .env
  ok ".env creado con contrasenas aleatorias"
else
  ok ".env ya existia: se conservan sus contrasenas"
fi
# Grafana escucha en todas las interfaces de la VM; el firewall de GCP solo deja pasar 80 y 3000.
# Prometheus, Mailpit y MySQL siguen en 127.0.0.1 (no se pueden alcanzar desde Internet).
if grep -q '^BIND_GRAFANA=' .env; then sed -i 's|^BIND_GRAFANA=.*|BIND_GRAFANA=0.0.0.0|' .env; else echo 'BIND_GRAFANA=0.0.0.0' >> .env; fi
chmod 600 .env

paso "5/6 Construyendo y levantando (la primera vez 5-10 min)"
$DOCKER compose up -d --build
printf '  Esperando a que todo este healthy'
for _ in $(seq 1 60); do
  estados=$($DOCKER compose ps app db-primaria db-replica balanceador --format '{{.Health}}')
  total=$(echo "$estados" | grep -c . || true)
  sanos=$(echo "$estados" | grep -cx 'healthy' || true)
  if [ "$total" -ge 5 ] && [ "$sanos" -eq "$total" ]; then echo; ok "Aplicacion (2 replicas), balanceador y bases de datos: healthy"; break; fi
  printf '.'; sleep 5
done
echo

paso "6/6 Listo"
IP=$(curl -s -m 3 -H 'Metadata-Flavor: Google' \
  http://169.254.169.254/computeMetadata/v1/instance/network-interfaces/0/access-configs/0/external-ip || true)
IP=${IP:-IP-EXTERNA-DE-LA-VM}
leer() { grep "^$1=" .env | cut -d= -f2-; }
cat <<FIN

  Aplicacion   http://$IP            usuario: $(leer ADMIN_USERNAME)   clave: $(leer ADMIN_PASSWORD)
  Grafana      http://$IP:3000       usuario: admin   clave: $(leer GRAFANA_PASSWORD)

  Guarda estas claves (tambien estan en $DESTINO/.env).
  Si Grafana no abre: falta la regla de firewall del puerto 3000 (ver docs/guia-gcp.md).

  IMPORTANTE: cierra esta ventana SSH y abre otra para usar "docker" sin sudo.
  Pruebas para la demo (en la nueva ventana):
    cd $DESTINO
    ./scripts/demo-failover.sh                       # caida de una replica, 300 peticiones
    ./scripts/autoescalar.sh                         # autoescalador (terminal 1)
    ./scripts/prueba-carga.sh                        # carga con k6   (terminal 2)
FIN
