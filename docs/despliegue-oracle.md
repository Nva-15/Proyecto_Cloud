# Despliegue en Oracle Cloud (Always Free)

Entorno cloud **real y gratuito**: una VM ARM de Oracle Cloud Infrastructure (OCI) que ejecuta el stack completo
de `docker compose` (balanceador, réplicas, MySQL primaria + réplica, respaldos, Prometheus, Grafana, Loki).
Modelo **IaaS + contenedores**. La VM está encendida 24/7 y no se "duerme".

> Los recursos marcados como **"Always Free-eligible"** no generan cobro. No pasen la cuenta a
> "Pay As You Go" salvo que lo necesiten.

## 1. Red virtual (VCN) con subred pública y privada

Menú ☰ → **Networking → Virtual Cloud Networks → Start VCN Wizard → "Create VCN with Internet Connectivity"**.

| Campo | Valor |
|---|---|
| Nombre | `panaderia-vcn` |
| VCN CIDR | `10.0.0.0/16` |
| Subred pública | `10.0.0.0/24` |
| Subred privada | `10.0.1.0/24` |

El asistente crea automáticamente un **Internet Gateway** (subred pública), un **NAT Gateway** (salida de la
subred privada), un **Service Gateway**, las tablas de rutas y las **Security Lists**.

## 2. Firewall de la red (Security List)

**panaderia-vcn → Security Lists → "Default Security List for panaderia-vcn"** (la de la subred pública) →
**Add Ingress Rules**:

| Origen (Source CIDR) | Protocolo | Puerto destino | Para qué |
|---|---|---|---|
| `0.0.0.0/0` | TCP | **80** | Usuarios → balanceador Nginx |
| `TU_IP/32` (recomendado) o `0.0.0.0/0` | TCP | 22 | SSH de administración (ya existe; restringirlo a tu IP es más seguro) |

**No** abrir 3000 (Grafana), 9090 (Prometheus) ni 3306 (MySQL): se acceden solo por túnel SSH o no se publican.

## 3. Máquina virtual

Menú ☰ → **Compute → Instances → Create instance**.

| Campo | Valor |
|---|---|
| Nombre | `panaderia-vm` |
| Image | **Canonical Ubuntu 24.04** |
| Shape | **Ampere → VM.Standard.A1.Flex**, **4 OCPU y 24 GB** (Always Free-eligible) |
| Networking | `panaderia-vcn`, **subred pública**, *Assign a public IPv4 address* ✔ |
| SSH keys | **Generate a key pair for me** → *Save private key* (guardar el archivo `.key`) |
| Boot volume | 50 GB (por defecto) |

Si aparece **"Out of capacity"**: probar otro *Availability Domain*, bajar a 2 OCPU / 12 GB, o reintentar más tarde.

Opcional: en la VNIC, cambiar la IP pública a **Reserved** para que no cambie si se recrea la VM.

## 4. Conectarse e instalar

Desde la PC (PowerShell en Windows o terminal en Linux/Mac):

```bash
ssh -i ruta/al/archivo.key ubuntu@IP_PUBLICA
```

> En Windows, si dice que la llave tiene permisos demasiado abiertos: clic derecho → Propiedades → Seguridad →
> Opciones avanzadas → deshabilitar herencia y dejar solo a tu usuario.

Dentro de la VM:

```bash
curl -fsSL https://raw.githubusercontent.com/nva-15/proyecto_cloud/main/infra/oracle/instalar.sh | sudo bash
```

El script ([`infra/oracle/instalar.sh`](../infra/oracle/instalar.sh)) instala Docker, abre el puerto 80 en el firewall
de Ubuntu (las imágenes de Oracle traen `iptables` que rechaza todo salvo SSH), clona el repositorio en
`/opt/panaderia`, genera un `.env` con **contraseñas aleatorias**, levanta el stack y muestra al final la URL y
las credenciales. La primera vez tarda 5–10 minutos (compila la imagen para ARM).

Para **actualizar** después de cambios en GitHub, ejecutar el mismo comando: hace `git pull` y reconstruye.

## 5. Usar el sistema

| Qué | Cómo |
|---|---|
| Aplicación | `http://IP_PUBLICA` |
| Grafana / Prometheus | Túnel: `ssh -i llave.key -L 3000:localhost:3000 -L 9090:localhost:9090 ubuntu@IP_PUBLICA` y abrir `http://localhost:3000` |
| Scripts de la demo | Por SSH: `cd /opt/panaderia && ./scripts/demo-failover.sh` (igual con los demás) |
| Logs | `docker compose logs -f app` |
| Contraseñas | `sudo cat /opt/panaderia/.env` |

## 6. Seguridad en capas (para el informe, criterio 3)

| Capa | Dónde | Qué permite |
|---|---|---|
| 1. Security List de la VCN (firewall de red de OCI) | Subred pública | Solo TCP 80 y 22 desde Internet |
| 2. Firewall del sistema operativo (`iptables`) | VM | Solo 22 y 80; todo lo demás `REJECT` |
| 3. Redes Docker `internal` | Dentro de la VM | MySQL, la app y el monitoreo no tienen puertos publicados |
| 4. Nginx | Contenedor | Bloquea `/actuator`, limita peticiones por IP, cabeceras de seguridad |
| 5. Aplicación | Spring Security | Roles ADMIN / VENDEDOR, contraseñas BCrypt |

La **subred privada** (10.0.1.0/24, con NAT Gateway) queda preparada para separar la base de datos en otra VM
o en **MySQL HeatWave** si el sistema crece; hoy la separación de la capa de datos la dan las redes Docker internas.

```
Internet ──► Internet Gateway ──► Subred pública 10.0.0.0/24 [Security List: 80, 22]
                                     └── VM Ubuntu ARM (iptables: 80, 22)
                                           └── docker compose
                                                ├─ red-publica:    Nginx :80
                                                ├─ red-app:        app × 2..5        (internal)
                                                ├─ red-datos:      MySQL primaria + réplica + respaldo (internal)
                                                └─ red-monitoreo:  Prometheus, Loki, Grafana (internal; Grafana por túnel SSH)
            NAT Gateway ◄── Subred privada 10.0.1.0/24 (reservada para crecimiento)
```
