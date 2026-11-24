# Guía para probar el sistema (compañeros del equipo)

Desde cero: clonar, levantar con Docker, probar la caída de una réplica viéndola en Grafana y publicar
el sistema en Internet con Cloudflare. Pensada para **Windows + Docker Desktop**.

## 0. Requisitos (una sola vez)

Solo se instalan **dos programas**. MySQL, Grafana, Prometheus, Nginx, Java, etc. **no se instalan**:
Docker los descarga como imágenes en el paso 3 y los ejecuta en contenedores.

| Programa | Descarga | Nota |
|---|---|---|
| **Git for Windows** | https://git-scm.com/download/win | Instalar con las opciones por defecto; incluye **Git Bash** (ahí se ejecutan los scripts `.sh`) |
| **Docker Desktop** | https://www.docker.com/products/docker-desktop/ | Al instalar, dejar marcado **Use WSL 2**. Reiniciar la PC si lo pide. Debe estar **abierto** (ballena en verde) antes de cada comando |
| RAM / disco | — | ~6 GB de RAM libres y ~10 GB de disco. Cerrar XAMPP (usa los puertos 80 y 3306) |

Comprobar en Git Bash que ambos están instalados:

```bash
git --version
docker --version
docker compose version
```

> No hace falta instalar MySQL, XAMPP, Workbench, Java, Maven, Grafana ni Prometheus.

## 1. Clonar el repositorio

Abrir **Git Bash** en la carpeta donde se quiera el proyecto:

```bash
git clone https://github.com/Nva-15/Proyecto_Cloud.git
cd Proyecto_Cloud
```

> Si pide usuario/contraseña, el repositorio es privado: pide que te agreguen como colaborador.

## ⚡ Forma rápida: `panaderia.cmd` (un solo clic)

En la carpeta del proyecto, **doble clic en `panaderia.cmd`**. Se abre un menú que hace todo lo de esta guía:

| Opción | Qué hace |
|---|---|
| **1** Levantar el sistema | Crea el `.env` si falta, descarga las imágenes, construye la app, levanta todo, **espera a que esté listo**, revisa las bases de datos y muestra las direcciones |
| **2** Levantar con acceso para Workbench | Lo mismo, y además publica MySQL en `127.0.0.1:3307` (primaria) y `3308` (réplica) |
| **3** Publicar con Cloudflare | Abre el túnel y muestra la URL `https://….trycloudflare.com` (también la copia al portapapeles) |
| **4** Estado | Lista los contenedores, revisa la primaria y la réplica y muestra las direcciones |
| **5** Demo de caída | Abre Grafana y ejecuta la prueba de caída de una réplica (necesita Git Bash) |
| **6** Reparar base de datos | Quita el modo solo lectura de la primaria y, si la réplica está detenida, la reconstruye (pide confirmación) |
| **7** Apagar | Detiene todo y conserva los datos |

Cada vez que levanta el sistema, si encuentra la primaria en **solo lectura** (el error 500 de "read-only"),
lo corrige solo. También se puede usar sin menú desde PowerShell:

```bash
.\panaderia.cmd levantar
```

(Acciones: `levantar`, `workbench`, `tunel`, `estado`, `demo`, `reparar`, `apagar`.) Los pasos 2 a 6 de esta
guía explican lo mismo comando por comando.

## 2. Configuración

```bash
cp .env.example .env
```

Funciona tal cual. Sin API keys: el asistente de IA queda deshabilitado y los correos llegan a Mailpit
(bandeja de prueba local). Si el puerto 80 está ocupado, en `.env` cambia `PUERTO_PUBLICO=8080`.

## 3. Descargar las imágenes y levantar todo

### 3.1 Descargar las imágenes (~2–3 GB, una sola vez)

```bash
docker compose pull --ignore-buildable
```

Descarga todos los servicios que el sistema necesita:

| Imagen | Servicio |
|---|---|
| `mysql:8.4` | Base de datos **primaria**, **réplica** y respaldos |
| `nginx:1.29-alpine` | Balanceador de carga (punto de entrada en el puerto 80) |
| `prom/prometheus` | **Prometheus**: métricas y alertas |
| `grafana/grafana` | **Grafana**: tablero de monitoreo |
| `grafana/loki`, `grafana/alloy` | Logs centralizados |
| `gcr.io/cadvisor/cadvisor`, `prom/mysqld-exporter`, `nginx/nginx-prometheus-exporter` | Métricas de contenedores, MySQL y Nginx |
| `axllent/mailpit` | Bandeja de correos de prueba |
| `cloudflare/cloudflared` | Túnel de Cloudflare (se descarga al publicar, paso 5) |

> La imagen de la aplicación (`panaderia-los-andes`) no se descarga: se construye en el paso siguiente.
> Si tu Docker es antiguo y no reconoce `--ignore-buildable`, usa `docker compose pull` y el aviso
> `pull access denied` de `panaderia-los-andes` es normal.

### 3.2 Construir la aplicación y levantar todo

```bash
docker compose up -d --build
```

Construye la imagen de la aplicación (descarga Java 21 y Maven dentro de Docker y compila el código, 3–5 min)
y levanta todos los contenedores. La base de datos se crea sola con sus tablas y el usuario `admin`.

### 3.3 Verificar que todo esté corriendo

```bash
docker compose ps
```

Esperar 1–2 min a que todos digan **running** y los principales **(healthy)**: `app` (2 réplicas),
`balanceador`, `db-primaria`, `db-replica`, `prometheus`, `grafana`, `loki`, `alloy`, `mailpit`,
`respaldo`, `cadvisor`, `mysqld-exporter`, `nginx-exporter`. En Docker Desktop → **Containers** se ve el
grupo `panaderia-cloud` con todos en verde.

Luego abrir cada servicio en el navegador:

| Servicio | URL | Usuario |
|---|---|---|
| Aplicación | http://localhost | `admin` / `Admin123!` |
| Grafana | http://localhost:3000 | `admin` / `Grafana123!` |
| Mailpit (correos de prueba) | http://localhost:8025 | — |
| Prometheus | http://localhost:9090 | — |

Comprobaciones rápidas:

* **Aplicación:** iniciar sesión y registrar una venta de prueba.
* **Prometheus:** http://localhost:9090/targets → todos los destinos en **UP** (las 2 réplicas, MySQL, Nginx…).
* **Grafana:** Dashboards → **Panadería Los Andes · Infraestructura Cloud**: los paneles muestran datos
  (Grafana ya viene configurado, no hay que crear nada).
* **MySQL (opcional, con Workbench):** la base de datos está dentro de Docker. Para verla desde Workbench:

  ```bash
  docker compose -f docker-compose.yml -f docker-compose.admin.yml up -d
  ```

  Conexión en Workbench: host `127.0.0.1`, puerto **3307** (primaria) o **3308** (réplica), usuario `root`,
  contraseña = `MYSQL_ROOT_PASSWORD` del `.env` (`root_cambiar`). Para cerrar ese acceso: `docker compose up -d`.

  > Ojo: cada vez que se levanta con `docker compose up -d` **a secas**, el acceso de Workbench se cierra.
  > Para dejarlo siempre abierto en tu PC agrega al `.env` la línea
  > `COMPOSE_FILE=docker-compose.yml;docker-compose.admin.yml` (en Windows el separador es `;`).
  > Solo escucha en `127.0.0.1`: nadie de fuera de tu PC puede conectarse.

## 4. Prueba de caída de una réplica (se ve en Grafana)

1. Abrir Grafana → **Dashboards → Panadería Los Andes · Infraestructura Cloud**.
   Arriba a la derecha: rango **Last 15 minutes** y actualización **5s**.
2. En Git Bash:

   ```bash
   ./scripts/demo-failover.sh
   ```

   El script inicia sesión, envía 300 peticiones, **apaga de golpe una réplica** a los 2 s y al final la
   vuelve a encender.
3. Qué mirar:
   * En la terminal: `200` en todas las peticiones (0 errores) y qué réplica atendió cada una.
   * En Grafana: **Réplicas sanas** baja de 2 a 1 y vuelve a 2; **Peticiones por réplica**: una línea cae y
     la otra recibe todo; **Errores 5xx** se queda en 0.

Con más réplicas: `docker compose up -d --scale app=3`. Si cambiaste el puerto:
`URL=http://localhost:8080 ./scripts/demo-failover.sh`.

### Opcional: caída de la base de datos primaria (usa la réplica)

```bash
docker compose stop db-primaria       # en Prometheus/Grafana aparece la alerta BaseDeDatosCaida
./scripts/promover-replica.sh         # la réplica pasa a ser primaria y la app se reconecta a ella
```

Probar login y una venta. Para volver al estado inicial (**borra los datos de prueba**):
`docker compose down -v` y `docker compose up -d`.

### Opcional: respaldos

```bash
./scripts/respaldo-ahora.sh          # respaldo inmediato
./scripts/restaurar-respaldo.sh      # restaura el último respaldo en la primaria
```

## 5. Publicar en Internet con Cloudflare (HTTPS, gratis)

Con el sistema levantado:

```bash
./scripts/publicar-tunel.sh
```

Muestra una URL `https://xxxx.trycloudflare.com` que se puede abrir desde cualquier celular. La URL
cambia cada vez que se inicia el túnel y deja de funcionar si se apaga la PC o Docker. Para cerrarlo:

```bash
./scripts/publicar-tunel.sh detener
```

## 6. Apagar

```bash
docker compose --profile tunel stop     # apaga todo, conserva los datos
docker compose up -d                    # volver a encender (ya no construye)
docker compose down                     # elimina contenedores, conserva datos
docker compose down -v                  # elimina también los datos (empezar de cero)
```

Para bajar cambios nuevos del repo: `git pull` y `docker compose up -d --build`.

## Problemas frecuentes

| Síntoma | Solución |
|---|---|
| `error during connect` / `cannot find the file specified` | Docker Desktop no está abierto |
| `port is already allocated` (puerto 80) | Cerrar XAMPP/IIS o usar `PUERTO_PUBLICO=8080` en `.env` |
| `docker compose pull` corta con `EOF` / `TLS handshake timeout` | Problema de red: volver a ejecutar el mismo comando (continúa donde quedó) |
| `WSL 2 installation is incomplete` | Ejecutar `wsl --update` en PowerShell como administrador y reiniciar |
| Error 500 en todas las páginas y en los logs `The MySQL server is running with the --read-only option` | La primaria quedó en solo lectura (suele pasar después de probar el failover de la base de datos). `panaderia.cmd` → opción **6**, o: `docker compose exec db-primaria mysql -uroot -proot_cambiar -e "SET PERSIST super_read_only = OFF; SET PERSIST read_only = OFF;"` |
| Réplica detenida (`Replica_IO_Running: No`) o "Retraso de réplica" sin datos en Grafana | `panaderia.cmd` → opción **6** (reconstruye la réplica copiando desde la primaria) |
| MySQL Workbench no conecta a `127.0.0.1:3307` | Se levantó sin el acceso de administración: `panaderia.cmd` → opción **2** |
| `bad interpreter` o `\r` al ejecutar un `.sh` | `git config --global core.autocrlf false`, borrar la carpeta y clonar de nuevo |
| Un contenedor queda `unhealthy` | `docker compose logs app --tail 50` y `docker compose restart app` |
| La PC se pone lenta | Docker Desktop → Settings → Resources: asignar al menos 6 GB de RAM |
| Grafana sin datos | Esperar 1 min tras levantar; revisar http://localhost:9090/targets |

> **No subir el archivo `.env` a GitHub** ni compartir API keys por chat.
