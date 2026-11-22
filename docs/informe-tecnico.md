---
title: "Informe Técnico – Proyecto Final de Servicios Cloud"
subtitle: "Migración a la nube del Sistema de Gestión Panadería Pastelería Los Andes"
---

| | |
|---|---|
| **Curso** | Servicios Cloud (100000S91T) |
| **Proyecto** | Arquitectura cloud altamente disponible, resiliente y escalable |
| **Sistema base** | Sistema de Gestión Panadería Pastelería Los Andes (proyecto previo del equipo) |
| **Integrantes** | _completar_ |
| **Docente** | _completar_ |
| **Repositorio (IaC)** | https://github.com/nva-15/proyecto_cloud |

---

# Fase 1 · Análisis, virtualización y almacenamiento

## 1.1 Descripción del sistema base

**Objetivo del negocio.** La Panadería Pastelería Los Andes necesita registrar sus ventas en mostrador,
controlar el stock de sus productos terminados (panes, tortas y pasteles), gestionar clientes y usuarios,
y obtener reportes de ventas e inventario para decidir cuánto producir cada día.

**Componentes principales**

| Módulo | Función |
|---|---|
| Ventas | Registro de ventas con cliente y descuento automático de stock |
| Productos e inventario | Alta, búsqueda, edición de stock, activar/desactivar, filtros de stock bajo |
| Reportes | Inventario (PDF y Excel) y ventas por fecha, categoría y usuario (CSV) |
| Usuarios y seguridad | Roles `ADMIN` / `VENDEDOR`, contraseñas BCrypt, Spring Security |
| Asistente IA "Pandito" | Botón flotante en todas las pantallas; chat sobre ventas e inventario con datos reales (Groq o Gemini, *function calling*). Solo el `ADMIN` puede consultar las compras de un cliente por DNI |
| Comprobantes por correo | Envío asíncrono del comprobante de cada venta (Brevo o Mailpit) con línea de tiempo de entrega |
| Notificaciones | Pantalla del administrador con el estado de cada correo (enviado, entregado, abierto, rebotado) y reenvío |

**Arquitectura inicial (diagnóstico).** Monolito en capas con Spring Boot 4.1 / Java 21:
`controllers → services → repositorios (Spring Data JPA) → MySQL`, vistas Thymeleaf + Bootstrap.
Estaba desplegado como **una sola instancia** en Render (PaaS, plan gratuito) con MySQL en Aiven.

| Problema detectado en el sistema previo | Consecuencia | Solución en este proyecto |
|---|---|---|
| Una sola instancia de la aplicación | Punto único de falla: si cae, cae todo | 2–6 réplicas detrás de un balanceador |
| Sesión HTTP en memoria del servidor | No se puede escalar horizontalmente (el usuario pierde su sesión) | Sesión externalizada en MySQL (Spring Session JDBC) |
| Una sola base de datos, sin réplica | Pérdida de datos ante fallo de disco | Réplica GTID + respaldos automáticos + Cloud SQL HA |
| Sin métricas ni logs centralizados | Los fallos se detectan cuando el usuario reclama | Prometheus + Grafana + Loki + alertas |
| Plan gratuito que se "duerme" | 1–3 min de espera en la primera visita | Réplicas siempre activas, mínimo 2 |
| Dependencia de APIs externas de IA sin protección | Un proveedor lento bloquea hilos del servidor | Circuit Breaker + failover entre proveedores |

**Depuración del alcance.** El sistema previo incluía módulos de otro curso que **no forman parte de la rúbrica**
y que agregaban dependencias externas difíciles de demostrar en la nube. Se retiraron para dejar lo esencial:

| Módulo retirado | Motivo |
|---|---|
| IoT / sensores (ESP32 en Wokwi, MQTT con HiveMQ público, panel de sensores) | Depende de hardware simulado y de un broker público; no lo pide la rúbrica |
| Automatizaciones (Make + Telegram, GitHub Actions programado) | Depende de servicios No-Code externos y del despliegue en Render |
| Catálogo AR, gemelo digital VR y QR | Fuera del alcance; el gemelo VR dependía de los sensores |
| Despliegue en Render (`render.yaml`) | Reemplazado por la arquitectura propia (Docker Compose / Kubernetes / GCP) |

Se mantuvo el **asistente de IA** (la guía cita "asistentes como Jarvis" como ejemplo de sistema base) y se usa
para demostrar el patrón **Circuit Breaker**. Si no se configura una API key, el sistema funciona igual.

**Versión integrada.** Se tomó como base la versión que el equipo tenía en producción para otro curso
(Spring Boot 4.1, asistente flotante, hora de Perú, productos vendidos hoy) y sobre ella se agregó lo cloud.
Además se simplificó la interfaz: se quitaron accesos duplicados, el menú lateral es **contraíble** (flecha,
se recuerda la preferencia y se pliega solo en la pantalla de venta) y el botón del asistente tiene efecto neón.

## 1.2 Análisis de requerimientos cloud

**Supuestos de carga** (panadería con 1 local, 3 vendedores y 1 administrador, horario 6:00–21:00):
~400 ventas/día, picos de 20–30 usuarios concurrentes en campañas (Navidad, Día de la Madre) y
acceso desde tablets/PC del local y del dueño desde su celular.

**Mediciones reales** en el entorno simulado (Docker, `docker stats` y Prometheus, prueba k6 con 60 usuarios virtuales):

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
| Cómputo app | 0,25 vCPU garantizado y 1 vCPU máximo por réplica; 2 réplicas mínimo, 6 máximo | Una réplica sostiene ~40 req/s antes de llegar a 70 % de CPU |
| Memoria app | 512 MiB garantizados, 768 MiB límite por réplica (heap = 75 %) | Consumo medido de 250–375 MiB + margen para picos de reportes PDF/Excel |
| Base de datos | 2 vCPU / 4 GB RAM (Cloud SQL `db-custom-2-4096`) | MySQL usa ~0,5 GB; el resto es *buffer pool* para crecer |
| Almacenamiento BD | 20 GB SSD con autoincremento | Datos actuales < 50 MB; crecimiento estimado ~200 MB/año (ventas + detalle + sesiones) |
| Respaldos | Bucket con versionado, 14 respaldos diarios + binlogs de 7 días | Recuperación a un punto en el tiempo |
| Imagen Docker | 184 MB comprimida (521 MB en disco) | Multi-etapa con JRE Alpine |
| Tráfico de red | ~2–3 GB/mes de salida | 400 ventas/día × ~25 páginas × ~15 KB + recursos estáticos (cacheados 7 días) |
| Disponibilidad objetivo | 99,5 % mensual (≈ 3,6 h de caída máxima) | Horario comercial crítico; sin réplicas el objetivo no es alcanzable |
| Correo transaccional | ~400 comprobantes/día como máximo (si todos los clientes dejan su correo) | Plan gratuito de Brevo: 300 correos/día — suficiente para el uso real (no todos piden comprobante); en el entorno simulado se usa Mailpit sin límite |

## 1.3 Estrategia de virtualización y almacenamiento

**Niveles de virtualización usados**

1. **Virtualización de hardware (IaaS):** los nodos de GKE son VMs de Compute Engine sobre el hipervisor KVM de Google.
2. **Virtualización a nivel de sistema operativo (contenedores):** cada servicio corre en un contenedor Docker aislado
   con *namespaces* y *cgroups* (límites de CPU/RAM). Arranca en segundos y es idéntico en la PC, en el CI y en la nube.
3. **Virtualización de red:** VPC con subredes, redes Docker *bridge* aisladas y NetworkPolicies de Kubernetes.

**Modelo de despliegue elegido: Híbrido (CaaS sobre IaaS + PaaS para datos)**

| Alternativa | Ventajas | Desventajas | Decisión |
|---|---|---|---|
| IaaS (VM con Docker Compose) | Control total, barato; Oracle Cloud ofrece una VM ARM gratuita | El equipo administra SO, parches, HA y respaldos; una sola VM | **Entorno simulado** (Docker Compose) publicado con túnel HTTPS; la VM de Oracle no se pudo crear por falta de capacidad (sección 2.6) |
| PaaS puro (App Engine / Cloud Run / Render) | Cero administración | Menos control de red; sesión y estado deben externalizarse igual; limitado para demostrar redes y orquestación | Descartado como entorno principal |
| **Contenedores orquestados (GKE) + Cloud SQL** | Autoescalado, autorecuperación, despliegues sin caída; la BD (lo más crítico) la administra Google con HA y respaldos | Mayor complejidad | **Elegido** |

**Despliegue en dos etapas.** (1) *Actual, sin costo:* el stack completo de Docker Compose (15 contenedores,
6 redes aisladas) en la PC del equipo, publicado en Internet con **HTTPS** mediante un túnel de Cloudflare
(sección 2.7). Se intentó llevarlo a una VM *Always Free* de **Oracle Cloud**: la red (VCN, subredes,
Security List y alerta de presupuesto) quedó creada, pero la VM no, por falta de capacidad en la región
(sección 2.6). (2) *Producción objetivo:* la arquitectura en Google Cloud definida en Terraform.
En la etapa objetivo, la aplicación se ejecuta en **GKE regional** (contenedores, el equipo controla la orquestación) y los datos en
**Cloud SQL** (PaaS, Google se encarga de la alta disponibilidad, parches y respaldos). Por eso el modelo es **híbrido**.

**Almacenamiento elegido**

| Opción GCP | Tipo | ¿Encaja? | Justificación |
|---|---|---|---|
| **Cloud SQL for MySQL** | Relacional administrado | **Sí — base principal** | Ventas, detalle y stock requieren transacciones **ACID** (una venta descuenta stock de varios productos a la vez) y *joins* para los reportes. El sistema ya usa MySQL + JPA: migración sin reescribir código |
| Cloud Spanner | Relacional distribuido global | No | Pensado para escala global y miles de nodos; costo mínimo muy superior para una sola panadería |
| Datastore / Firestore | NoSQL documental | No | Sin *joins* ni transacciones complejas para los reportes; obligaría a reescribir la capa de datos |
| **Cloud Storage** | Objetos | **Sí — complementario** | Respaldos y exportaciones de la BD, con versionado y ciclo de vida (Nearline a los 30 días) |
| Persistent Disk | Bloques | Sí (en el entorno simulado) | Volúmenes de MySQL, Prometheus y Loki |

**Región:** `southamerica-west1` (Santiago) — la región de GCP más cercana a Lima (menor latencia).
**Región de DR:** `southamerica-east1` (São Paulo) con una réplica de lectura de Cloud SQL.

**Costo mensual referencial** (precios de lista aproximados; verificar en la calculadora de GCP antes de desplegar):

| Recurso | Configuración | USD/mes aprox. |
|---|---|---|
| GKE (gestión del clúster) | 1 clúster regional | ~73 (cubierto parcialmente por el crédito gratuito de GKE) |
| Nodos | 3 × e2-standard-2 (1 por zona) | ~150–180 |
| Cloud SQL HA | db-custom-2-4096, 20 GB SSD, regional | ~180–220 |
| Réplica DR | db-custom-2-4096 zonal en São Paulo | ~90–110 |
| Balanceador + Cloud Armor + NAT + Storage | | ~40–60 |
| **Opción económica (IaaS)** | 1 VM e2-standard-4 con `docker compose` + snapshots | **~120–140** |

---

# Fase 2 · Contenedorización, orquestación, infraestructura y monitoreo

## 2.1 Contenedorización

Archivo: [`Dockerfile`](../Dockerfile). Construcción **multi-etapa**:

| Optimización | Efecto |
|---|---|
| Etapa `build` (Maven + JDK) separada de `runtime` (solo JRE Alpine) | La imagen final no lleva JDK, Maven ni código fuente: 184 MB comprimida |
| `COPY pom.xml` + `dependency:go-offline` antes de `COPY src` | Las dependencias se cachean: recompilar tras un cambio de código no las vuelve a descargar |
| Caché de BuildKit (`--mount=type=cache`) para `~/.m2` | Compilaciones repetidas más rápidas en el CI |
| Jar separado en **capas** (`jarmode=tools extract --layers`) | Al cambiar el código solo cambia la capa `application` (~9 MB) y no los ~100 MB de dependencias |
| Usuario sin privilegios `10001` | Si se compromete la app, el atacante no es root |
| `-XX:MaxRAMPercentage=75` | La JVM respeta el límite de memoria del contenedor |
| `HEALTHCHECK` contra `/actuator/health/liveness` | Docker detecta contenedores colgados |
| `exec java` | Java recibe `SIGTERM` y hace apagado ordenado |
| `.dockerignore` | El contexto de construcción solo incluye `pom.xml` y `src/` |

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

Los demás servicios usan **imágenes oficiales** con versión fija (no `latest`): `mysql:8.4`, `nginx:1.29-alpine`,
`prom/prometheus:v3.5.0`, `grafana/grafana:12.1.1`, `grafana/loki:3.5.3`, `grafana/alloy:v1.10.2`, etc.

**Cambios en la aplicación para que sea "cloud native"**

| Cambio | Archivo | Para qué |
|---|---|---|
| Spring Boot Actuator + Micrometer Prometheus | `pom.xml`, `application.properties` | Sondas `liveness`/`readiness` y métricas |
| Spring Session JDBC | `pom.xml`, `application.properties` | Réplicas **sin estado**: la sesión vive en MySQL |
| Resilience4j (Circuit Breaker + failover) | `services/AsistenteIAService.java` | Aislar fallas del proveedor externo de IA |
| Bloqueo distribuido `GET_LOCK` | `config/DataInitializer.java` | Que varias réplicas arrancando a la vez no dupliquen el administrador inicial |
| `server.shutdown=graceful` | `application.properties` | Terminar las peticiones en curso al escalar hacia abajo |
| Tarjeta "Instancia que atiende" | `services/InicioService.java`, `principal.html` | Ver en la demo qué réplica respondió |
| Configuración por variables de entorno (12-factor) | `application.properties` | La misma imagen sirve en local, Compose y Kubernetes |

## 2.2 Orquestación multi-contenedor

### Docker Compose (entorno simulado) — [`docker-compose.yml`](../docker-compose.yml)

| Servicio | Imagen | Réplicas | Rol |
|---|---|---|---|
| `balanceador` | nginx:1.29-alpine | 1 | Único punto de entrada, balanceo `least_conn`, *failover*, *throttling* |
| `app` | panaderia-los-andes:1.0 | 2 (escalable a N) | Aplicación sin estado |
| `db-primaria` | mysql:8.4 | 1 | Escrituras, binlog con GTID |
| `db-replica` | mysql:8.4 | 1 | Réplica asíncrona de solo lectura (`super_read_only`) |
| `respaldo` | mysql:8.4 | 1 | `mysqldump` periódico desde la réplica |
| `prometheus` | prom/prometheus | 1 | Base de datos de series temporales + alertas |
| `grafana` | grafana/grafana | 1 | Tableros (provisionados como código) |
| `loki` + `alloy` | grafana/loki, grafana/alloy | 1 + 1 | Logs centralizados de todos los contenedores |
| `cadvisor`, `mysqld-exporter`, `nginx-exporter` | | 1 c/u | Métricas de contenedores, MySQL y Nginx |
| `mailpit` | axllent/mailpit | 1 | Servidor de correo de prueba (bandeja en `127.0.0.1:8025`) cuando no se usa Brevo |
| `tunel` (perfil opcional) | cloudflare/cloudflared | 1 | Publica el balanceador en Internet con HTTPS (sección 2.7) |

Mecanismos de orquestación usados: `depends_on` con `condition: service_healthy` (orden de arranque),
`healthcheck` en cada servicio crítico, `restart: unless-stopped` (autorecuperación),
`deploy.replicas` y `deploy.resources.limits` (cuotas de CPU/RAM), `stop_grace_period`, rotación de logs.

### Kubernetes — [`k8s/`](../k8s)

| Objeto | Archivo | Configuración clave |
|---|---|---|
| Namespace | `00-namespace.yaml` | Pod Security *baseline* |
| ConfigMap / Secret | `01-configmap.yaml`, `02-secret.yaml` | Configuración separada de la imagen |
| StatefulSet + Service *headless* | `10-mysql.yaml` | Identidad estable y volumen persistente (solo entorno simulado; en GKE se usa Cloud SQL) |
| **Deployment** | `20-app.yaml` | 2 réplicas, *RollingUpdate* `maxUnavailable: 0`, sondas *startup/readiness/liveness*, `requests/limits`, `topologySpreadConstraints`, `preStop`, contenedor no root con FS de solo lectura |
| **Service** ClusterIP | `20-app.yaml` | Balanceo interno entre pods |
| **HorizontalPodAutoscaler** | `21-hpa.yaml` | 2–6 pods, CPU 70 % / memoria 85 %, sube rápido y baja lento |
| PodDisruptionBudget | `21-hpa.yaml` | Siempre ≥ 1 pod durante mantenimientos |
| Ingress | `30-ingress.yaml` | Entrada HTTP, *rate limit*, `/actuator` bloqueado |
| NetworkPolicy | `40-networkpolicies.yaml` | Denegar todo por defecto; solo Ingress→app y app→MySQL |
| CronJob | `50-respaldo.yaml` | Respaldo horario de MySQL |
| Overlay GKE | `overlays/gke/` | Cloud SQL, Artifact Registry, balanceador de Google, Cloud Armor |

```bash
kubectl apply -k k8s/base            # entorno simulado (kind, minikube, Docker Desktop)
kubectl apply -k k8s/overlays/gke    # producción en GKE
```

Los manifiestos se validan automáticamente en el CI con `kustomize` + `kubeconform`.

## 2.3 Topología de red y seguridad cloud

```mermaid
flowchart LR
  U((Usuarios)) -->|HTTP :80| LB
  subgraph PUB["red-publica 10.10.1.0/24 (DMZ)"]
    LB[Nginx balanceador]
  end
  subgraph APP["red-app 10.10.2.0/24 · privada"]
    A1[app réplica 1]
    A2[app réplica 2]
    AN[app réplica N]
  end
  subgraph DAT["red-datos 10.10.3.0/24 · privada"]
    P[(MySQL primaria)]
    R[(MySQL réplica)]
    B[respaldo]
  end
  subgraph MON["red-monitoreo 10.10.4.0/24 · privada"]
    PR[Prometheus]
    LK[Loki]
    G[Grafana]
  end
  subgraph GES["red-gestion 10.10.5.0/24"]
    ADM((Administrador 127.0.0.1))
  end
  LB --> A1 & A2 & AN
  A1 & A2 & AN --> P
  P -. replicación GTID .-> R
  R --> B
  PR -. métricas .-> A1 & A2 & AN & LB & P & R
  ADM --> G & PR
  A1 & A2 & AN -->|red-salida / NAT| IA[(APIs de IA y Brevo)]
  A1 & A2 & AN --> MP[Mailpit]
  ADM --> MP
```

| Red Docker | CIDR | `internal` | Quién está | Equivalente en GCP |
|---|---|---|---|---|
| `red-publica` | 10.10.1.0/24 | No | balanceador (único puerto publicado: 80) | Balanceador HTTP(S) global + Cloud Armor |
| `red-app` | 10.10.2.0/24 | **Sí** | balanceador, réplicas de la app, Mailpit | Subred privada de GKE (nodos sin IP pública) |
| `red-datos` | 10.10.3.0/24 | **Sí** | app, MySQL, respaldo, exportador | Rango privado de Cloud SQL (Private Service Access) |
| `red-monitoreo` | 10.10.4.0/24 | **Sí** | Prometheus, Loki, Grafana, exportadores | Cloud Monitoring / Managed Prometheus |
| `red-gestion` | 10.10.5.0/24 | No (solo `127.0.0.1`) | Grafana, Prometheus, Mailpit | Bastion con IAP |
| `red-salida` | 10.10.6.0/24 | No (sin puertos) | app (salida a las APIs de IA y a Brevo) | Cloud NAT |

`internal: true` significa que la red no tiene ruta a Internet y no puede publicar puertos: es el equivalente a una
subred privada con la regla de firewall "denegar todo". La base de datos **no es alcanzable** desde el balanceador
ni desde Internet; el endpoint `/actuator` responde `404` desde fuera (solo Prometheus lo lee por la red de monitoreo).

**Topología en Google Cloud** — [`infra/terraform/red.tf`](../infra/terraform/red.tf)

| Recurso | CIDR / valor | Descripción |
|---|---|---|
| VPC `panaderia-vpc` | modo personalizado | Sin subredes automáticas |
| `subred-publica` | 10.10.1.0/24 | Bastion para administración (sin IP pública, entrada por IAP) |
| `subred-app` | 10.10.2.0/24 (+ pods 10.20.0.0/16, servicios 10.30.0.0/20) | Nodos privados de GKE, *Private Google Access*, *flow logs* |
| `rango-datos` | 10.10.16.0/20 | Cloud SQL con IP privada |
| Plano de control GKE | 172.16.0.0/28 | Endpoint con redes autorizadas |
| Cloud Router + Cloud NAT | — | Salida a Internet de los nodos privados |

**Reglas de firewall**

| Regla | Origen | Destino / puerto | Acción |
|---|---|---|---|
| `permitir-health-checks` | 35.191.0.0/16, 130.211.0.0/22 | pods :8081 | Permitir (sondas del balanceador de Google) |
| `permitir-iap-ssh` | 35.235.240.0/20 | tag `bastion` :22 | Permitir (SSH solo vía Identity-Aware Proxy) |
| `permitir-interno` | 10.10.0.0/16, 10.20.0.0/16 | VPC | Permitir tráfico entre subredes privadas |
| `denegar-entrante` | 0.0.0.0/0 | todo | **Denegar y registrar** (prioridad 65000) |
| Cloud Armor | Internet | balanceador | Bloquea SQLi/XSS y limita a 300 req/min por IP |
| NetworkPolicy (K8s) | — | pods | Denegar todo; solo Ingress→app:8081, app→MySQL:3306 |

**Otras medidas de seguridad:** contraseñas fuera del repositorio (`.env`, Secret, Secret Manager);
usuarios de MySQL con mínimo privilegio (`replicador`, `exporter`, `respaldo`); Cloud SQL solo con IP privada y TLS;
contenedores no root; cabeceras de seguridad y `server_tokens off` en Nginx; *throttling* en `/login`
(10 intentos por minuto) contra fuerza bruta. El acceso del administrador a MySQL (por ejemplo con
MySQL Workbench) se abre solo cuando se necesita con `docker-compose.admin.yml`, publicado en `127.0.0.1:3307`
(primaria) y `127.0.0.1:3308` (réplica): nunca queda expuesto a la red.

## 2.4 Monitoreo y métricas

| Herramienta | Qué mide | Tipo |
|---|---|---|
| **Prometheus** | Métricas de la app, MySQL, Nginx y contenedores, cada 10 s, retención 15 días | **Base de datos de series temporales** |
| Micrometer / Actuator | CPU del proceso, heap JVM, peticiones HTTP, latencia (histograma), pool HikariCP, Circuit Breaker | Instrumentación de la app |
| mysqld-exporter | Conexiones, consultas/s, tamaño de tablas (almacenamiento), retraso de réplica | Exportador |
| nginx-exporter | Conexiones activas y peticiones del balanceador | Exportador |
| cAdvisor | CPU, memoria, red y disco por contenedor | Exportador |
| **Loki + Alloy** | Logs de todos los contenedores (la app y el balanceador en JSON) | Logs centralizados |
| **Grafana** | Tablero "Panadería Los Andes · Infraestructura Cloud" provisionado como código | Visualización |
| Métricas de negocio | `panaderia_correos{estado}` (correos por estado) y `panaderia_correos_envios_total{resultado}` | Fila "Comprobantes por correo" |

![Tablero de Grafana durante la prueba de carga](img/grafana-carga.png)

![Prometheus descubre automáticamente todas las réplicas y exportadores](img/prometheus-targets.png)

![El mismo tablero en la laptop del equipo, con el stack levantado en Docker Desktop (Windows)](img/grafana-laptop.png)

**Alertas** ([`monitoreo/prometheus/alertas.yml`](../monitoreo/prometheus/alertas.yml)):
`ReplicaCaida`, `MenosDeDosReplicas`, `BaseDeDatosCaida`, `ReplicacionDetenida`, `RetrasoDeReplicacion`,
`CpuAltaEnLaAplicacion`, `MemoriaHeapAlta`, `ErroresHttp5xx`, `LatenciaAlta`, `CircuitoIAAbierto`,
`PoolDeConexionesSaturado`, `CorreosConProblemas`, `BandejaDeSalidaAcumulada` (13 reglas en total).

![Reglas de alerta cargadas en Prometheus](img/prometheus-alertas.png)

En GCP se complementan con Cloud Monitoring (verificación de disponibilidad
cada minuto y alerta de CPU de Cloud SQL, en `infra/terraform/seguridad_monitoreo.tf`).

## 2.5 Escalabilidad y elasticidad

| Tipo | Entorno simulado | Kubernetes / GCP |
|---|---|---|
| **Horizontal (app)** | `docker compose up --scale app=N` y `scripts/autoescalar.sh` | HPA 2–6 pods |
| **Horizontal (nodos)** | — | *Cluster Autoscaler* 1–2 nodos por zona |
| **Vertical (app)** | Límites `cpus`/`memory` por servicio | `requests/limits` + Vertical Pod Autoscaler |
| **Vertical (BD)** | Límite de 1 GB por contenedor | Cambiar el *tier* de Cloud SQL; disco con autoincremento |
| **Lectura** | Réplica de MySQL | Réplica de lectura de Cloud SQL |

**Política de escalado** (igual en `autoescalar.sh` y en el HPA):

* Escalar **hacia arriba** si la CPU promedio de las réplicas supera el **70 %** (hasta 5–6 réplicas).
* Escalar **hacia abajo** si la CPU es menor al 25 % de forma sostenida (3 lecturas / 180 s de estabilización).
* **Enfriamiento** después de cada cambio para evitar oscilaciones (*flapping*).
* Nunca menos de **2 réplicas**: siempre se tolera la caída de una.

**Estrategias de *scheduling*:** `requests` para que el planificador ubique cada pod en un nodo con recursos;
`limits` para que un pod no afecte a los demás (*bulkhead*); `topologySpreadConstraints` para repartir réplicas
entre zonas y nodos; `PodDisruptionBudget` para mantenimientos; `RollingUpdate` con `maxSurge: 1, maxUnavailable: 0`.

**Prueba de elasticidad realizada** (k6, `scripts/prueba-carga.sh`, rampa hasta 60–80 usuarios virtuales):

| Momento | Réplicas | CPU promedio | Resultado |
|---|---|---|---|
| Inicio | 2 | 2 % | — |
| Carga creciente | 2 → 3 | 71 % | El autoescalador agrega una réplica |
| Carga alta | 3 → 4 → 5 | 86–96 % | Agrega réplicas cada 30 s (enfriamiento) |
| Carga estabilizada | 5 | 55–65 % | La carga se reparte (ver "Peticiones por réplica") |
| Fin de la carga | 5 → 2 | < 25 % | Quita réplicas hasta el mínimo |

Resultado de k6: **18 705 peticiones, 0 % de errores, latencia p95 = 1,02 s** (en una PC de 4 núcleos que
ejecutaba todo el stack a la vez). Prometheus descubre solo las réplicas nuevas (DNS) y Nginx empieza a
enviarles tráfico en ≤ 5 s sin reiniciarse.

## 2.6 Intento de despliegue en Oracle Cloud (Always Free)

El objetivo era ejecutar el stack en una VM **VM.Standard.A1.Flex** (ARM Ampere, hasta 4 OCPU y 24 GB gratis,
Ubuntu 24.04) con el script [`infra/oracle/instalar.sh`](../infra/oracle/instalar.sh) (instala Docker, configura el
firewall, genera contraseñas aleatorias y levanta el stack). Guía: [`docs/despliegue-oracle.md`](despliegue-oracle.md).

**Lo que sí quedó creado en OCI (región `sa-bogota-1`):**

| Recurso OCI | Configuración |
|---|---|
| VCN `panaderia-vcn` | 10.0.0.0/16 con Internet Gateway, NAT Gateway y Service Gateway |
| Subred pública | 10.0.0.0/24 — para la VM con IP pública |
| Subred privada | 10.0.1.0/24 — salida por NAT, reservada para separar la capa de datos |
| Security List | Entrada solo TCP 80 (usuarios) y TCP 22 (administración) |
| Alerta de presupuesto | Aviso por correo si el gasto supera un monto mínimo (protección ante cobros) |

![VCN creada con sus gateways](img/oci-vcn-creada.png)

![Subred pública y privada de la VCN](img/oci-subredes.png)

![Regla de entrada para el puerto 80 en la Security List](img/oci-regla-puerto-80.png)

![Alerta de presupuesto de la cuenta](img/oci-alerta-presupuesto.png)

**Por qué no se creó la VM:**

1. Al crear la instancia A1.Flex, OCI respondió **"Out of host capacity"** en todos los dominios de disponibilidad,
   incluso con 1 OCPU / 6 GB. Es un problema conocido del nivel gratuito en regiones pequeñas.
2. Se automatizaron los reintentos desde Cloud Shell (un intento cada 3 minutos con la CLI de OCI, ajustado
   tras recibir errores `429 Too many requests`), sin conseguir capacidad.
3. La solución habitual es pasar la cuenta a *Pay As You Go*, que exige una retención temporal de ~US$100
   (~S/370) en la tarjeta; las tarjetas de débito del equipo fueron rechazadas. **Azure for Students** también
   rechazó la verificación.

![Forma VM.Standard.A1.Flex seleccionada (4 OCPU / 24 GB)](img/oci-unidad-a1-flex.png)

![Reintentos automáticos desde Cloud Shell: "Out of host capacity"](img/oci-reintentos-capacidad.png)

**Decisión:** la demostración se hace con el **entorno simulado** (mismos contenedores, redes aisladas,
balanceador y monitoreo) publicado en Internet con HTTPS mediante un túnel (sección 2.7). La red de OCI
quedó lista: si se libera capacidad, basta crear la VM y ejecutar `instalar.sh`.

**Seguridad en capas prevista:** Security List de la VCN → `iptables` de la VM → redes Docker `internal` → Nginx
(bloqueo de `/actuator`, *throttling*) → Spring Security. Una sola VM sigue siendo un punto único de falla a nivel
de máquina; por eso la arquitectura de producción objetivo (GKE regional + Cloud SQL HA) reparte el sistema entre zonas.

**Lección aprendida:** el nivel gratuito no garantiza capacidad; para un sistema real hay que considerar
la disponibilidad del recurso en la región elegida y un medio de pago válido desde el inicio.

## 2.7 Publicación del entorno simulado con un túnel

Como alternativa sin costo y sin tarjeta, el entorno de Docker Compose se publica en Internet con un
**Cloudflare Quick Tunnel** (servicio opcional `tunel`, `scripts/publicar-tunel.sh`):

```
Usuario ──HTTPS──► red de Cloudflare ──túnel saliente──► contenedor "tunel" (10.10.1.250)
                                                          └─► Nginx (balanceador) ─► réplicas de la app
```

* No se abre ningún puerto de entrada: el contenedor `tunel` inicia una conexión **saliente** hacia Cloudflare.
* El usuario recibe **HTTPS** aunque la aplicación interna use HTTP (terminación TLS en el borde).
* Nginx acepta la IP real del cliente (`CF-Connecting-IP`) y el esquema HTTPS **solo** desde la IP fija del
  túnel; desde cualquier otra IP esas cabeceras se ignoran (verificado: no se pueden falsificar para evadir
  el *rate limiting*).
* La URL es temporal y depende de que la PC esté encendida; para producción se usaría un dominio propio y el
  balanceador del proveedor cloud.
* Desde esta URL pública se probó el flujo completo: inicio de sesión, venta con comprobante por correo real
  (Brevo) y el asistente.

---

# Fase 3 · Arquitectura cloud, resiliencia y alta disponibilidad

## 3.1 Patrones de diseño cloud aplicados

| Patrón | Dónde | Problema que resuelve |
|---|---|---|
| **Load Balancer** | Nginx (`infra/nginx`), Ingress, balanceador de Google | Repartir la carga entre réplicas y ocultarlas de Internet |
| **Gatekeeper / Reverse Proxy** | Nginx bloquea `/actuator`, agrega cabeceras de seguridad | Un único punto controlado de entrada |
| **Health Endpoint Monitoring** | `/actuator/health/liveness` y `/readiness` | El orquestador reinicia lo que está colgado y no envía tráfico a lo que no está listo |
| **Stateless service + External session store** | Spring Session JDBC | Cualquier réplica atiende a cualquier usuario; se puede escalar y fallar sin perder sesiones |
| **Retry / Failover** | `proxy_next_upstream` (3 intentos en otra réplica) | Una réplica caída no se nota para el usuario |
| **Circuit Breaker** | `AsistenteIAService` (Resilience4j) | Si la API de IA falla, el circuito se abre y responde al instante en vez de bloquear hilos |
| **Fallback / Failover de proveedor** | `AsistenteIAService` | Si Groq falla se usa Gemini (y viceversa) |
| **Throttling / Rate limiting** | Nginx `limit_req`, Ingress, Cloud Armor | Protege contra picos y fuerza bruta |
| **Bulkhead** | Límites de CPU/RAM por contenedor, pool de conexiones por réplica | Un componente saturado no tumba a los demás |
| **Leader election / bloqueo distribuido** | `GET_LOCK` en `DataInitializer` | Solo una réplica inicializa los datos |
| **Primary–Replica** | MySQL GTID / Cloud SQL réplica | Redundancia de datos y base para el DRP |
| **Graceful shutdown / Connection draining** | `server.shutdown=graceful`, `preStop`, `connectionDraining` | Escalar hacia abajo o actualizar sin cortar peticiones |
| **External Configuration Store** | Variables de entorno, ConfigMap, Secret, Secret Manager | Misma imagen en todos los entornos |
| **Transactional Outbox** | Tabla `notificaciones` creada en la transacción de la venta | El comprobante nunca se pierde aunque el sistema caiga justo después de vender |
| **Procesamiento asíncrono / Queue-Based Load Leveling** | `TrabajadorCorreos` en segundo plano | La venta responde en ~40 ms sin esperar al proveedor de correo |
| **Competing Consumers + reserva atómica** | `UPDATE … WHERE estado IN (PENDIENTE, ERROR)` en `NotificacionRepository.reservar` | Todas las réplicas envían en paralelo sin duplicar correos |
| **Retry con backoff exponencial** | `NotificacionService.esperaReintento` | Fallas temporales se reintentan (30 s, 1, 2, 4… min); las definitivas no |
| **Idempotencia** | `clave_idempotencia` única por venta | Repetir la operación no genera comprobantes duplicados |
| **Infrastructure as Code** | Compose, Kubernetes, Terraform, Grafana provisionado | Entornos reproducibles y versionados |

Circuit Breaker (extracto de `AsistenteIAService.java`):

```java
CircuitBreakerConfig config = CircuitBreakerConfig.custom()
        .slidingWindowSize(10).minimumNumberOfCalls(4)
        .failureRateThreshold(50)                         // >= 50 % de fallas -> ABIERTO
        .waitDurationInOpenState(Duration.ofSeconds(60))  // 60 s sin llamar al proveedor
        .permittedNumberOfCallsInHalfOpenState(2)
        .recordResult(r -> r instanceof AsistenteDto.Respuesta resp && esFallaDelServicio(resp))
        .build();
for (ProveedorIA proveedor : proveedores) {              // principal y luego respaldo (failover)
    try {
        respuesta = circuitos.circuitBreaker(clave(proveedor))
                             .executeSupplier(() -> proveedor.responder(modo, historial));
        if (!esFallaDelServicio(respuesta)) return respuesta;
    } catch (CallNotPermittedException e) { /* circuito abierto: siguiente proveedor */ }
}
```

El estado de cada circuito se publica en Prometheus (`resilience4j_circuitbreaker_state`) y se prueba en
`ResilienciaIATest` (se abre tras fallas, hace failover y no se abre por errores del usuario).

## 3.2 Tolerancia a fallos y alta disponibilidad

| Componente | Redundancia (simulado) | Redundancia (GCP) | Si falla… |
|---|---|---|---|
| Balanceador | 1 Nginx con `restart` | Balanceador global de Google (anycast, sin instancia única) | Se reinicia en segundos / Google lo garantiza |
| Aplicación | 2–5 réplicas | 2–6 pods en 3 zonas | El balanceador reintenta en otra réplica; Docker/K8s la reinicia |
| Nodos | — | Node pool regional con *auto-repair* | GKE reprograma los pods en otra zona |
| Base de datos | Primaria + réplica GTID | Cloud SQL **HA regional** (failover automático) + réplica en otra región | Promoción de la réplica (manual, script) / automático en Cloud SQL |
| Datos | Respaldo cada hora + binlogs 7 días | Respaldos diarios (14) + PITR 7 días + bucket versionado | Restauración |

**Pruebas de tolerancia a fallos realizadas** (`scripts/demo-failover.sh`, sesión iniciada, 300 peticiones):

| Escenario | Peticiones OK | Errores |
|---|---|---|
| Caída abrupta del contenedor de una réplica (`docker kill`) | 300 / 300 | 0 |
| Caída del proceso Java (`kill -9`), la réplica se reinicia sola | 300 / 300 | 0 |
| Caída de la BD primaria + `scripts/promover-replica.sh` | servicio restablecido en ~30 s | sesión y escrituras funcionan en la nueva primaria |

La sesión del usuario **se mantiene** al cambiar de réplica gracias a la sesión externalizada. En la salida del
script se ven peticiones atendidas como `10.10.2.2:8081, 10.10.2.3:8081`: la primera réplica falló y el balanceador
**reintentó automáticamente en la otra**, sin que el usuario recibiera un error.

![Panel de inicio: la tarjeta "Instancia que atiende" muestra la réplica que respondió](img/app-inicio.png)

## 3.3 Plan de Recuperación ante Desastres (DRP)

**Objetivos:** RPO (pérdida máxima de datos) y RTO (tiempo máximo de recuperación).

| Escenario | Detección | Procedimiento | RPO | RTO |
|---|---|---|---|---|
| Caída de una réplica de la app | Alerta `ReplicaCaida`, health checks | Automático: failover del balanceador + reinicio | 0 | 0 (transparente) |
| Caída de un nodo / zona (GCP) | GKE | Automático: pods reprogramados en otra zona | 0 | < 2 min |
| Caída de la BD primaria (simulado) | Alerta `BaseDeDatosCaida` | `scripts/promover-replica.sh` | segundos (replicación asíncrona) | ~30 s medido |
| Caída de la BD primaria (GCP) | Cloud SQL | Failover automático a la zona de espera | 0 (replicación síncrona) | ~1–2 min |
| Borrado o corrupción de datos | Usuarios / auditoría | `scripts/restaurar-respaldo.sh` o PITR de Cloud SQL | ≤ 1 h (simulado) / minutos con PITR | ~1 s medido (respaldo de 0,35 MB) + verificación |
| Caída de toda la región (GCP) | Cloud Monitoring | Promover la réplica de São Paulo, `terraform apply` del clúster en la región DR, apuntar DNS | < 1 min | < 1 h |

**Procedimiento ante la caída de la BD primaria (entorno simulado):**

1. Confirmar la alerta en Grafana/Prometheus (`mysql_up = 0`).
2. Ejecutar `./scripts/promover-replica.sh` (detiene la replicación, quita `super_read_only` y reinicia la app apuntando a `db-replica`).
3. Verificar inicio de sesión y una venta de prueba.
4. Reconstruir la antigua primaria como réplica de la nueva y documentar el incidente.

**Pruebas del DRP:** se borraron los clientes de la base primaria y se restauró el último respaldo
(`restaurar-respaldo.sh`); los datos volvieron en ~1 s y la réplica los recibió automáticamente.

## 3.4 Procesamiento asíncrono y trazabilidad: comprobantes por correo

```
Venta ──(misma transacción)──► notificaciones: PENDIENTE ──► ✅ respuesta al vendedor (~40 ms)
                                      │
                 Trabajador en cada réplica (cada 5 s): reserva atómica ──► proveedor de correo
                                      │                                      (Brevo / Mailpit)
             ENVIADO ──► consulta de eventos a Brevo cada minuto ──► ENTREGADO · ABIERTO · REBOTADO
             ERROR ──► reintento con espera creciente ──► … ──► FALLIDO (tras 6 intentos)
```

**Pruebas realizadas (entorno simulado, 2 réplicas):**

| Prueba | Resultado |
|---|---|
| 9 ventas seguidas | 9 correos, **sin duplicados**; reparto entre réplicas: 1 y 8 |
| Tiempo de respuesta de la venta | ~40 ms (el correo no la retrasa) |
| Servidor de correo apagado durante 2 ventas | Ventas OK; correos en **ERROR** con el motivo y reintento programado |
| Servidor de correo encendido de nuevo | Ambos correos **ENTREGADOS** solos en el intento 2 |
| Correo con formato inválido | Rechazado al registrar el cliente; no llega a la bandeja de salida |

Con **Brevo** el sistema consulta, para cada `messageId`, los eventos `delivered`, `opened`, `hardBounces`,
`softBounces`, `blocked`, etc. y los registra en la línea de tiempo. Así se sabe si un correo **no existe**
(rebote definitivo) aunque el envío se haya aceptado. Pantalla: **Administración → Notificaciones**.
Alertas en Prometheus: `CorreosConProblemas` y `BandejaDeSalidaAcumulada`.

**Prueba con correo real (Brevo, desde la URL pública del túnel):**

| Situación | Qué mostró la línea de tiempo | Acción |
|---|---|---|
| Primer envío | **ERROR 401** de Brevo con el motivo ("IP no autorizada") y reintento programado | Se autorizó la IP pública en Brevo (*Authorized IPs*) |
| Reintento automático | **ENVIADO → ENTREGADO**: el correo llegó a la **bandeja principal** de Gmail | — |
| Comprobante | "Atendido por" muestra el **nombre del cajero** que registró la venta (leído de la BD), no el del administrador | Se creó un usuario cajero y se verificó |

El error 401 es un ejemplo de por qué la trazabilidad importa: sin la línea de tiempo, la venta habría
quedado registrada y el cliente sin comprobante, sin que nadie supiera por qué.

![Línea de tiempo de un comprobante en Administración → Notificaciones](img/notificaciones-linea-tiempo.png)

![Comprobante recibido en Gmail, enviado por Brevo](img/correo-brevo-gmail.png)

**Seguridad y datos personales:** la API key de Brevo tiene permisos restringidos (solo correos transaccionales),
solo funciona desde IPs autorizadas y se guarda como secreto (`.env` / Secret de Kubernetes), nunca en el
repositorio; en los logs el correo se oculta (`ma***@gmail.com`). La consulta de compras por DNI del asistente
solo está disponible para el rol `ADMIN`, muestra el DNI enmascarado (`700***01`) y no revela teléfono,
dirección ni correo del cliente.

## 3.5 Diagramas de arquitectura

### Arquitectura lógica

```mermaid
flowchart TB
  subgraph Cliente
    NAV[Navegador: vendedor / administrador]
  end
  subgraph Borde
    WAF[Cloud Armor WAF] --> GLB[Balanceador HTTP/S]
  end
  subgraph Aplicacion["Aplicación (réplicas sin estado)"]
    direction LR
    C[Controllers MVC + Thymeleaf] --> S[Services: ventas, inventario, reportes, usuarios]
    S --> REPO[Repositorios JPA]
    S --> IA[AsistenteIAService<br/>Circuit Breaker + failover]
    S --> OUT[Bandeja de salida<br/>notificaciones]
    TR[TrabajadorCorreos<br/>reserva atómica + reintentos] --> OUT
    SEC[Spring Security<br/>+ Spring Session JDBC]
    ACT[Actuator: health + métricas]
  end
  subgraph Datos
    SQL[(MySQL: negocio + sesiones)]
    REP[(Réplica)]
    GCS[(Cloud Storage: respaldos)]
  end
  subgraph Observabilidad
    PROM[Prometheus] --> GRAF[Grafana]
    LOKI[Loki] --> GRAF
  end
  NAV -->|HTTPS| WAF
  GLB --> C
  REPO --> SQL
  SEC --> SQL
  SQL -. replicación .-> REP
  SQL -. respaldos .-> GCS
  IA -->|HTTPS por NAT| EXT[(Groq / Gemini)]
  OUT --> SQL
  TR -->|HTTPS por NAT| MAIL[(Brevo / Mailpit)]
  PROM -. scrape .-> ACT
```

### Arquitectura física en Google Cloud

```mermaid
flowchart TB
  INET((Internet)) --> IP[IP global anycast<br/>Balanceador HTTP/S + Cloud Armor]
  subgraph GCP["Proyecto GCP"]
    subgraph VPC["VPC panaderia-vpc"]
      subgraph R1["Región southamerica-west1 (Santiago)"]
        subgraph SPUB["subred-publica 10.10.1.0/24"]
          BAS[Bastion e2-micro<br/>acceso por IAP]
        end
        subgraph SAPP["subred-app 10.10.2.0/24 (privada)"]
          subgraph GKE["GKE regional privado"]
            ZA["Zona a: nodo e2-standard-2<br/>pods app"]
            ZB["Zona b: nodo e2-standard-2<br/>pods app"]
            ZC["Zona c: nodo e2-standard-2<br/>pods app"]
          end
        end
        subgraph SDAT["rango-datos 10.10.16.0/20 (privado)"]
          SQLP[(Cloud SQL MySQL 8.4<br/>primaria zona a)]
          SQLS[(Instancia en espera<br/>zona b · HA)]
        end
        NAT[Cloud NAT]
        AR[Artifact Registry]
        BKT[(Cloud Storage<br/>respaldos versionados)]
      end
      subgraph R2["Región southamerica-east1 (São Paulo) · DR"]
        SQLDR[(Réplica de lectura Cloud SQL)]
      end
    end
    MON[Cloud Monitoring + Logging<br/>Managed Prometheus]
    SM[Secret Manager]
  end
  IP --> ZA & ZB & ZC
  ZA & ZB & ZC --> SQLP
  SQLP <-. síncrona .-> SQLS
  SQLP -. asíncrona .-> SQLDR
  ZA & ZB & ZC --> NAT --> EXT[(APIs de IA)]
  ZA & ZB & ZC -.-> MON
  AR -.-> GKE
  SM -.-> GKE
```

### Arquitectura física del entorno simulado (Docker Compose)

Ver el diagrama de la sección 2.3: 15 contenedores (16 con el túnel; app con 2 réplicas) en 6 redes Docker aisladas en una sola máquina
(PC del equipo, Codespaces o una VM de Compute Engine).

---

# Repositorio de código e infraestructura

| Ruta | Contenido |
|---|---|
| `Dockerfile`, `.dockerignore` | Imagen de la aplicación |
| `docker-compose.yml` | Orquestación del entorno simulado completo |
| `infra/nginx/` | Balanceador de carga |
| `infra/mysql/` | Replicación, usuarios técnicos y respaldos |
| `infra/drp/` | Configuración usada en el failover de la base de datos |
| `infra/terraform/` | VPC, subredes, firewall, NAT, GKE, Cloud SQL HA + DR, Storage, Cloud Armor, monitoreo |
| `k8s/base`, `k8s/overlays/gke`, `k8s/monitoreo` | Manifiestos de Kubernetes |
| `monitoreo/` | Prometheus (scrape + alertas), Grafana (datasources + tablero), Alloy |
| `scripts/` | Demo de failover, prueba de carga, autoescalador, respaldo, restauración, promoción |
| `.github/workflows/ci-cd.yml` | Pruebas, validación de IaC y publicación de la imagen |
| `src/main/java/.../services/correo/` | Bandeja de salida, trabajador y proveedores de correo (Brevo, SMTP) |
| `docker-compose.admin.yml` | Acceso temporal de administración a MySQL (`127.0.0.1:3307/3308`) |
| `src/` | Código de la aplicación (81 pruebas automáticas) |

# Conclusiones

1. El sistema pasó de **una instancia sin redundancia** a una arquitectura con balanceador, réplicas sin estado,
   base de datos replicada, respaldos y monitoreo, que soportó la caída de réplicas sin errores para el usuario.
2. Externalizar la sesión fue el cambio clave para poder escalar horizontalmente.
3. La elasticidad se demostró con datos: de 2 a 5 réplicas bajo carga y de regreso a 2, con 0 % de errores.
4. El modelo híbrido (contenedores en GKE + Cloud SQL) equilibra control y esfuerzo operativo; el entorno
   simulado con Docker Compose permite demostrar los mismos conceptos sin costo.
5. Retirar los módulos fuera de alcance (IoT, automatizaciones, AR/VR) redujo dependencias externas y
   enfocó el proyecto en los objetivos del curso.
6. La bandeja de salida asíncrona con reintentos y trazabilidad hizo que un fallo real del proveedor de correo
   (401 de Brevo) no afectara las ventas y quedara diagnosticado en la línea de tiempo.
7. El nivel gratuito de la nube no garantiza capacidad (Oracle) ni acepta cualquier medio de pago (Oracle, Azure);
   el entorno simulado con túnel HTTPS permitió demostrar la arquitectura completa sin costo.
