# Guía: desplegar en Google Cloud y hacer las pruebas para el docente

Despliegue **IaaS** en una máquina virtual de **Compute Engine** (Google Cloud) con Docker Compose: el mismo
sistema de 15 contenedores del entorno simulado. El docente ve la **aplicación** y **Grafana** en la IP pública
de la VM; las pruebas se lanzan **dentro de la VM**.

```
Internet ──► Firewall de Google Cloud (solo 80 y 3000) ──► VM "panaderia" (Ubuntu 24.04)
                                                            ├─ :80   Nginx ─► 2–5 réplicas de la app ─► MySQL primaria ─► réplica
                                                            └─ :3000 Grafana (con contraseña) ◄── consulta a Prometheus y Loki
             Prometheus, Mailpit y MySQL: solo dentro de la VM (no accesibles desde Internet)
```

**Resumen:** 1) cuenta → 2) VM y firewall → 3) Docker → 4) clonar → 5) `.env` → 6) levantar → 7) verificar →
8) pruebas → 9) guion de la sustentación. (Atajo: el script de la sección 6.1 hace los pasos 3 a 6 solo.)

---

## 1. Cuenta de Google Cloud (una sola vez)

1. Entra a **https://cloud.google.com/free** → **Comenzar gratis** → registra la tarjeta (solo para verificar).
   La prueba da **US$ 300 por 90 días** y **no cobra al terminar** si no "actualizas" la cuenta.
2. Arriba a la izquierda, **selector de proyectos → Proyecto nuevo** → nombre `panaderia-cloud` → **Crear**.
   Anota el **ID del proyecto** que aparece en el selector (puede ser `panaderia-cloud` o `panaderia-cloud-123456`).
3. **Alerta de presupuesto:** menú ☰ → **Facturación → Presupuestos y alertas → Crear presupuesto** →
   monto **US$ 20**, alertas al 50 % y 100 %.

## 2. Crear la máquina virtual y el firewall

Arriba a la derecha pulsa **Activar Cloud Shell** (ícono `>_`): se abre una terminal conectada a tu cuenta.
Pega los comandos **uno por uno** (cambia `panaderia-cloud` por el ID de tu proyecto):

```bash
gcloud config set project panaderia-cloud
```

```bash
gcloud services enable compute.googleapis.com
```

**Reservar una IP externa estática** (así la VM conserva la misma IP aunque la detengas y la vuelvas a encender):

```bash
gcloud compute addresses create panaderia-ip --region=southamerica-west1
```

**Crear la VM** usando esa IP (4 vCPU, 16 GB de RAM, Ubuntu 24.04, disco de 30 GB, región Santiago de Chile):

```bash
gcloud compute instances create panaderia --zone=southamerica-west1-a --machine-type=e2-standard-4 --image-family=ubuntu-2404-lts-amd64 --image-project=ubuntu-os-cloud --boot-disk-size=30GB --boot-disk-type=pd-balanced --tags=panaderia-web --address=panaderia-ip
```

**Regla de firewall:** solo el puerto **80** (aplicación) y **3000** (Grafana), y solo para la VM con la etiqueta `panaderia-web`:

```bash
gcloud compute firewall-rules create panaderia-permitir-web --network=default --direction=INGRESS --action=ALLOW --rules=tcp:80,tcp:3000 --source-ranges=0.0.0.0/0 --target-tags=panaderia-web
```

Ver la **IP externa** (anótala: es la dirección fija del sistema, para el docente, el informe y Brevo):

```bash
gcloud compute addresses describe panaderia-ip --region=southamerica-west1 --format="value(address)"
```

> **¿Por qué IP estática?** Por defecto Google da una IP *efímera*: no cambia al reiniciar la VM ni al reiniciar
> los contenedores, pero **sí cambia al detener y volver a encender la VM**. La IP estática queda reservada a tu
> proyecto. Costo aproximado (se descuenta del crédito; confírmalo en la página de precios de Google): ~US$ 0,005
> por hora con la VM encendida (igual que la efímera) y ~US$ 0,01 por hora con la VM detenida.
>
> **Si ya creaste la VM sin IP estática**, convierte su IP actual en estática (con la VM encendida):
>
> ```bash
> gcloud compute addresses create panaderia-ip --region=southamerica-west1 --addresses=IP-ACTUAL-DE-LA-VM
> ```
>
> Con clics: **Red de VPC → Direcciones IP** → la IP de `panaderia` (tipo *Efímera*) → **⋮ → Promover a dirección IP estática**.

> **Tamaño:** `e2-standard-4` (~US$ 0,15–0,20 por hora encendida; confírmalo en la calculadora de precios) para que
> se vea bien la elasticidad. Para gastar menos usa `--machine-type=e2-standard-2` (8 GB): todo funciona, pero la
> prueba de carga satura antes. Se puede cambiar después (sección 10).
>
> **Con clics en la consola:** primero **Red de VPC → Direcciones IP → Reservar dirección IP estática externa**
> (nombre `panaderia-ip`, región `southamerica-west1`). Luego Compute Engine → Instancias de VM → **Crear instancia**
> → nombre `panaderia`, región `southamerica-west1`, tipo `e2-standard-4`, disco de arranque **Ubuntu 24.04 LTS (x86/64)**
> de 30 GB; en *Redes → Etiquetas de red* escribe `panaderia-web` y en *Interfaz de red → Dirección IPv4 externa*
> elige `panaderia-ip` → Crear. Luego **Red de VPC → Firewall → Crear regla**:
> destinos = etiqueta `panaderia-web`, rango de origen `0.0.0.0/0`, TCP `80,3000`.

## 3. Instalar Docker en la VM

En **Compute Engine → Instancias de VM**, en la fila de `panaderia`, pulsa **SSH**: se abre la terminal de la VM
en el navegador. Pega:

```bash
sudo apt-get update && sudo apt-get install -y git
```

```bash
curl -fsSL https://get.docker.com | sudo sh
```

(Es el script oficial de Docker: agrega el repositorio de Docker e instala **Docker Engine** y **Docker Compose**.)

Permitir usar `docker` sin `sudo`:

```bash
sudo usermod -aG docker $USER
```

**Cierra la ventana SSH y abre otra** (botón SSH de nuevo) para que se aplique. Comprueba:

```bash
docker --version && docker compose version
```

**(Opcional, recomendado con `e2-standard-2`)** 2 GB de memoria de intercambio (swap) como margen:

```bash
sudo fallocate -l 2G /swapfile && sudo chmod 600 /swapfile && sudo mkswap /swapfile && sudo swapon /swapfile && echo '/swapfile none swap sw 0 0' | sudo tee -a /etc/fstab
```

## 4. Clonar el repositorio

```bash
git clone https://github.com/Nva-15/Proyecto_Cloud.git && cd Proyecto_Cloud
```

> Si el repositorio es **privado**, pedirá usuario de GitHub y, como contraseña, un **token**
> (GitHub → Settings → Developer settings → Personal access tokens → *Generate new token*, permiso de lectura
> del repositorio). **Nunca** subas el `.env` al repositorio para "pasarlo" a la VM: queda en el historial.

## 5. Crear el archivo `.env`

```bash
cp .env.example .env
```

**Contraseñas aleatorias** para la base de datos (un solo comando):

```bash
for k in MYSQL_PASSWORD MYSQL_ROOT_PASSWORD REPLICA_PASSWORD EXPORTER_PASSWORD RESPALDO_PASSWORD RECORDARME_CLAVE; do sed -i "s|^$k=.*|$k=$(openssl rand -hex 12)|" .env; done
```

Edita el resto:

```bash
nano .env
```

| Variable | Valor en la VM | Para qué |
|---|---|---|
| `ADMIN_PASSWORD` | Una clave tuya (no `Admin123!`) | Login del administrador de la app |
| `GRAFANA_PASSWORD` | Una clave tuya (no `Grafana123!`) | Login de Grafana (queda publicado en el puerto 3000) |
| `BIND_GRAFANA` | `0.0.0.0` | Grafana acepta conexiones de fuera; el firewall de GCP decide quién llega |
| `BREVO_API_KEY` | Tu API key de Brevo | Correos reales (si se deja vacío, los correos van a Mailpit, que no se publica) |
| `BREVO_REMITENTE` | El correo **verificado** como remitente en Brevo | Dirección "De:" de los comprobantes |
| `GROQ_API_KEY` / `GEMINI_API_KEY` | Opcional | Asistente de IA "Pandito" |

En `nano`: **Ctrl + O**, **Enter** para guardar; **Ctrl + X** para salir. Protege el archivo:

```bash
chmod 600 .env
```

**Brevo en la VM:** en Brevo → **Configuración → Seguridad → IP autorizadas**, agrega la **IP externa de la VM**
(igual que hiciste con la IP de tu casa). Si no, el primer envío falla con **401** (se ve en
Administración → Notificaciones y se reintenta solo cuando la autorices).

> **Importante:** define las contraseñas **antes** del primer `docker compose up`. MySQL las guarda al crearse;
> si se cambian después, la app no podrá conectarse (habría que borrar los datos con `docker compose down -v`).
>
> **Alternativa:** subir tu `.env` de la PC con el botón **Subir archivo** de la ventana SSH (arriba a la derecha)
> y moverlo: `mv ~/.env ~/Proyecto_Cloud/.env` (agrega luego `BIND_GRAFANA=0.0.0.0` y cambia las contraseñas).

## 6. Levantar el sistema

```bash
docker compose up -d --build
```

La primera vez tarda **5–10 min**: descarga las imágenes (MySQL, Nginx, Prometheus, Grafana, Loki…), compila la
aplicación con Maven dentro de Docker y levanta los 15 contenedores.

### 6.1 Atajo: todo con un script

Los pasos 3 a 6 los hace solo el script del repositorio (instala Docker y git, clona, crea el `.env` con
contraseñas aleatorias, levanta y muestra la IP y las claves al final):

```bash
curl -fsSL https://raw.githubusercontent.com/Nva-15/Proyecto_Cloud/main/infra/gcp/instalar.sh | bash
```

(Repositorio privado: `git clone https://github.com/Nva-15/Proyecto_Cloud.git && bash Proyecto_Cloud/infra/gcp/instalar.sh`.)
Si quieres Brevo, agrega después la API key al `.env` y ejecuta `docker compose up -d`.

## 7. Verificar

```bash
docker compose ps
```

Todo en `running`; `app` (×2), `balanceador`, `db-primaria` y `db-replica` en `(healthy)` (1–2 min después de levantar).
Luego, en el navegador de tu PC:

| Qué | Dirección | Comprobación |
|---|---|---|
| Aplicación | `http://IP-EXTERNA` | Iniciar sesión como `admin` y registrar una venta |
| Grafana | `http://IP-EXTERNA:3000` | Usuario `admin` + `GRAFANA_PASSWORD`; tablero **Panadería Los Andes · Infraestructura Cloud** con datos |

### Qué mostrar en Grafana (Prometheus no se publica: Grafana muestra su información)

| Menú de Grafana | Qué se ve | Equivale en Prometheus a… |
|---|---|---|
| **Dashboards → Panadería Los Andes** | Réplicas sanas, peticiones/s, errores 5xx, latencia, CPU y memoria por réplica, almacenamiento de MySQL, retraso de réplica, comprobantes por correo, logs | Las métricas |
| **Alerting → Alert rules** | Las **13 alertas** de Prometheus (grupos *disponibilidad*, *rendimiento*, *correos*) con su estado *Normal / Pending / Firing* | *Alerts* |
| **Explore** (fuente *Prometheus*) | Consultas a mano, por ejemplo `up{job="app"}` (réplicas vivas) o `avg(process_cpu_usage{job="app"})` (CPU promedio) | *Query* y *Targets* |
| **Explore** (fuente *Loki*) | Logs de todos los contenedores, por ejemplo `{servicio="app"}` o `{servicio="balanceador"}` | — |
| **Connections → Data sources** | Grafana está conectado a **Prometheus** (series temporales) y **Loki** (logs) | — |

Frase para la sustentación: *"Prometheus es la base de datos de series temporales que recolecta y guarda las
métricas cada 10 segundos y evalúa las alertas; Grafana es el tablero que las consulta y las muestra."*

## 8. Pruebas para el docente

Prepara la pantalla: **Grafana en el proyector** (rango *Last 15 minutes*, actualización *5s*, arriba a la derecha)
y la ventana SSH al lado. Todas las pruebas se ejecutan **en la VM**, dentro de `~/Proyecto_Cloud`.

### 8.1 Tolerancia a fallos: caída de una réplica (300 peticiones)

```bash
cd ~/Proyecto_Cloud && ./scripts/demo-failover.sh
```

El script inicia sesión, envía **300 peticiones**, a los 2 s **apaga de golpe una réplica** (`docker kill`) y al final
la vuelve a encender.

| Dónde mirar | Qué debe ver el docente |
|---|---|
| Terminal → *Resultado por código HTTP* | `300 200`: las 300 peticiones correctas, 0 errores |
| Terminal → *Peticiones atendidas por cada réplica* | Las dos IPs de las réplicas; las que dicen `IP1, IP2` son peticiones que fallaron en una y el balanceador **reintentó en la otra** |
| Grafana → **Réplicas sanas** | Baja de **2 a 1** (naranja) y vuelve a **2** |
| Grafana → **Errores 5xx** | Se queda en **0 %** |
| Grafana → **Peticiones por réplica** | Una línea cae y la otra recibe todo |
| Grafana → **Alerting → Alert rules** | `ReplicaCaida` y `MenosDeDosReplicas` pasan a *Pending* (y a *Firing* si la caída dura más de 30 s / 1 min) |

Qué explicar: el balanceador Nginx detecta la falla y reintenta en la otra réplica (`proxy_next_upstream`); la
sesión no se pierde porque está guardada en MySQL (Spring Session); Docker reinicia la réplica (`restart`).

### 8.2 Rendimiento y escalabilidad horizontal automática (2 → 5 réplicas)

Abre **dos ventanas SSH** (botón SSH dos veces).

**Ventana 1, el autoescalador** (cada 15 s mira la CPU en Prometheus; > 70 % agrega una réplica, < 25 % en 3 lecturas la quita):

```bash
cd ~/Proyecto_Cloud && ./scripts/autoescalar.sh
```

**Ventana 2, la prueba de carga** (k6: usuarios virtuales que inician sesión y navegan; sube a 80 y luego baja):

```bash
cd ~/Proyecto_Cloud && USUARIOS=80 ./scripts/prueba-carga.sh
```

| Dónde mirar | Qué debe ver el docente |
|---|---|
| Ventana 1 | `cpu_promedio` sube; al pasar **0.70**: `>>> escalando app de 2 a 3 replicas`, luego 4 y 5 |
| Grafana → **Réplicas sanas** | 2 → 3 → 4 → 5 |
| Grafana → **Peticiones por réplica** | Aparecen líneas nuevas y la carga se reparte entre todas |
| Grafana → **CPU de cada réplica** | Sube con la carga y baja cuando se agregan réplicas |
| Ventana 2 (resumen final de k6) | `http_reqs` (peticiones totales), `http_req_failed` (**~0 %**) y `http_req_duration p(95)` (latencia) |

Cuando termina la carga, el autoescalador baja a 2 réplicas en unos minutos (enfriamiento de 60 s entre cambios).
Para detenerlo: **Ctrl + C** en la ventana 1. Si quedaron más de 2 réplicas:

```bash
docker compose up -d --scale app=2
```

### 8.3 Escalabilidad horizontal manual

```bash
docker compose up -d --scale app=4
```

En Grafana, **Réplicas sanas = 4** en unos segundos; Nginx las agrega solo (DNS de Docker, sin reiniciar). Volver a 2:
`docker compose up -d --scale app=2`.

### 8.4 Escalabilidad vertical (cambiar el tamaño de la VM)

En **Cloud Shell** (la VM se detiene ~1 minuto; los contenedores arrancan solos al encender):

```bash
gcloud compute instances stop panaderia --zone=southamerica-west1-a
```

```bash
gcloud compute instances set-machine-type panaderia --zone=southamerica-west1-a --machine-type=e2-standard-2
```

```bash
gcloud compute instances start panaderia --zone=southamerica-west1-a
```

(Para volver: el mismo comando con `e2-standard-4`.) Dentro del compose, la escalabilidad vertical por contenedor
se ajusta con `deploy.resources.limits` (CPU y memoria de cada réplica).

### 8.5 (Opcional) Carga desde fuera de Google Cloud

Para que el tráfico pase por Internet, en **Cloud Shell** (no en la VM):

```bash
git clone https://github.com/Nva-15/Proyecto_Cloud.git && cd Proyecto_Cloud
```

```bash
docker run --rm -i -e BASE_URL=http://IP-EXTERNA -e USUARIOS=40 -e USUARIO=admin -e CLAVE='TU-ADMIN-PASSWORD' -v "$PWD/scripts/carga:/scripts:ro" grafana/k6:1.2.2 run /scripts/prueba.js
```

### 8.6 (Opcional) Caída de la base de datos primaria (DRP)

```bash
docker compose stop db-primaria
```

Grafana: **MySQL primaria → CAÍDA** y alerta `BaseDeDatosCaida`. Promover la réplica:

```bash
./scripts/promover-replica.sh
```

El sistema vuelve a funcionar en ~30 s sobre la réplica. **Al terminar la clase**, para dejarlo limpio (borra los datos de prueba):

```bash
docker compose down -v && docker compose up -d
```

## 9. Guion rápido de la sustentación (~10 min)

**15 minutos antes:** iniciar la VM si estaba detenida (sección 10) → esperar 3 min → `docker compose ps` → abrir la
app y Grafana en la IP estática de siempre.

| # | Qué hacer | Qué decir |
|---|---|---|
| 1 | Consola de Google Cloud: la VM y la regla de firewall | IaaS en Compute Engine; solo los puertos 80 y 3000 abiertos |
| 2 | `docker compose ps` en la ventana SSH | 15 contenedores en 6 redes aisladas; 2 réplicas sanas |
| 3 | `http://IP`: registrar una venta con comprobante por correo | La venta responde al instante; el correo se envía en segundo plano con reintentos e idempotencia |
| 4 | Grafana: tablero, **Alerting** y **Explore** | Prometheus guarda las métricas, Grafana las muestra; logs centralizados con Loki |
| 5 | `./scripts/demo-failover.sh` | Tolerancia a fallos: 300/300 y 0 % de errores |
| 6 | Autoescalador + `prueba-carga.sh` | Elasticidad: 2 → 5 réplicas y de regreso a 2 |
| 7 | (Opcional) Caída de la BD y `promover-replica.sh` | DRP: recuperación en ~30 s |
| 8 | El repositorio en GitHub (Dockerfile, compose, Terraform) | Infraestructura como código |

## 10. Ahorrar crédito y terminar

* **Detener** cuando no la uses (solo se cobra el disco, centavos al día):

  ```bash
  gcloud compute instances stop panaderia --zone=southamerica-west1-a
  ```

* **Encender** (los contenedores arrancan solos):

  ```bash
  gcloud compute instances start panaderia --zone=southamerica-west1-a
  ```

* La **IP estática** se mantiene al detener y encender: no hay que cambiar nada en Brevo ni en el informe.
* **Al terminar el curso:** borrar la VM, la regla de firewall y **liberar la IP** (si no, se sigue cobrando):

  ```bash
  gcloud compute instances delete panaderia --zone=southamerica-west1-a
  ```

  ```bash
  gcloud compute firewall-rules delete panaderia-permitir-web
  ```

  ```bash
  gcloud compute addresses delete panaderia-ip --region=southamerica-west1
  ```

## 11. Alternativa: HTTPS con Cloudflare

Si se quiere una URL **HTTPS** (por ejemplo, para abrirla desde el celular sin la advertencia "no seguro"), en la VM:

```bash
./scripts/publicar-tunel.sh
```

Muestra `https://….trycloudflare.com`. Para cerrarlo: `./scripts/publicar-tunel.sh detener`.

## Problemas frecuentes

| Síntoma | Solución |
|---|---|
| `Quota 'CPUS' exceeded` al crear la VM | La cuenta de prueba limita los vCPU por región: usa `--machine-type=e2-standard-2` |
| `permission denied ... docker.sock` | Cierra la ventana SSH y abre otra (el grupo `docker` aplica en la sesión nueva) |
| `http://IP` no carga | Falta la regla de firewall o la etiqueta `panaderia-web` en la VM (sección 2) |
| Grafana (`:3000`) no carga | La regla debe incluir `tcp:3000` y el `.env` debe tener `BIND_GRAFANA=0.0.0.0` (luego `docker compose up -d`) |
| Grafana no muestra las alertas en *Alerting* | Míralas en el tablero (**Réplicas sanas**, **MySQL primaria**) o en la VM: `curl -s localhost:9090/api/v1/alerts` |
| Error 500 y en los logs `--read-only option` | `docker compose exec db-primaria sh -c 'mysql -uroot -p"$MYSQL_ROOT_PASSWORD" -e "SET PERSIST super_read_only=OFF; SET PERSIST read_only=OFF;"'` |
| La demo de caída muestra `302` en vez de `200` | Las credenciales no coinciden: revisa `ADMIN_USERNAME` y `ADMIN_PASSWORD` en el `.env` |
| Correos en **ERROR 401** (Notificaciones) | Autoriza la IP externa de la VM en Brevo → Seguridad → IP autorizadas |
| La VM va lenta durante la carga | Usa `e2-standard-4` o baja la carga: `USUARIOS=40 ./scripts/prueba-carga.sh` |
| Cambió la IP después de detener la VM | La VM se creó sin IP estática: conviértela con el comando de la sección 2 (*Si ya creaste la VM sin IP estática*) |
| `The resource 'panaderia-ip' already exists` | La IP ya está reservada: sigue con el comando de crear la VM |
