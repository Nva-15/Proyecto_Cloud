# Guía: desplegar en Google Cloud y hacer las pruebas para el docente

Despliegue **IaaS**: una máquina virtual de **Compute Engine** (Google Cloud) con Docker Compose, que ejecuta el
mismo sistema de 15 contenedores del entorno simulado. El docente ve la aplicación y Grafana en la **IP pública
de la VM** y las pruebas se lanzan **dentro de la VM**.

```
Internet ──► Firewall de Google Cloud (solo 80 y 3000) ──► VM "panaderia" (Ubuntu 24.04)
                                                            ├─ :80   Nginx ─► 2–5 réplicas de la app ─► MySQL primaria ─► réplica
                                                            └─ :3000 Grafana (con contraseña)
             Prometheus, Mailpit y MySQL: solo dentro de la VM (no accesibles desde Internet)
```

## 1. Cuenta de Google Cloud (una sola vez)

1. Entra a **https://cloud.google.com/free** → **Comenzar gratis** → registra tu tarjeta (solo verificación).
   La prueba da **US$ 300 por 90 días** y **no cobra al terminar** si no "actualizas" la cuenta.
2. Arriba a la izquierda, **selector de proyectos → Proyecto nuevo** → nombre `panaderia-cloud` → **Crear**.
3. **Alerta de presupuesto:** menú ☰ → **Facturación → Presupuestos y alertas → Crear presupuesto** →
   monto **US$ 20**, alertas al 50 % y 100 %.

## 2. Crear la VM y el firewall (Cloud Shell, copiar y pegar)

Arriba a la derecha pulsa el ícono **Activar Cloud Shell** (`>_`). Se abre una terminal ya conectada a tu cuenta.
Pega estos comandos **uno por uno** (cambia `panaderia-cloud` si tu proyecto tiene otro ID: lo ves en el selector):

```bash
gcloud config set project panaderia-cloud
```

```bash
gcloud services enable compute.googleapis.com
```

Crear la VM (4 vCPU, 16 GB, Ubuntu 24.04, disco de 30 GB, en Santiago de Chile):

```bash
gcloud compute instances create panaderia --zone=southamerica-west1-a --machine-type=e2-standard-4 --image-family=ubuntu-2404-lts-amd64 --image-project=ubuntu-os-cloud --boot-disk-size=30GB --boot-disk-type=pd-balanced --tags=panaderia-web
```

Regla de firewall: **solo** el puerto 80 (aplicación) y 3000 (Grafana) para las VMs con la etiqueta `panaderia-web`:

```bash
gcloud compute firewall-rules create panaderia-permitir-web --network=default --direction=INGRESS --action=ALLOW --rules=tcp:80,tcp:3000 --source-ranges=0.0.0.0/0 --target-tags=panaderia-web
```

> **Tamaño:** `e2-standard-4` (~US$ 0,15–0,20 por hora encendida; confírmalo en la calculadora de precios) se recomienda para que se vea la elasticidad.
> Si quieres gastar menos, usa `--machine-type=e2-standard-2` (8 GB): el sistema y la prueba de caída funcionan
> igual, pero la prueba de carga satura antes. Se puede cambiar después (sección 7).
>
> **Con la consola en lugar de Cloud Shell:** Compute Engine → Instancias de VM → Crear instancia → nombre
> `panaderia`, región `southamerica-west1`, tipo `e2-standard-4`, disco de arranque **Ubuntu 24.04 LTS (x86/64)**
> de 30 GB, en *Redes* agrega la etiqueta `panaderia-web`. Luego en **Red de VPC → Firewall → Crear regla**:
> destino etiqueta `panaderia-web`, origen `0.0.0.0/0`, TCP `80,3000`.

## 3. Instalar todo con un comando

En **Compute Engine → Instancias de VM**, en la fila de `panaderia`, pulsa **SSH**: se abre una terminal de la
VM en el navegador. Pega:

```bash
curl -fsSL https://raw.githubusercontent.com/Nva-15/Proyecto_Cloud/main/infra/gcp/instalar.sh | bash
```

> Si el repositorio es **privado**, ese enlace no funciona; usa en su lugar
> (pedirá tu usuario de GitHub y un *token* como contraseña):
>
> ```bash
> git clone https://github.com/Nva-15/Proyecto_Cloud.git && bash Proyecto_Cloud/infra/gcp/instalar.sh
> ```

Tarda **5–10 minutos** la primera vez. Al final muestra algo así (**guarda las claves**):

```
  Aplicacion   http://34.176.x.x            usuario: admin   clave: Panaderia-3fa9c1
  Grafana      http://34.176.x.x:3000       usuario: admin   clave: Grafana-8b21d07e
```

Después **cierra la ventana SSH y abre otra** (botón SSH de nuevo) para poder usar `docker` sin `sudo`.

### Qué hace el script por dentro (para explicarlo en la sustentación)

| Paso | Comando equivalente | Para qué |
|---|---|---|
| 1. Docker | `curl -fsSL https://get.docker.com \| sudo sh` | Instala Docker Engine y Docker Compose |
| 2. Memoria | `fallocate` + `mkswap` + `swapon` (2 GB, solo si la VM tiene < 12 GB) | Margen de memoria al compilar |
| 3. Código | `git clone https://github.com/Nva-15/Proyecto_Cloud.git` | Trae Dockerfile, compose y configuración |
| 4. Configuración | `cp .env.example .env` + contraseñas con `openssl rand -hex 12` | Ninguna contraseña por defecto en la nube |
| 5. Levantar | `docker compose up -d --build` | Construye la imagen y levanta los 15 contenedores |
| 6. Datos | Lee la IP externa del servidor de metadatos de GCP | Muestra las URLs finales |

En la VM, Grafana escucha en el puerto 3000 de todas las interfaces (`BIND_GRAFANA=0.0.0.0`), pero **solo** el
firewall de Google Cloud decide quién llega. Prometheus, Mailpit y MySQL siguen en `127.0.0.1`.

## 4. Verificar

En la terminal SSH de la VM:

```bash
cd ~/Proyecto_Cloud && docker compose ps
```

Todo `running`; `app` (×2), `balanceador`, `db-primaria` y `db-replica` en `(healthy)`. Luego en tu navegador:

* `http://IP-EXTERNA` → inicio de sesión de la aplicación (con la clave que mostró el script).
* `http://IP-EXTERNA:3000` → Grafana → tablero **Panadería Los Andes · Infraestructura Cloud** con datos.

La IP externa también aparece en la lista de **Instancias de VM**.

## 5. Pruebas para el docente

Prepara la pantalla: **Grafana en el proyector** (rango *Last 15 minutes*, actualización *5s*) y la terminal SSH al lado.

### 5.1 Caída de una réplica (300 peticiones, 0 errores)

```bash
cd ~/Proyecto_Cloud && ./scripts/demo-failover.sh
```

El script inicia sesión, envía **300 peticiones**, **apaga de golpe una réplica** (`docker kill`) y al final la
vuelve a encender.

| Dónde mirar | Qué debe ver el docente |
|---|---|
| Terminal | En *Resultado por código HTTP*: `300 200` (todas correctas) y qué réplica atendió cada una |
| Grafana → **Réplicas sanas** | Baja de **2 a 1** (naranja) y vuelve a **2** |
| Grafana → **Errores 5xx** | Se queda en **0 %** |
| Grafana → **Peticiones por réplica** | Una línea cae y la otra recibe todo el tráfico |
| Prometheus → alertas | `ReplicaCaida` y `MenosDeDosReplicas` (ver sección 5.4) |

Qué explicar: el balanceador Nginx detecta la falla y **reintenta en la otra réplica** (`proxy_next_upstream`), y
la sesión no se pierde porque está guardada en MySQL (Spring Session).

### 5.2 Prueba de carga y elasticidad (2 → 5 réplicas)

Abre **dos ventanas SSH**.

Ventana 1, el autoescalador:

```bash
cd ~/Proyecto_Cloud && ./scripts/autoescalar.sh
```

Ventana 2, la carga (k6, usuarios virtuales que inician sesión y navegan):

```bash
cd ~/Proyecto_Cloud && USUARIOS=80 ./scripts/prueba-carga.sh
```

| Dónde mirar | Qué debe ver el docente |
|---|---|
| Ventana 1 | `cpu_promedio` sube; al pasar **0.70** aparece `>>> escalando app de 2 a 3 replicas`… hasta 5 |
| Grafana → **Réplicas sanas** y **Peticiones por réplica** | Aparecen réplicas nuevas y la carga se reparte |
| Grafana → **CPU de cada réplica** | Sube con la carga y baja al repartirse |
| Ventana 2 (resumen de k6) | Peticiones totales, **% de errores** (debe ser ~0 %) y latencia p95 |

Al terminar la carga, el autoescalador quita réplicas (CPU < 25 % en 3 lecturas, con enfriamiento de 60 s).
Para cortar: **Ctrl + C** en la ventana 1. Si quedaron más de 2 réplicas:

```bash
docker compose up -d --scale app=2
```

### 5.3 (Opcional) Carga desde fuera de Google Cloud

Para que el tráfico pase por Internet, en **Cloud Shell** (no en la VM):

```bash
git clone https://github.com/Nva-15/Proyecto_Cloud.git && cd Proyecto_Cloud
```

```bash
docker run --rm -i -e BASE_URL=http://IP-EXTERNA -e USUARIOS=40 -e USUARIO=admin -e CLAVE='CLAVE-DEL-ADMIN' -v "$PWD/scripts/carga:/scripts:ro" grafana/k6:1.2.2 run /scripts/prueba.js
```

### 5.4 Alertas en Prometheus

Prometheus no se publica a Internet. Para mostrar las alertas desde la VM:

```bash
curl -s localhost:9090/api/v1/alerts | python3 -m json.tool | grep -E '"alertname"|"state"'
```

En Grafana también se ve el estado en los paneles **Réplicas sanas** y **MySQL primaria**.

### 5.5 (Opcional) Caída de la base de datos primaria (DRP)

```bash
docker compose stop db-primaria
```

Grafana: **MySQL primaria → CAÍDA**. Luego se promueve la réplica:

```bash
./scripts/promover-replica.sh
```

El sistema vuelve a funcionar en ~30 s sobre la réplica. **Al terminar la clase**, para dejarlo limpio
(borra los datos de prueba):

```bash
docker compose down -v && docker compose up -d
```

## 6. Guion rápido de la sustentación (~10 min)

**Antes de la clase (15 min antes):** Compute Engine → **Iniciar** la VM (si estaba detenida) → esperar 3 min →
`docker compose ps` → abrir la app y Grafana. Si la VM estuvo detenida, **la IP puede haber cambiado**: revísala.

| # | Qué hacer | Qué decir |
|---|---|---|
| 1 | Mostrar la VM en la consola de Google Cloud y la regla de firewall | IaaS: Compute Engine; solo puertos 80 y 3000 abiertos |
| 2 | `docker compose ps` en la terminal SSH | 15 contenedores, 6 redes aisladas, 2 réplicas sanas |
| 3 | Abrir `http://IP` y registrar una venta con comprobante por correo | La venta responde al instante; el correo va en segundo plano |
| 4 | Grafana: recorrer el tablero | CPU, memoria, almacenamiento, peticiones, logs (Loki) |
| 5 | `./scripts/demo-failover.sh` | Tolerancia a fallos: 300/300, 0 % de errores |
| 6 | Autoescalador + `prueba-carga.sh` | Elasticidad: 2 → 5 réplicas y regreso a 2 |
| 7 | (Opcional) Caída de la BD y `promover-replica.sh` | DRP: RTO ~30 s |
| 8 | Mostrar el repositorio (Dockerfile, compose, Terraform) | Infraestructura como código |

## 7. Ahorrar crédito

* **Detener** cuando no la uses (solo se cobra el disco, centavos al día). En Cloud Shell:

  ```bash
  gcloud compute instances stop panaderia --zone=southamerica-west1-a
  ```

* **Encender** (los contenedores arrancan solos):

  ```bash
  gcloud compute instances start panaderia --zone=southamerica-west1-a
  ```

* **Cambiar el tamaño** (con la VM detenida), por ejemplo a la más barata y de vuelta a la grande el día de la demo:

  ```bash
  gcloud compute instances set-machine-type panaderia --zone=southamerica-west1-a --machine-type=e2-standard-2
  ```

* **IP fija (opcional):** VPC → **Direcciones IP** → en la IP de `panaderia`, **Reservar** (así no cambia al
  detener/encender; tiene un costo pequeño por hora).
* **Al terminar el curso:** borrar la VM y la regla de firewall:

  ```bash
  gcloud compute instances delete panaderia --zone=southamerica-west1-a
  ```

  ```bash
  gcloud compute firewall-rules delete panaderia-permitir-web
  ```

## 8. Alternativa: HTTPS con Cloudflare

Si se quiere una URL **HTTPS** (por ejemplo para abrirla desde el celular sin advertencias), en la VM:

```bash
./scripts/publicar-tunel.sh
```

Muestra `https://….trycloudflare.com`. Para cerrarlo: `./scripts/publicar-tunel.sh detener`.

## Problemas frecuentes

| Síntoma | Solución |
|---|---|
| `Quota 'CPUS' exceeded` al crear la VM | La cuenta de prueba limita los vCPU por región: usa `--machine-type=e2-standard-2` |
| `permission denied ... docker.sock` | Cierra la ventana SSH y abre otra (el grupo `docker` aplica en la nueva sesión) |
| `http://IP` no carga | Falta la regla de firewall o la etiqueta `panaderia-web` en la VM (sección 2) |
| Grafana (`:3000`) no carga | Igual: la regla debe incluir `tcp:3000` |
| Error 500 con `--read-only option` en los logs | `docker compose exec db-primaria sh -c 'mysql -uroot -p"$MYSQL_ROOT_PASSWORD" -e "SET PERSIST super_read_only=OFF; SET PERSIST read_only=OFF;"'` |
| La demo de caída da `302` en vez de `200` | Las credenciales no coinciden: revisa `ADMIN_USERNAME`/`ADMIN_PASSWORD` en `~/Proyecto_Cloud/.env` |
| La VM va lenta durante la carga | Usa `e2-standard-4` o baja la carga: `USUARIOS=40 ./scripts/prueba-carga.sh` |
| Cambió la IP | Pasa al detener y encender la VM; revisa la nueva en la lista de instancias o reserva una IP fija |
