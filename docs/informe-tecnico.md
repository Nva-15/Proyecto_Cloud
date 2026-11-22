<!-- encabezado-md -->
# Informe Técnico – Proyecto Final de Servicios Cloud

**Migración a una arquitectura cloud altamente disponible del Sistema de Gestión Panadería Los Andes**

| | |
|---|---|
| **Curso** | Servicios Cloud (100000S91T) – Sección 43639 |
| **Docente** | Victor Kenky Rodriguez Lopez |
| **Alumno** | Neiser Vazquez Alarcon |
| **Repositorio (IaC)** | https://github.com/Nva-15/Proyecto_Cloud |

> Versión en Word/PDF con la plantilla de la UTP: `docs/informe-tecnico.docx` y `docs/informe-tecnico.pdf`.
<!-- fin-encabezado-md -->

# Introducción

El proyecto toma el **Sistema de Gestión de la Panadería Pastelería Los Andes**, desarrollado previamente por
el equipo, y lo migra a una arquitectura **contenedorizada, orquestada, monitoreada, escalable y tolerante a
fallos**, siguiendo las tres fases de la guía del curso.

**Entorno de ejecución.** Todo el sistema se ejecuta en un **entorno cloud simulado**: Docker Compose levanta
15 contenedores en 6 redes virtuales aisladas (balanceador, réplicas de la aplicación, base de datos primaria
y réplica, respaldos y monitoreo) en la PC del equipo. Para acceder desde Internet se usa un **túnel de
Cloudflare**, que publica el balanceador con una URL pública **HTTPS** sin abrir puertos en el router.
**No hay recursos desplegados en un proveedor cloud.** La arquitectura en **Google Cloud** (Kubernetes +
Terraform) queda documentada y validada como **alternativa posterior para el despliegue a producción**.

# Fase 1: Análisis, Virtualización y Almacenamiento

## 1.1 Descripción del sistema base

**Objetivo del negocio.** La panadería necesita registrar sus ventas en mostrador, controlar el stock de sus
productos terminados (panes, tortas y pasteles), gestionar clientes y usuarios, y obtener reportes de ventas
e inventario para decidir cuánto producir cada día.

**Componentes principales**

| Módulo | Función |
|---|---|
| Ventas | Registro de ventas con cliente, descuento automático de stock y comprobante opcional por correo |
| Productos e inventario | Alta, búsqueda, edición de stock, activar/desactivar, alertas de stock bajo |
| Clientes | Registro con DNI, teléfono y correo |
| Reportes | Inventario (PDF y Excel) y ventas por fecha, categoría y usuario (CSV) |
| Usuarios y seguridad | Roles `ADMIN` (administrador) y `VENDEDOR` (cajero), contraseñas BCrypt, Spring Security |
| Asistente de IA "Pandito" | Botón flotante en todas las pantallas; responde sobre ventas e inventario con datos reales (Groq o Gemini) |
| Notificaciones | Pantalla del administrador con el estado de cada comprobante enviado por correo y opción de reenvío |

El menú y la información cambian según el rol. El **administrador** ve las ventas del día en soles, el gráfico de
los últimos 7 días, los reportes y la réplica que atendió la petición; el **vendedor** solo ve lo necesario
para vender.

![Inicio del administrador: ventas del día, gráfico semanal y la tarjeta "Instancia que atiende" (réplica detrás del balanceador)](img/app-inicio-admin.png)

![Inicio del vendedor (cajero): menú reducido, sin reportes ni administración](img/app-inicio-vendedor.png)

**Arquitectura inicial (diagnóstico).** Monolito en capas con Spring Boot 4.1 / Java 21:
`controllers → services → repositorios (Spring Data JPA) → MySQL`, vistas Thymeleaf + Bootstrap.
Funcionaba como **una sola instancia** con una sola base de datos.

| Problema del sistema previo | Consecuencia | Solución en este proyecto |
|---|---|---|
| Una sola instancia de la aplicación | Punto único de falla: si cae, cae todo | 2 a 5 réplicas detrás de un balanceador |
| Sesión HTTP en memoria del servidor | No se puede escalar horizontalmente (el usuario pierde su sesión) | Sesión externalizada en MySQL (Spring Session JDBC) |
| Una sola base de datos, sin réplica | Pérdida de datos ante una falla | Réplica MySQL con GTID + respaldos automáticos |
| Sin métricas ni logs centralizados | Los fallos se detectan cuando el usuario reclama | Prometheus + Grafana + Loki + alertas |
| APIs externas (IA, correo) sin protección | Un proveedor lento bloquea la venta o los hilos del servidor | Circuit Breaker y envío de correos en segundo plano |

**Depuración del alcance.** Se retiraron módulos de otro curso que la rúbrica no pide y que agregaban
dependencias externas: IoT/sensores (ESP32, MQTT), automatizaciones (Make + Telegram), catálogo AR y
recorrido VR. Se mantuvieron las funciones del negocio y el asistente de IA.

## 1.2 Análisis de requerimientos cloud

**Supuestos de carga:** 1 local, 3 vendedores y 1 administrador, horario de 6:00 a 21:00, unas 400 ventas al
día y picos de 20 a 30 usuarios concurrentes en campañas (Navidad, Día de la Madre).

**Mediciones reales** en el entorno simulado (`docker stats`, Prometheus y prueba de carga con k6 de 60 usuarios virtuales):

| Componente | CPU en reposo | CPU con carga | RAM en reposo | RAM con carga |
|---|---|---|---|---|
| Réplica de la app (Spring Boot) | < 1 % | 50–90 % de 1 vCPU | ~305 MiB | ~250–375 MiB |
| MySQL primaria | < 1 % | ~30 % | ~450 MiB | ~530 MiB |
| MySQL réplica | < 1 % | ~14 % | ~475 MiB | ~500 MiB |
| Balanceador Nginx | 0 % | ~3 % | ~7 MiB | ~9 MiB |
| Monitoreo (Prometheus, Grafana, Loki, Alloy, exportadores) | ~3 % | ~5 % | ~210 MiB | ~250 MiB |

**Requerimientos resultantes**

| Recurso | Requerimiento | Justificación |
|---|---|---|
| Cómputo | 0,25 vCPU garantizado y 1 vCPU máximo por réplica; mínimo 2 réplicas, máximo 5 | Una réplica sostiene ~40 peticiones/s antes de llegar al 70 % de CPU |
| Memoria RAM | 384 MiB garantizados y 768 MiB de límite por réplica (heap = 75 %) | Consumo medido de 250–375 MiB más margen para reportes PDF/Excel |
| Base de datos | 2 vCPU / 4 GB de RAM | MySQL usa ~0,5 GB; el resto es memoria de caché para crecer |
| Almacenamiento | 20 GB SSD con crecimiento automático | Datos actuales < 50 MB; crecimiento estimado ~200 MB/año |
| Respaldos | Respaldo cada hora, 7 días de retención + binlogs | Recuperar datos borrados o corruptos |
| Tráfico de red | ~2–3 GB/mes de salida | 400 ventas/día × ~25 páginas × ~15 KB + recursos estáticos en caché |
| Correo transaccional | Hasta ~400 comprobantes/día | Plan gratuito de Brevo: 300/día, suficiente porque no todos los clientes lo piden |
| Disponibilidad objetivo | 99,5 % mensual (≈ 3,6 h de caída máxima) | Horario comercial crítico; sin réplicas no se alcanza |

## 1.3 Estrategia de virtualización y almacenamiento

**Niveles de virtualización usados**

1. **Virtualización a nivel de sistema operativo (contenedores):** cada servicio corre en un contenedor Docker
   aislado con *namespaces* y *cgroups* (límites de CPU y RAM). Arranca en segundos y es idéntico en
   cualquier PC, en el CI y en la nube.
2. **Virtualización de red:** 6 redes Docker *bridge* con su propio rango de IP; cuatro de ellas son privadas
   (sin salida a Internet), igual que las subredes privadas de una VPC.
3. **Virtualización de hardware:** Docker Desktop ejecuta los contenedores dentro de una máquina virtual Linux
   (WSL 2 / Hyper-V), equivalente a la VM de un proveedor IaaS.

**Modelo de despliegue**

| Alternativa | Ventajas | Desventajas | Decisión |
|---|---|---|---|
| IaaS (VM + Docker Compose) | Control total y bajo costo | El equipo administra SO, parches y respaldos | **Implementado** en el entorno simulado: la PC hace el papel de la VM |
| PaaS puro (App Engine, Cloud Run, Render) | Cero administración | Poco control de red; no permite demostrar redes ni orquestación | Descartado |
| **Híbrido: contenedores orquestados (GKE) + base de datos administrada (Cloud SQL)** | Autoescalado, autorrecuperación; la BD la administra el proveedor con alta disponibilidad | Mayor complejidad y costo | **Alternativa posterior para producción** (Kubernetes y Terraform listos en el repositorio) |

El modelo implementado es **IaaS con contenedores**: la misma arquitectura que correría en una VM cloud
(balanceador, réplicas, BD replicada, redes privadas y monitoreo) se ejecuta en el entorno simulado y se
publica en Internet con el **túnel de Cloudflare** (URL HTTPS). Para producción se propone el modelo
**híbrido** en Google Cloud: la aplicación en GKE (el equipo controla la orquestación) y los datos en Cloud SQL
(el proveedor se encarga de la alta disponibilidad, parches y respaldos).

**Almacenamiento**

| Opción | Tipo | ¿Encaja? | Justificación |
|---|---|---|---|
| **MySQL** (implementado) / Cloud SQL (producción) | Relacional SQL | **Sí — base principal** | Ventas, detalle y stock requieren transacciones **ACID** (una venta descuenta stock de varios productos a la vez) y *joins* para los reportes. El sistema ya usa MySQL + JPA |
| Cloud Spanner | Relacional distribuido global | No | Pensado para escala global; costo muy superior para una sola panadería |
| Datastore / Firestore | NoSQL documental | No | Sin *joins* ni transacciones complejas para los reportes; obligaría a reescribir la capa de datos |
| **Volúmenes Docker** (implementado) / Cloud Storage (producción) | Bloques / objetos | **Sí — complementario** | Datos de MySQL, respaldos, métricas y logs persisten aunque se borren los contenedores |

La base de datos guarda también las **sesiones** de los usuarios (Spring Session) y la **bandeja de salida**
de los correos, de modo que las réplicas de la aplicación no guardan nada propio.

**Costo estimado de la alternativa de producción en Google Cloud** (región `southamerica-west1`, precios de lista
aproximados; el entorno simulado actual no tiene costo):

| Recurso | Configuración | USD/mes aprox. |
|---|---|---|
| GKE regional | Gestión del clúster | ~73 (parcialmente cubierto por el crédito gratuito) |
| Nodos | 3 × e2-standard-2 (1 por zona) | ~150–180 |
| Cloud SQL HA | 2 vCPU, 4 GB, 20 GB SSD | ~180–220 |
| Balanceador, Cloud Armor, NAT, Storage | | ~40–60 |
| **Opción económica** | 1 VM e2-standard-4 con Docker Compose | **~120–140** |

# Fase 2: Contenedorización, Orquestación, Infraestructura y Monitoreo

## 2.1 Contenedorización

**Dockerfile de la aplicación** (multi-etapa):

```dockerfile
FROM maven:3.9-eclipse-temurin-21 AS build
COPY pom.xml .
RUN --mount=type=cache,target=/root/.m2 mvn -B -q dependency:go-offline
COPY src ./src
RUN --mount=type=cache,target=/root/.m2 mvn -B -q package -DskipTests \
 && java -Djarmode=tools -jar app.jar extract --layers --destination extraido

FROM eclipse-temurin:21-jre-alpine AS runtime
RUN addgroup -S -g 10001 panaderia && adduser -S -u 10001 -G panaderia panaderia
COPY --from=build /build/extraido/dependencies/ ./
COPY --from=build /build/extraido/application/ ./
USER 10001:10001
HEALTHCHECK CMD wget -qO- "http://127.0.0.1:${PORT}/actuator/health/liveness" || exit 1
ENTRYPOINT ["sh", "-c", "exec java $JAVA_OPTS -jar app.jar"]
```

| Optimización | Efecto |
|---|---|
| Etapa `build` (Maven + JDK) separada de `runtime` (solo JRE Alpine) | La imagen final no lleva JDK, Maven ni código fuente: **184 MB** comprimida |
| `COPY pom.xml` + `dependency:go-offline` antes de `COPY src` | Las dependencias quedan en caché: un cambio de código no las vuelve a descargar |
| Jar separado en **capas** | Al cambiar el código solo cambia la capa `application` (~9 MB), no los ~100 MB de dependencias |
| Usuario sin privilegios `10001` | Si se compromete la app, el atacante no es root |
| `-XX:MaxRAMPercentage=75` | La JVM respeta el límite de memoria del contenedor |
| `HEALTHCHECK` | Docker detecta contenedores colgados |
| `exec java` | Java recibe la señal de apagado y termina ordenadamente |
| `.dockerignore` | El contexto de construcción solo incluye `pom.xml` y `src/` |

Los demás servicios usan **imágenes oficiales con versión fija** (no `latest`): `mysql:8.4`, `nginx:1.29-alpine`,
`prom/prometheus:v3.5.0`, `grafana/grafana:12.1.1`, `grafana/loki:3.5.3`, `grafana/alloy:v1.10.2`,
`axllent/mailpit:v1.32.0`, `cloudflare/cloudflared:2026.10.7`, entre otras.

**Cambios en la aplicación para que funcione en la nube**

| Cambio | Para qué |
|---|---|
| Spring Boot Actuator + Micrometer Prometheus | Sondas de salud (`liveness`/`readiness`) y métricas |
| Spring Session JDBC | Réplicas **sin estado**: la sesión vive en MySQL |
| Resilience4j (Circuit Breaker) | Aislar las fallas del proveedor externo de IA |
| Bloqueo distribuido `GET_LOCK` de MySQL | Que varias réplicas arrancando a la vez no dupliquen el administrador inicial |
| Bandeja de salida + trabajador en segundo plano | Enviar los comprobantes por correo sin retrasar la venta |
| `server.shutdown=graceful` | Terminar las peticiones en curso al quitar una réplica |
| Configuración por variables de entorno | La misma imagen sirve para cualquier entorno |

## 2.2 Orquestación multi-contenedor

**Docker Compose** ([`docker-compose.yml`](../docker-compose.yml)) levanta todo el sistema con un solo comando
(`docker compose up -d --build`):

| Servicio | Imagen | Réplicas | Rol |
|---|---|---|---|
| `balanceador` | nginx:1.29-alpine | 1 | Único punto de entrada, balanceo `least_conn`, *failover* y *throttling* |
| `app` | panaderia-los-andes:1.0 | 2 (escalable a 5) | Aplicación sin estado |
| `db-primaria` | mysql:8.4 | 1 | Escrituras, binlog con GTID |
| `db-replica` | mysql:8.4 | 1 | Réplica de solo lectura (`super_read_only`) |
| `respaldo` | mysql:8.4 | 1 | Respaldo (`mysqldump`) cada hora desde la réplica |
| `prometheus` | prom/prometheus | 1 | Base de datos de series temporales y alertas |
| `grafana` | grafana/grafana | 1 | Tablero de monitoreo (provisionado como código) |
| `loki` + `alloy` | grafana/loki, grafana/alloy | 1 + 1 | Logs centralizados de todos los contenedores |
| `cadvisor`, `mysqld-exporter`, `nginx-exporter` | | 1 c/u | Métricas de contenedores, MySQL y Nginx |
| `mailpit` | axllent/mailpit | 1 | Bandeja de correo de prueba (cuando no se usa Brevo) |
| `tunel` (opcional) | cloudflare/cloudflared | 1 | Publica el sistema en Internet con HTTPS |

Extracto del servicio de la aplicación:

```yaml
app:
  build: .
  image: ${IMAGEN_APP:-panaderia-los-andes:1.0}
  restart: unless-stopped
  environment:
    DB_URL: jdbc:mysql://db-primaria:3306/${MYSQL_DATABASE:-panaderia_los_andes}?...
    JAVA_OPTS: -XX:MaxRAMPercentage=75 -XX:+ExitOnOutOfMemoryError
  networks: [red-app, red-datos, red-monitoreo, red-salida]
  depends_on:
    db-primaria:
      condition: service_healthy
  healthcheck:            # readiness: solo recibe tráfico cuando la app y la BD están listas
    test: ["CMD-SHELL", "wget -qO- http://127.0.0.1:8081/actuator/health/readiness | grep -q UP"]
    interval: 10s
  stop_grace_period: 30s  # apagado ordenado
  deploy:
    replicas: ${APP_REPLICAS:-2}
    resources:
      limits: { cpus: "1.0", memory: 768M }
      reservations: { cpus: "0.25", memory: 384M }
```

Mecanismos de orquestación usados: arranque ordenado con `depends_on` + `condition: service_healthy`,
`healthcheck` en cada servicio crítico, autorrecuperación con `restart: unless-stopped`, réplicas y cuotas de
CPU/RAM con `deploy`, apagado ordenado con `stop_grace_period` y rotación de logs.

**Kubernetes (preparado para producción).** El repositorio incluye manifiestos en [`k8s/`](../k8s) con los mismos
conceptos: **Deployment** de 2 réplicas con sondas y `RollingUpdate`, **Service**, **HorizontalPodAutoscaler**
(2–6 pods), PodDisruptionBudget, Ingress, NetworkPolicy y un CronJob de respaldo. Se validan automáticamente
en GitHub Actions (`kustomize` + `kubeconform`), pero **no están desplegados**: forman parte de la alternativa de
producción en Google Cloud.

## 2.3 Topología de red y seguridad

```mermaid
flowchart TB
  U((Usuarios en Internet)) -->|HTTPS| CF[Red de Cloudflare]
  CF -->|túnel saliente| T
  L((Red local)) -->|HTTP :80| LB
  subgraph PUB["red-publica 10.10.1.0/24 · DMZ"]
    T[contenedor tunel] --> LB[Nginx balanceador]
  end
  subgraph APP["red-app 10.10.2.0/24 · privada"]
    A1[app réplica 1]
    A2[app réplica 2]
    MP[Mailpit]
  end
  subgraph DAT["red-datos 10.10.3.0/24 · privada"]
    P[(MySQL primaria)] -. replicación GTID .-> R[(MySQL réplica)] --> B[respaldo]
  end
  subgraph MON["red-monitoreo 10.10.4.0/24 · privada"]
    PR[Prometheus] --> G[Grafana]
    LK[Loki] --> G
  end
  subgraph GES["red-gestion 10.10.5.0/24 · solo 127.0.0.1"]
    ADM((Administrador))
  end
  LB --> A1 & A2
  A1 & A2 --> P
  A1 & A2 -.-> MP
  PR -. métricas .-> APP
  PR -. métricas .-> DAT
  ADM --> MON
```

| Red | Rango | Privada (`internal`) | Quién está | Equivalente en la nube |
|---|---|---|---|---|
| `red-publica` | 10.10.1.0/24 | No | Balanceador y túnel | Subred pública con el balanceador |
| `red-app` | 10.10.2.0/24 | **Sí** | Balanceador, réplicas, Mailpit | Subred privada de la aplicación |
| `red-datos` | 10.10.3.0/24 | **Sí** | App, MySQL, respaldo, exportador | Subred privada de datos |
| `red-monitoreo` | 10.10.4.0/24 | **Sí** | Prometheus, Loki, Grafana, exportadores, app | Subred privada de monitoreo |
| `red-gestion` | 10.10.5.0/24 | No (solo `127.0.0.1`) | Grafana, Prometheus, Mailpit | Bastión de administración |
| `red-salida` | 10.10.6.0/24 | No (sin puertos de entrada) | App | NAT de salida |

Una red `internal: true` **no tiene ruta a Internet** y no puede publicar puertos: es el equivalente a una subred
privada con la regla "denegar todo".

**Reglas de acceso (firewall)**

| Origen | Destino | Permitido | Cómo se aplica |
|---|---|---|---|
| Internet | Balanceador | Sí, solo HTTPS por el túnel de Cloudflare | El túnel es una conexión **saliente**: no se abre ningún puerto en el router |
| Red local | Balanceador :80 | Sí | Único puerto publicado del sistema |
| Internet / red local | App, MySQL, Prometheus | **No** | Están en redes privadas sin puertos publicados |
| Cualquiera | `/actuator` (métricas y salud) | **No** (responde 404) | Nginx lo bloquea; solo Prometheus lo lee por la red de monitoreo |
| Administrador | Grafana :3000, Prometheus :9090, Mailpit :8025 | Sí, solo desde la misma PC | Publicados en `127.0.0.1` |
| Administrador | MySQL :3307 / :3308 | Solo cuando se activa | `docker-compose.admin.yml` publica en `127.0.0.1` para MySQL Workbench |
| App | Internet (APIs de IA y Brevo) | Sí, solo salida | `red-salida` |

**Otras medidas de seguridad:** contraseñas y API keys en el archivo `.env` (nunca en el repositorio); usuarios
de MySQL con mínimo privilegio (`replicador`, `exporter`, `respaldo`); contenedores sin root; cabeceras de
seguridad en Nginx; límite de **10 intentos por minuto en `/login`** contra fuerza bruta. Nginx solo acepta la IP
real del cliente (`CF-Connecting-IP`) cuando viene de la IP fija del contenedor del túnel, así nadie puede
falsificarla para saltarse el límite.

**Publicación con el túnel de Cloudflare** (`scripts/publicar-tunel.sh`):

```
Usuario ──HTTPS──► red de Cloudflare ──túnel saliente──► contenedor "tunel" (10.10.1.250)
                                                          └─► Nginx (balanceador) ─► réplicas de la app
```

El usuario recibe **HTTPS** aunque la aplicación interna use HTTP (el cifrado termina en el borde de Cloudflare).
La URL `https://….trycloudflare.com` es temporal y depende de que la PC esté encendida; en producción se usaría
un dominio propio y el balanceador del proveedor cloud.

## 2.4 Monitoreo y métricas

| Herramienta | Qué mide | Tipo |
|---|---|---|
| **Prometheus** | Métricas de la app, MySQL, Nginx y contenedores cada 10 s, retención 15 días | **Base de datos de series temporales** |
| Micrometer / Actuator | CPU del proceso, memoria JVM, peticiones HTTP, latencia, conexiones a MySQL, Circuit Breaker, correos | Instrumentación de la app |
| mysqld-exporter | Conexiones, consultas por segundo, **tamaño de las tablas (almacenamiento)**, retraso de la réplica | Exportador |
| nginx-exporter | Conexiones y peticiones del balanceador | Exportador |
| cAdvisor | CPU, memoria, red y disco por contenedor | Exportador |
| **Loki + Alloy** | **Logs** de todos los contenedores (la app y el balanceador en JSON) | Logs centralizados |
| **Grafana** | Tablero "Panadería Los Andes · Infraestructura Cloud", provisionado como código | Visualización |

El tablero muestra: réplicas sanas, peticiones por segundo, errores 5xx, latencia, estado de MySQL, retraso de la
réplica, **CPU y memoria de cada réplica**, peticiones por réplica (balanceo), conexiones a MySQL, estado del Circuit
Breaker, **almacenamiento de la base de datos**, consultas por segundo, comprobantes por correo y logs.

![Tablero de Grafana en operación normal: 2 réplicas sanas, 0 % de errores, MySQL en línea y retraso de réplica 0 s](img/grafana-2-replicas.png)

![Prometheus descubre automáticamente todas las réplicas y exportadores](img/prometheus-targets.png)

**Alertas** ([`monitoreo/prometheus/alertas.yml`](../monitoreo/prometheus/alertas.yml), 13 reglas):

| Grupo | Alertas |
|---|---|
| Disponibilidad | `ReplicaCaida`, `MenosDeDosReplicas`, `BaseDeDatosCaida`, `ReplicacionDetenida`, `RetrasoDeReplicacion` |
| Rendimiento | `CpuAltaEnLaAplicacion`, `MemoriaHeapAlta`, `ErroresHttp5xx`, `LatenciaAlta`, `CircuitoIAAbierto`, `PoolDeConexionesSaturado` |
| Correos | `CorreosConProblemas`, `BandejaDeSalidaAcumulada` |

## 2.5 Escalabilidad y elasticidad

| Tipo | Cómo se aplica |
|---|---|
| **Horizontal (aplicación)** | `docker compose up -d --scale app=N` y el autoescalador `scripts/autoescalar.sh` (2 a 5 réplicas). Nginx detecta las réplicas nuevas por DNS en ≤ 5 s sin reiniciarse |
| **Vertical** | Límites de `cpus` y `memory` por servicio en el compose (se suben o bajan sin cambiar código) |
| **Lectura** | Réplica de MySQL para respaldos y consultas de solo lectura |
| **Producción (alternativa)** | HorizontalPodAutoscaler de Kubernetes (2–6 pods) y autoescalado de nodos |

**Política de escalado** (`scripts/autoescalar.sh`, misma regla que el HPA de Kubernetes):

* Agregar una réplica si la CPU promedio supera el **70 %** (máximo 5).
* Quitar una réplica si la CPU queda bajo el **25 %** en 3 lecturas seguidas.
* **Enfriamiento** después de cada cambio para evitar oscilaciones.
* Nunca menos de **2 réplicas**: siempre se tolera la caída de una.

**Estrategias de *scheduling*:** reservas (`reservations`) para garantizar CPU y RAM mínimas a cada réplica,
límites (`limits`) para que un contenedor no afecte a los demás, y apagado ordenado para quitar réplicas sin
cortar peticiones. En Kubernetes se añaden `requests/limits`, `topologySpreadConstraints` (repartir réplicas
entre nodos y zonas) y `PodDisruptionBudget`.

**Prueba de elasticidad** (k6, `scripts/prueba-carga.sh`, rampa hasta 60–80 usuarios virtuales):

| Momento | Réplicas | CPU promedio | Resultado |
|---|---|---|---|
| Inicio | 2 | 2 % | — |
| Carga creciente | 2 → 3 | 71 % | El autoescalador agrega una réplica |
| Carga alta | 3 → 4 → 5 | 86–96 % | Agrega réplicas cada 30 s |
| Carga estabilizada | 5 | 55–65 % | La carga se reparte entre las 5 réplicas |
| Fin de la carga | 5 → 2 | < 25 % | Quita réplicas hasta el mínimo |

Resultado: **18 705 peticiones, 0 % de errores, latencia p95 = 1,02 s**, en una PC de 4 núcleos que ejecutaba
todo el sistema a la vez.

![Grafana durante la prueba de carga: las réplicas suben de 2 a 5 y la carga se reparte](img/grafana-carga.png)

# Fase 3: Arquitectura Cloud, Resiliencia y Alta Disponibilidad

## 3.1 Patrones de diseño cloud

| Patrón | Dónde | Problema que resuelve |
|---|---|---|
| **Load Balancer** | Nginx (`infra/nginx`) | Repartir la carga entre réplicas y ocultarlas de Internet |
| **Gatekeeper / Reverse Proxy** | Nginx bloquea `/actuator` y agrega cabeceras de seguridad | Un único punto controlado de entrada |
| **Health Endpoint Monitoring** | `/actuator/health/liveness` y `/readiness` | Reiniciar lo que está colgado y no enviar tráfico a lo que no está listo |
| **Stateless service + External session store** | Spring Session JDBC | Cualquier réplica atiende a cualquier usuario sin perder la sesión |
| **Retry / Failover** | `proxy_next_upstream` de Nginx | Si una réplica falla, la petición se reintenta en otra |
| **Circuit Breaker** | `AsistenteIAService` (Resilience4j) | Si la API de IA falla, responde al instante en vez de bloquear hilos |
| **Failover de proveedor** | `AsistenteIAService` | Si Groq falla se usa Gemini (y viceversa) |
| **Throttling** | Nginx `limit_req` | Protege contra picos y ataques de fuerza bruta |
| **Bulkhead** | Límites de CPU/RAM por contenedor, pool de conexiones por réplica | Un componente saturado no tumba a los demás |
| **Bloqueo distribuido** | `GET_LOCK` de MySQL en `DataInitializer` | Solo una réplica inicializa los datos |
| **Primary–Replica** | MySQL con GTID | Redundancia de datos y base del DRP |
| **Graceful shutdown** | `server.shutdown=graceful` | Escalar hacia abajo sin cortar peticiones |
| **External Configuration Store** | Variables de entorno y `.env` | La misma imagen en todos los entornos |
| **Procesamiento en segundo plano (Queue-Based Load Leveling)** | `TrabajadorCorreos` | La venta no espera al proveedor de correo |
| **Transactional Outbox** | Tabla `notificaciones` | El comprobante nunca se pierde |
| **Competing Consumers** | Todas las réplicas procesan la bandeja de salida | Reparto del trabajo sin un servidor central |
| **Idempotencia** | Clave única por venta + reserva atómica | Ningún comprobante se crea ni se envía dos veces |
| **Retry con espera exponencial** | `NotificacionService.esperaReintento` | Las fallas temporales se reintentan sin saturar al proveedor |
| **Infrastructure as Code** | Compose, Kubernetes, Terraform, Grafana provisionado | Entornos reproducibles y versionados |

**Balanceador con failover** (extracto de `infra/nginx/nginx.conf` y `proxy_comun.conf`):

```nginx
upstream app_backend {
    least_conn;                                     # la réplica con menos conexiones activas
    server app:8081 resolve max_fails=1 fail_timeout=10s;   # a la primera falla se retira 10 s
}
proxy_next_upstream error timeout http_502 http_503 http_504;   # reintenta en otra réplica
proxy_next_upstream_tries 3;
limit_req_zone $clave_limite zone=login:10m rate=10r/m;          # throttling del login
location /actuator { return 404; }                               # gatekeeper
```

**Circuit Breaker** (extracto de `AsistenteIAService.java`):

```java
CircuitBreakerConfig config = CircuitBreakerConfig.custom()
        .slidingWindowSize(10).minimumNumberOfCalls(4)
        .failureRateThreshold(50)                         // >= 50 % de fallas -> ABIERTO
        .waitDurationInOpenState(Duration.ofSeconds(60))  // 60 s sin llamar al proveedor
        .permittedNumberOfCallsInHalfOpenState(2)
        .build();
for (ProveedorIA proveedor : proveedores) {              // principal y luego respaldo (failover)
    try {
        respuesta = circuitos.circuitBreaker(clave(proveedor))
                             .executeSupplier(() -> proveedor.responder(modo, historial));
        if (!esFallaDelServicio(respuesta)) return respuesta;
    } catch (CallNotPermittedException e) { /* circuito abierto: siguiente proveedor */ }
}
```

### 3.1.1 Procesamiento en segundo plano de los comprobantes por correo

Al registrar una venta con la opción "Enviar comprobante", la aplicación **no envía el correo en ese momento**.
En la **misma transacción** de la venta guarda el comprobante en la tabla `notificaciones` con estado
`PENDIENTE` (*Transactional Outbox*): si la venta se guarda, el comprobante también; si falla, ninguno de los dos.
La venta responde al vendedor en **~40 ms**, aunque el proveedor de correo esté lento o caído.

Un **trabajador en segundo plano** (`TrabajadorCorreos`, cada 5 s) corre en **cada réplica**: todas compiten por
los correos pendientes (*Competing Consumers*), los envían por **Brevo** (correo real) o **Mailpit** (prueba
local) y luego consultan a Brevo, cada minuto, si el correo fue **entregado, abierto o rebotado**.

```mermaid
flowchart LR
  V[Venta] -->|misma transacción| N[(notificaciones<br/>PENDIENTE)]
  V --> OK[Respuesta al vendedor ~40 ms]
  N --> W[Trabajador en cada réplica<br/>cada 5 s]
  W -->|reserva atómica| E[Envío a Brevo / Mailpit]
  E -->|aceptado| S[ENVIADO]
  S -->|consulta de eventos cada minuto| D[ENTREGADO · ABIERTO · REBOTADO]
  E -->|falla temporal| ER[ERROR + reintento 30 s, 1, 2, 4 min…]
  ER --> W
  ER -->|6 intentos| F[FALLIDO]
```

Cada comprobante tiene una **línea de tiempo** visible en **Administración → Notificaciones**, donde el
administrador puede corregir el correo y reenviarlo.

![Línea de tiempo de un comprobante: el primer intento falló (401 de Brevo), se reintentó solo y fue entregado](img/notificaciones-linea-tiempo.png)

![Comprobante recibido en Gmail, enviado por Brevo; "Atendido por" muestra al cajero que hizo la venta](img/correo-brevo-gmail.png)

**Prueba real con Brevo** (desde la URL pública del túnel): el primer envío falló con **error 401** porque la
IP no estaba autorizada en Brevo; la venta no se afectó y el error quedó registrado con su motivo. Tras autorizar
la IP, el **reintento automático** lo envió y el correo llegó a la bandeja principal de Gmail.

### 3.1.2 Idempotencia

Una operación es **idempotente** si repetirla produce el mismo resultado que hacerla una vez. En un sistema con
varias réplicas, reintentos automáticos y usuarios que pueden pulsar dos veces, esto evita duplicados:

| Riesgo | Mecanismo idempotente | Resultado |
|---|---|---|
| Que una venta genere dos comprobantes | **Clave de idempotencia** `comprobante-venta-{id}` con restricción `UNIQUE` en la BD; si ya existe, se devuelve la existente | Una venta = un solo comprobante |
| Que dos réplicas envíen el mismo correo a la vez | **Reserva atómica**: un `UPDATE` condicional que solo una réplica puede ganar | Cada correo lo envía una sola réplica |
| Que una réplica se caiga a mitad del envío | La reserva vence a los 2 min y otra réplica lo retoma | El correo no queda bloqueado |
| Reintentos ante fallas | Solo se reintentan los errores **temporales**; los definitivos (correo inexistente, rebote) no | Sin reenvíos inútiles |

```java
// NotificacionService: la misma venta nunca genera dos comprobantes
String clave = "comprobante-venta-" + venta.getId();
Optional<Notificacion> existente = repositorio.findByClaveIdempotencia(clave);
if (existente.isPresent()) return existente;

// NotificacionRepository.reservar: solo UNA réplica obtiene 1 fila actualizada
update Notificacion n set n.estado = ENVIANDO, n.reservadaPor = :instancia, n.reservadaHasta = :hasta
 where n.id = :id
   and ((n.estado in (PENDIENTE, ERROR) and (n.proximoIntento is null or n.proximoIntento <= :ahora))
     or (n.estado = ENVIANDO and n.reservadaHasta < :ahora))

// Espera exponencial entre reintentos: 30 s, 1, 2, 4, 8… min (máximo 30 min)
long segundos = 30L << Math.min(Math.max(intentos - 1, 0), 10);
```

**Prueba realizada (2 réplicas):** 9 ventas seguidas generaron 9 correos **sin duplicados**, repartidos entre las
dos réplicas. Con el servidor de correo apagado, las ventas siguieron funcionando, los correos quedaron en
`ERROR` con reintento programado y, al encender el servidor, se entregaron solos.

## 3.2 Tolerancia a fallos y alta disponibilidad

| Componente | Redundancia | Si falla… |
|---|---|---|
| Balanceador | Nginx con `restart: unless-stopped` | Docker lo reinicia en segundos |
| Aplicación | 2 a 5 réplicas sin estado | El balanceador reintenta en otra réplica y Docker reinicia la caída |
| Sesiones | Guardadas en MySQL | El usuario sigue conectado aunque cambie de réplica |
| Base de datos | Primaria + réplica GTID | Se promueve la réplica (`scripts/promover-replica.sh`) |
| Datos | Respaldo cada hora + binlogs de 7 días | Se restaura el último respaldo |
| Servicios externos | Circuit Breaker (IA) y bandeja de salida con reintentos (correo) | La venta y el sistema siguen funcionando |

**Prueba de caída de una réplica** (`scripts/demo-failover.sh`: inicia sesión, envía 300 peticiones y apaga de
golpe una réplica con `docker kill`):

| Escenario | Peticiones correctas | Errores |
|---|---|---|
| Caída abrupta del contenedor de una réplica | 300 / 300 | 0 |
| Caída del proceso Java (`kill -9`), la réplica se reinicia sola | 300 / 300 | 0 |
| Caída de la BD primaria + promoción de la réplica | Servicio restablecido en ~30 s | Sesión y escrituras funcionan en la nueva primaria |

Durante la prueba, Grafana muestra **Réplicas sanas = 1** (en naranja) mientras los **errores 5xx siguen en 0 %**:
la réplica restante atendió todas las peticiones. Prometheus detecta automáticamente la caída con las alertas
`ReplicaCaida` (la réplica 10.10.4.7 no responde) y `MenosDeDosReplicas`. Al reiniciarse la réplica, todo vuelve a verde.

![Grafana durante la caída: 1 réplica sana, 0 % de errores 5xx y MySQL en línea](img/grafana-failover-1-replica.png)

![Prometheus detecta la caída en segundos: alertas ReplicaCaida y MenosDeDosReplicas en estado PENDING (se disparan si la caída dura más de 30 s y 1 min)](img/prometheus-alertas-failover.png)

## 3.3 Plan de Recuperación ante Desastres (DRP)

**RPO** = pérdida máxima de datos aceptable; **RTO** = tiempo máximo para recuperar el servicio.

| Escenario | Detección | Procedimiento | RPO | RTO |
|---|---|---|---|---|
| Caída de una réplica de la app | Alerta `ReplicaCaida` | Automático: failover del balanceador + reinicio | 0 | 0 (transparente) |
| Caída de la BD primaria | Alerta `BaseDeDatosCaida` | `scripts/promover-replica.sh` | Segundos | ~30 s medido |
| Borrado o corrupción de datos | Usuarios / auditoría | `scripts/restaurar-respaldo.sh` | ≤ 1 h | ~1 s medido + verificación |
| Pérdida de la PC del entorno simulado | — | Clonar el repositorio en otra PC, `docker compose up -d` y restaurar el último respaldo | ≤ 1 h (respaldo copiado fuera) | < 30 min |
| Proveedor de correo caído | Alerta `CorreosConProblemas` | Automático: reintentos; reenvío manual desde Notificaciones | 0 | Al volver el proveedor |

**Procedimiento ante la caída de la base de datos primaria:**

1. Confirmar la alerta en Grafana/Prometheus (`mysql_up = 0`).
2. Ejecutar `./scripts/promover-replica.sh`: detiene la replicación, quita el modo solo lectura de la réplica y
   reinicia la aplicación apuntando a ella.
3. Verificar el inicio de sesión y una venta de prueba.
4. Reconstruir la antigua primaria como réplica de la nueva y documentar el incidente.

**Prueba del DRP:** se borraron los clientes de la base primaria y se restauró el último respaldo
(`restaurar-respaldo.sh`); los datos volvieron en ~1 s y la réplica los recibió automáticamente.

## 3.4 Diagramas de arquitectura

### Arquitectura lógica

```mermaid
flowchart TB
  NAV[Navegador: vendedor / administrador] -->|HTTPS| CF[Túnel de Cloudflare]
  CF --> LB[Balanceador Nginx<br/>failover + throttling]
  subgraph Aplicacion["Réplicas sin estado"]
    direction LR
    C[Controllers MVC + Thymeleaf] --> S[Services: ventas, inventario,<br/>reportes, usuarios]
    S --> REPO[Repositorios JPA]
    S --> IA[Asistente IA<br/>Circuit Breaker + failover]
    S --> OUT[Bandeja de salida]
    TR[Trabajador de correos<br/>reserva atómica + reintentos] --> OUT
    SEC[Spring Security<br/>+ Spring Session JDBC]
    ACT[Actuator: salud + métricas]
  end
  subgraph Datos
    SQL[(MySQL primaria:<br/>negocio, sesiones, notificaciones)]
    REP[(MySQL réplica)]
    BK[(Respaldos)]
  end
  subgraph Observabilidad
    PROM[Prometheus] --> GRAF[Grafana]
    LOKI[Loki] --> GRAF
  end
  LB --> C
  REPO --> SQL
  SEC --> SQL
  OUT --> SQL
  SQL -. replicación .-> REP
  REP -. mysqldump .-> BK
  IA --> EXT[(Groq / Gemini)]
  TR --> MAIL[(Brevo / Mailpit)]
  PROM -. scrape .-> ACT
```

### Arquitectura física del entorno simulado

Es el diagrama de la sección 2.3: 15 contenedores (16 con el túnel) en 6 redes Docker aisladas, en la PC del
equipo, con el túnel de Cloudflare como entrada desde Internet.

### Arquitectura física propuesta para producción en Google Cloud

Definida en Terraform ([`infra/terraform`](../infra/terraform)) y validada en el CI; **no desplegada**.

```mermaid
flowchart TB
  INET((Internet)) --> IP[Balanceador HTTP/S global<br/>+ Cloud Armor]
  subgraph VPC["VPC · Santiago"]
    subgraph SAPP["subred-app 10.10.2.0/24"]
      subgraph GKE["GKE regional privado"]
        ZA["Zona a: pods app"]
        ZB["Zona b: pods app"]
        ZC["Zona c: pods app"]
      end
    end
    subgraph SDAT["Datos 10.10.16.0/20"]
      SQLP[(Cloud SQL MySQL<br/>primaria zona a)]
      SQLS[(Espera zona b · HA)]
    end
    NAT[Cloud NAT]
    BKT[(Cloud Storage<br/>respaldos)]
  end
  DR[(Réplica Cloud SQL<br/>São Paulo · DR)]
  IP --> ZA & ZB & ZC
  ZA & ZB & ZC --> SQLP
  SQLP <-. síncrona .-> SQLS
  SQLP -. asíncrona .-> DR
  ZA & ZB & ZC --> NAT --> EXT[(APIs de IA y correo)]
  SQLP -.-> BKT
```

# Repositorio de código e infraestructura

**Enlace:** https://github.com/Nva-15/Proyecto_Cloud

| Ruta | Contenido |
|---|---|
| `Dockerfile`, `.dockerignore` | Imagen de la aplicación |
| `docker-compose.yml` | Orquestación del entorno simulado completo |
| `docker-compose.admin.yml` | Acceso temporal de administración a MySQL (`127.0.0.1:3307/3308`) |
| `infra/nginx/` | Balanceador de carga |
| `infra/mysql/` | Replicación, usuarios técnicos y respaldos |
| `infra/drp/` | Configuración usada en el failover de la base de datos |
| `infra/terraform/` | Alternativa de producción en Google Cloud (VPC, subredes, firewall, GKE, Cloud SQL HA) |
| `k8s/` | Manifiestos de Kubernetes (alternativa de producción) |
| `monitoreo/` | Prometheus (métricas y alertas), Grafana (tablero), Alloy (logs) |
| `scripts/` | Demo de failover, prueba de carga, autoescalador, respaldo, restauración, promoción y túnel |
| `.github/workflows/ci-cd.yml` | Pruebas, validación de la infraestructura y publicación de la imagen |
| `src/` | Código de la aplicación (81 pruebas automáticas) |
| `docs/guia-instalacion.md` | Guía para levantar y probar el sistema desde cero |

# Conclusiones

1. El sistema pasó de **una sola instancia sin redundancia** a una arquitectura con balanceador, réplicas sin
   estado, base de datos replicada, respaldos y monitoreo, que soportó la caída de una réplica **sin errores
   para el usuario**.
2. Externalizar la sesión a MySQL fue el cambio clave para poder escalar horizontalmente.
3. La elasticidad se demostró con datos: de 2 a 5 réplicas bajo carga y de regreso a 2, con 0 % de errores.
4. El procesamiento en segundo plano y la idempotencia hicieron que una falla real del proveedor de correo
   (error 401) no afectara las ventas, quedara diagnosticada y se resolviera sola con el reintento.
5. El entorno simulado con Docker Compose y el túnel de Cloudflare permitió demostrar redes aisladas,
   orquestación, monitoreo y tolerancia a fallos **sin costo**, con acceso público por HTTPS.
6. La arquitectura queda lista para pasar a producción en Google Cloud (GKE + Cloud SQL), con los manifiestos
   de Kubernetes y el Terraform ya preparados y validados.
