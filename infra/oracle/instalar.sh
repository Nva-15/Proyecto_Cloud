#!/usr/bin/env bash
# =====================================================================================
#  Instalacion del sistema en una VM de Oracle Cloud (Always Free, Ubuntu 24.04 ARM)
#
#  Uso (dentro de la VM, por SSH):
#    curl -fsSL https://raw.githubusercontent.com/nva-15/proyecto_cloud/main/infra/oracle/instalar.sh | sudo bash
#  Otra rama:   ... | sudo RAMA=mi-rama bash
#
#  Es idempotente: se puede volver a ejecutar para actualizar el sistema (git pull + rebuild).
#  1. instala Docker Engine + Compose     4. genera .env con contrasenas aleatorias
#  2. abre el puerto 80 en el firewall    5. levanta el stack completo con docker compose
#  3. clona / actualiza el repositorio    6. verifica que responda y muestra los accesos
# =====================================================================================
set -euo pipefail

REPO="${REPO:-https://github.com/nva-15/proyecto_cloud.git}"
RAMA="${RAMA:-main}"
DIR="${DIR:-/opt/panaderia}"
USUARIO="${SUDO_USER:-ubuntu}"
export DEBIAN_FRONTEND=noninteractive

[ "$(id -u)" -eq 0 ] || { echo "Ejecutar con sudo"; exit 1; }
. /etc/os-release
[ "${ID}" = "ubuntu" ] || echo "AVISO: probado en Ubuntu 24.04; detectado ${PRETTY_NAME}"

paso() { echo; echo "==== $* ===="; }

# ---------------------------------------------------------------- 1. Docker
paso "1/6 Instalando Docker Engine y Docker Compose"
if ! command -v docker >/dev/null || ! docker compose version >/dev/null 2>&1; then
  apt-get update -y
  apt-get install -y ca-certificates curl git openssl python3
  install -m 0755 -d /etc/apt/keyrings
  curl -fsSL https://download.docker.com/linux/ubuntu/gpg -o /etc/apt/keyrings/docker.asc
  chmod a+r /etc/apt/keyrings/docker.asc
  echo "deb [arch=$(dpkg --print-architecture) signed-by=/etc/apt/keyrings/docker.asc] https://download.docker.com/linux/ubuntu ${VERSION_CODENAME} stable" \
    > /etc/apt/sources.list.d/docker.list
  apt-get update -y
  apt-get install -y docker-ce docker-ce-cli containerd.io docker-buildx-plugin docker-compose-plugin
fi
systemctl enable --now docker        # Docker arranca con la VM; los contenedores tienen restart: unless-stopped
usermod -aG docker "$USUARIO" || true
docker --version && docker compose version

# ---------------------------------------------------------------- 2. firewall del sistema operativo
paso "2/6 Abriendo el puerto 80 en el firewall de la VM (iptables)"
# Las imagenes de Ubuntu de Oracle traen iptables con REJECT para todo salvo SSH.
# (Ademas hay que abrir el puerto 80 en la Security List de la VCN, ver docs/despliegue-oracle.md)
if ! iptables -C INPUT -p tcp -m state --state NEW --dport 80 -j ACCEPT 2>/dev/null; then
  linea=$(iptables -L INPUT --line-numbers | awk '/REJECT/ {print $1; exit}')
  if [ -n "${linea}" ]; then
    iptables -I INPUT "${linea}" -p tcp -m state --state NEW --dport 80 -j ACCEPT
  else
    iptables -A INPUT -p tcp -m state --state NEW --dport 80 -j ACCEPT
  fi
  command -v netfilter-persistent >/dev/null && netfilter-persistent save || true
fi
iptables -L INPUT -n --line-numbers | head -12

# ---------------------------------------------------------------- 3. codigo
paso "3/6 Descargando el repositorio (${RAMA})"
if [ -d "${DIR}/.git" ]; then
  git -C "${DIR}" fetch origin "${RAMA}"
  git -C "${DIR}" checkout -q "${RAMA}"
  git -C "${DIR}" pull -q origin "${RAMA}"
else
  git clone -q -b "${RAMA}" "${REPO}" "${DIR}"
fi
cd "${DIR}"
git log --oneline -1

# ---------------------------------------------------------------- 4. secretos
paso "4/6 Configuracion (.env)"
if [ ! -f .env ]; then
  cp .env.example .env
  aleatorio() { openssl rand -hex 12; }
  for v in MYSQL_PASSWORD MYSQL_ROOT_PASSWORD REPLICA_PASSWORD EXPORTER_PASSWORD RESPALDO_PASSWORD RECORDARME_CLAVE; do
    sed -i "s|^${v}=.*|${v}=$(aleatorio)|" .env
  done
  # la app exige mayuscula, minuscula, numero y simbolo
  sed -i "s|^ADMIN_PASSWORD=.*|ADMIN_PASSWORD=Pan-$(aleatorio)A1!|" .env
  sed -i "s|^GRAFANA_PASSWORD=.*|GRAFANA_PASSWORD=Graf-$(aleatorio)B2!|" .env
  echo "Se genero .env con contrasenas aleatorias"
else
  echo ".env ya existe: se conserva"
fi
chmod 600 .env
mkdir -p respaldos
chown -R "${USUARIO}:${USUARIO}" "${DIR}"

# ---------------------------------------------------------------- 5. despliegue
paso "5/6 Construyendo la imagen y levantando el stack (la primera vez tarda 5-10 min)"
docker compose up -d --build --remove-orphans

paso "6/6 Esperando que las replicas esten sanas"
for i in $(seq 1 60); do
  sanas=$(docker compose ps app --format '{{.Status}}' | grep -c '(healthy)' || true)
  [ "${sanas}" -ge 2 ] && break
  sleep 5
done
docker compose ps --format 'table {{.Name}}\t{{.Status}}'
codigo=$(curl -s -o /dev/null -w '%{http_code}' http://localhost/login || true)

IP=$(curl -s --max-time 5 https://ifconfig.me || echo "IP_PUBLICA")
set -a; . ./.env; set +a
cat <<FIN

=====================================================================
 Sistema desplegado (respuesta del balanceador: HTTP ${codigo})

 Aplicacion:  http://${IP}
   usuario: ${ADMIN_USERNAME}   clave: ${ADMIN_PASSWORD}

 Grafana y Prometheus NO se publican a Internet. Desde tu PC:
   ssh -L 3000:localhost:3000 -L 9090:localhost:9090 ${USUARIO}@${IP}
   y abrir http://localhost:3000  (admin / ${GRAFANA_PASSWORD})

 Las contrasenas estan en ${DIR}/.env (guardarlas en un lugar seguro).
=====================================================================
FIN
