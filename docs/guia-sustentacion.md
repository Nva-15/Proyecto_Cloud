# Guía de la demostración práctica (Semana 18)

Duración sugerida: 12–15 minutos de demo. **En la nube (Oracle):** usar `http://IP_PUBLICA` y ejecutar los
scripts por SSH en `/opt/panaderia`; Grafana y Prometheus por túnel SSH (ver `docs/despliegue-oracle.md`).
**En local (plan B):** preparar **antes** de la clase. Para que el docente abra la app desde su celular,
publicar el entorno con `./scripts/publicar-tunel.sh` (URL `https://…trycloudflare.com`; mostrarla como QR):

```bash
cp .env.example .env              # una sola vez
docker compose up -d --build      # 3-5 min la primera vez
docker compose ps                 # todo "healthy"
```

Abrir 3 pestañas: **http://localhost** (app), **http://localhost:3000** (Grafana, admin / `GRAFANA_PASSWORD`)
y **http://localhost:9090/alerts** (Prometheus). Tener 2 terminales listas.

| # | Qué se muestra | Comando / acción | Criterio de la rúbrica |
|---|---|---|---|
| 1 | Arquitectura y redes | `docker compose ps` y `docker network ls`; explicar el diagrama del informe | C1, C3 |
| 2 | Balanceo de carga | Recargar la página de inicio: la tarjeta **"Instancia que atiende"** cambia. O: `curl -sI localhost/login \| grep X-Servido` varias veces | C2, C4 |
| 3 | Red privada | `curl -s -o /dev/null -w "%{http_code}" localhost/actuator/health` → **404** (no se publica). MySQL no tiene puerto publicado | C3 |
| 4 | Sesión compartida | Iniciar sesión y recargar varias veces: no pide login aunque cambie la réplica | C4 |
| 5 | **Tolerancia a fallos** | `./scripts/demo-failover.sh` → 300 peticiones, 0 errores con una réplica apagada; ver la alerta `ReplicaCaida` en Prometheus y la caída en Grafana | C4, C5 |
| 6 | Replicación de datos | Registrar una venta en la app y consultarla en la réplica: `docker compose exec db-replica sh -c 'mysql -uroot -p"$MYSQL_ROOT_PASSWORD" -e "select count(*) from panaderia_los_andes.ventas"'` | C4 |
| 7 | **Monitoreo en tiempo real** | Grafana: réplicas, CPU, memoria, peticiones por réplica, almacenamiento de la BD, logs de Loki | C3, C5 |
| 8 | **Elasticidad** | Terminal 1: `./scripts/autoescalar.sh` · Terminal 2: `./scripts/prueba-carga.sh` → ver en Grafana cómo pasa de 2 a 4-5 réplicas y luego vuelve a 2 | C3 |
| 9 | DRP: respaldo y restauración | `./scripts/respaldo-ahora.sh` y `./scripts/restaurar-respaldo.sh` | C4 |
| 10 | DRP: caída de la BD primaria | `docker compose stop db-primaria` → alerta `BaseDeDatosCaida` → `./scripts/promover-replica.sh` → la app vuelve en ~30 s | C4 |
| 10b | **Procesamiento asíncrono** | Registrar una venta → responde al instante → el comprobante aparece en **Mailpit** (http://localhost:8025) o en el Gmail real con Brevo. `docker compose stop mailpit` → vender → en **Notificaciones** queda en *Error temporal* → `docker compose start mailpit` → se entrega solo | C4 |
| 11 | IaC para GCP | Recorrer `infra/terraform` (VPC, subredes, firewall, GKE, Cloud SQL HA) y `k8s/` (HPA, PDB, NetworkPolicy) | C1, C3, C4 |

Al terminar la demo, volver al estado inicial: `docker compose down -v && docker compose up -d`.

## Preguntas probables

* **¿Por qué no Spanner o Firestore?** Necesitamos transacciones ACID y *joins* para ventas y reportes; Spanner es para escala global y su costo mínimo no se justifica; Firestore obligaría a reescribir la capa de datos.
* **¿Qué pasa si se cae el balanceador?** En el entorno simulado es un punto único (se reinicia solo). En GCP el balanceador HTTP(S) es un servicio global administrado sin instancia única.
* **¿Por qué la sesión en MySQL y no *sticky sessions*?** Con *sticky sessions*, si cae la réplica el usuario pierde la sesión. Externalizarla hace a las réplicas intercambiables.
* **¿Cuál es el RPO/RTO?** Ver la tabla del DRP en el informe (sección 3.3).
* **¿El asistente puede ver datos de un cliente?** Solo el ADMIN, y solo por DNI exacto (herramienta `consultar_cliente`, de solo lectura). Devuelve compras, montos y estado del comprobante, con el DNI parcialmente oculto y sin teléfono, dirección ni correo. Al vendedor la herramienta ni siquiera se le ofrece al modelo, y además se vuelve a validar el rol al ejecutarla (defensa en profundidad).
* **¿Qué pasa si el correo del cliente no existe?** Con Brevo el envío se acepta, pero luego llega el evento *hardBounce* y el comprobante pasa a **Rebotado** con el motivo; en Notificaciones se corrige el correo y se reenvía.
* **¿Por qué no se duplican los correos con varias réplicas?** Cada correo se reserva con un `UPDATE` condicional: solo una réplica cambia la fila a ENVIANDO; además hay una clave de idempotencia única por venta.
* **¿Diferencia entre liveness y readiness?** Liveness: ¿hay que reiniciar el contenedor? Readiness: ¿puede recibir tráfico ahora (incluye la BD)?
* **¿Escalado vertical vs horizontal?** Vertical: más CPU/RAM a una instancia (límites, *tier* de Cloud SQL, VPA). Horizontal: más instancias (réplicas, HPA, Cluster Autoscaler).
