# Panadería Los Andes · Arquitectura Cloud

[![CI/CD](https://github.com/nva-15/proyecto_cloud/actions/workflows/ci-cd.yml/badge.svg)](https://github.com/nva-15/proyecto_cloud/actions/workflows/ci-cd.yml)

Proyecto final del curso **Servicios Cloud (100000S91T)**: el Sistema de Gestión de la Panadería Pastelería
Los Andes (ventas, inventario, clientes, usuarios, reportes y asistente de IA), desarrollado previamente por el
equipo, migrado a una arquitectura **contenedorizada, altamente disponible, resiliente y escalable**.

* 📄 **Informe técnico:** [Word](docs/informe-tecnico.docx) · [PDF](docs/informe-tecnico.pdf) · [Markdown](docs/informe-tecnico.md) (Fases 1, 2 y 3, diagramas y DRP)
* 🧪 **Guía para probarlo (clonar, Docker, failover, Cloudflare):** [docs/guia-instalacion.md](docs/guia-instalacion.md)
* ☁️ **Desplegar en Google Cloud (VM) y pruebas para el docente:** [docs/guia-gcp.md](docs/guia-gcp.md)
* 🎤 **Guía de la demostración:** [docs/guia-sustentacion.md](docs/guia-sustentacion.md)

## Arquitectura

```
                       Internet
                          │ :80
               ┌──────────▼──────────┐  red-publica (DMZ)
               │  Nginx balanceador   │  least_conn · failover · throttling
               └───┬──────────┬──────┘
          red-app  │ (privada)│
         ┌─────────▼─┐   ┌────▼──────┐
         │  app #1   │ … │  app #N   │  Spring Boot sin estado (2–5 réplicas)
         └─────┬─────┘   └────┬──────┘
     red-datos │  (privada)   │
         ┌─────▼──────────────▼─┐  GTID   ┌──────────────┐   ┌──────────┐
         │   MySQL primaria     │ ──────► │ MySQL réplica│ ─►│ respaldo │
         └──────────────────────┘         └──────────────┘   └──────────┘
  red-monitoreo (privada): Prometheus · Loki · Alloy · Grafana · cAdvisor · exportadores
```

| Capa | Tecnología |
|---|---|
| Aplicación | Java 21, Spring Boot 4.1 (Web, JPA, Security, **Actuator**, **Spring Session JDBC**), Thymeleaf |
| Resiliencia | **Resilience4j** (Circuit Breaker + failover de proveedores de IA), bloqueo distribuido, apagado ordenado |
| Contenedores | Docker multi-etapa (JRE Alpine, usuario no root, capas, HEALTHCHECK) |
| Orquestación | **Docker Compose** (entorno simulado) y **Kubernetes** (Deployment, Service, HPA, PDB, Ingress, NetworkPolicy, CronJob) |
| Balanceo | Nginx (simulado) · Ingress / Balanceador HTTP(S) de Google + Cloud Armor |
| Datos | MySQL 8.4 primaria + réplica (GTID) · Cloud SQL HA + réplica en otra región · Cloud Storage |
| Monitoreo | Prometheus (series temporales), Grafana, Loki + Alloy (logs), cAdvisor, mysqld/nginx exporters, alertas |
| IaC | Docker Compose, Kustomize, **Terraform (GCP)**, Grafana provisionado |
| CI/CD | GitHub Actions: pruebas, validación de IaC, imagen en GHCR |

## Ejecutar el entorno simulado

Requisitos: Docker Desktop (o Docker Engine) con ~4 GB de RAM libres.

**En Windows, lo más fácil:** doble clic en **`panaderia.cmd`** (menú para levantar, acceso de Workbench,
Cloudflare, estado, demo de caída, reparar y apagar). Guía completa: [docs/guia-instalacion.md](docs/guia-instalacion.md).

Manualmente:

```bash
cp .env.example .env
docker compose up -d --build
```

| Servicio | URL | Usuario |
|---|---|---|
| Aplicación (por el balanceador) | http://localhost | `admin` / `Admin123!` |
| Grafana | http://localhost:3000 | `admin` / `Grafana123!` |
| Mailpit (bandeja de correo de prueba) | http://localhost:8025 | — |
| Prometheus | http://localhost:9090 | — |

> En Windows/Mac, si cAdvisor no muestra contenedores, el resto del monitoreo (CPU y memoria de cada réplica,
> MySQL, Nginx y logs) funciona igual; los paneles de cAdvisor están en una fila plegada al final del tablero.

## Scripts de operación y demostración

| Script | Qué hace |
|---|---|
| `scripts/demo-failover.sh` | Envía peticiones con sesión iniciada, apaga una réplica y muestra que no hubo errores |
| `scripts/prueba-carga.sh` | Prueba de carga con k6 (usuarios que inician sesión y navegan) |
| `scripts/autoescalar.sh` | Autoescalador horizontal: agrega réplicas si la CPU > 70 % y las quita si < 25 % |
| `scripts/respaldo-ahora.sh` | Respaldo inmediato (además del automático cada hora) |
| `scripts/restaurar-respaldo.sh` | DRP: restaura el último respaldo en la primaria |
| `scripts/promover-replica.sh` | DRP: convierte la réplica en primaria y reconfigura la app |
| `scripts/publicar-tunel.sh` | Publica el sistema en Internet con HTTPS (Cloudflare Quick Tunnel, gratis y sin tarjeta) |

Escalado manual: `docker compose up -d --scale app=4`

## Comprobantes por correo (asíncronos y con trazabilidad)

Al registrar una venta, el comprobante se deja en una **bandeja de salida** en la misma transacción
(*Transactional Outbox*) y un trabajador en segundo plano lo envía: **la venta responde al instante** aunque
el servicio de correo esté lento o caído. Cada correo queda registrado con su **línea de tiempo**
(pendiente → enviado → entregado → abierto, o error / rebotado / fallido) en **Administración → Notificaciones**,
donde también se puede **corregir el correo y reenviar**.

| Proveedor | Cuándo se usa | Qué informa |
|---|---|---|
| **Brevo** (correo real) | `BREVO_API_KEY` y `BREVO_REMITENTE` en `.env` | Enviado, **entregado, abierto, rebotado, bloqueado** |
| **Mailpit** (prueba local) | Por defecto, sin API key | Entregado en http://localhost:8025 |

Errores temporales (proveedor caído, sin red) se **reintentan** con espera creciente (30 s, 1, 2, 4… min);
errores definitivos (correo inválido, rebote) **no** se reintentan. Las réplicas compiten por la cola y una
**reserva atómica** garantiza que cada correo se envíe una sola vez.

## Publicar el entorno simulado en Internet (sin nube, sin tarjeta)

```bash
docker compose up -d
./scripts/publicar-tunel.sh          # muestra https://xxxx.trycloudflare.com
./scripts/publicar-tunel.sh detener
```

El tráfico entra por la red de Cloudflare (HTTPS) → contenedor `tunel` → balanceador Nginx → réplicas.
No se abre ningún puerto en el router. La URL es temporal (cambia al reiniciar el túnel).

## Kubernetes y Google Cloud (alternativa posterior para producción)

Preparados y validados automáticamente en el CI; **no están desplegados** (todo el sistema se ejecuta en el
entorno simulado con Docker Compose y se publica con el túnel de Cloudflare).

```bash
kubectl apply -k k8s/base               # kind / minikube / Docker Desktop
kubectl apply -k k8s/overlays/gke       # GKE + Cloud SQL

cd infra/terraform
cp terraform.tfvars.example terraform.tfvars
terraform init && terraform plan        # VPC, subredes, firewall, NAT, GKE, Cloud SQL HA, Storage, Armor
```

## Desarrollo y pruebas

```bash
./mvnw test          # 81 pruebas con H2 en memoria (no requiere MySQL)
```

Incluyen sondas de salud, métricas de Prometheus, Circuit Breaker y failover del asistente de IA, seguridad por roles y reportes.

## Estructura

```
├── Dockerfile · docker-compose.yml · .env.example
├── src/                      código de la aplicación (Spring Boot)
├── infra/nginx               balanceador de carga
├── infra/mysql               replicación, usuarios técnicos y respaldos
├── infra/drp                 failover de la base de datos
├── infra/terraform           infraestructura en Google Cloud
├── k8s/                      manifiestos de Kubernetes (base, overlay GKE, monitoreo)
├── monitoreo/                Prometheus, alertas, Grafana, Alloy
├── scripts/                  demo, carga, autoescalado y DRP
└── docs/                     informe técnico y guía de sustentación
```

## Alcance

Del sistema original se retiraron los módulos de otros cursos que no exige la rúbrica de Servicios Cloud
(IoT/sensores con ESP32 y MQTT, automatizaciones con Make/Telegram, catálogo AR y recorrido VR) y el despliegue
en Render. Se mantienen ventas, inventario, clientes, usuarios, reportes y el asistente de IA (opcional: requiere
`GROQ_API_KEY` o `GEMINI_API_KEY`).
