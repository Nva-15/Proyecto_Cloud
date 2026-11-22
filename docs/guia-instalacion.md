# Guía para probar el sistema (compañeros del equipo)

Desde cero: clonar, levantar con Docker, probar la caída de una réplica viéndola en Grafana y publicar
el sistema en Internet con Cloudflare. Pensada para **Windows + Docker Desktop**.

## 0. Requisitos (una sola vez)

| Programa | Para qué | Nota |
|---|---|---|
| **Git for Windows** | Clonar el repo y usar **Git Bash** | Los scripts `.sh` se ejecutan en Git Bash |
| **Docker Desktop** | Ejecutar los contenedores | Debe estar **abierto** (ballena en verde) antes de cada comando |
| RAM / disco | ~6 GB de RAM libres y ~10 GB de disco | Cerrar XAMPP (usa el puerto 80) |

## 1. Clonar el repositorio

Abrir **Git Bash** en la carpeta donde se quiera el proyecto:

```bash
git clone https://github.com/Nva-15/Proyecto_Cloud.git
cd Proyecto_Cloud
```

> Si pide usuario/contraseña, el repositorio es privado: pide que te agreguen como colaborador.

## 2. Configuración

```bash
cp .env.example .env
```

Funciona tal cual. Sin API keys: el asistente de IA queda deshabilitado y los correos llegan a Mailpit
(bandeja de prueba local). Si el puerto 80 está ocupado, en `.env` cambia `PUERTO_PUBLICO=8080`.

## 3. Descargar imágenes y levantar todo

```bash
docker compose up -d --build
```

La primera vez tarda **5–10 min**: descarga las imágenes (MySQL, Nginx, Prometheus, Grafana, Loki…)
y construye la imagen de la aplicación. Revisar el estado:

```bash
docker compose ps
```

Esperar a que `app`, `db-primaria`, `db-replica` y `balanceador` digan **healthy** (1–2 min más).

| Servicio | URL | Usuario |
|---|---|---|
| Aplicación | http://localhost | `admin` / `Admin123!` |
| Grafana | http://localhost:3000 | `admin` / `Grafana123!` |
| Mailpit (correos de prueba) | http://localhost:8025 | — |
| Prometheus | http://localhost:9090 | — |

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
| `bad interpreter` o `\r` al ejecutar un `.sh` | `git config --global core.autocrlf false`, borrar la carpeta y clonar de nuevo |
| Un contenedor queda `unhealthy` | `docker compose logs app --tail 50` y `docker compose restart app` |
| La PC se pone lenta | Docker Desktop → Settings → Resources: asignar al menos 6 GB de RAM |
| Grafana sin datos | Esperar 1 min tras levantar; revisar http://localhost:9090/targets |

> **No subir el archivo `.env` a GitHub** ni compartir API keys por chat.
