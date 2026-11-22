# =====================================================================
#  Topologia de red: VPC propia con subredes publica y privadas
#
#  subred-publica      10.10.1.0/24   bastion (acceso administrativo por IAP)
#  subred-app          10.10.2.0/24   nodos de GKE (privados, sin IP publica)
#     pods             10.20.0.0/16   (rango secundario)
#     servicios        10.30.0.0/20   (rango secundario)
#  rango-datos         10.10.16.0/20  Cloud SQL con IP privada (Private Service Access)
#  El trafico de usuarios entra SOLO por el balanceador HTTP(S) global (IP anycast).
# =====================================================================
resource "google_compute_network" "vpc" {
  name                    = "${var.nombre}-vpc"
  auto_create_subnetworks = false
  routing_mode            = "REGIONAL"
}

resource "google_compute_subnetwork" "publica" {
  name          = "${var.nombre}-subred-publica"
  ip_cidr_range = "10.10.1.0/24"
  region        = var.region
  network       = google_compute_network.vpc.id
}

resource "google_compute_subnetwork" "app" {
  name                     = "${var.nombre}-subred-app"
  ip_cidr_range            = "10.10.2.0/24"
  region                   = var.region
  network                  = google_compute_network.vpc.id
  private_ip_google_access = true # los nodos privados llegan a APIs de Google sin salir a Internet

  secondary_ip_range {
    range_name    = "pods"
    ip_cidr_range = "10.20.0.0/16"
  }
  secondary_ip_range {
    range_name    = "servicios"
    ip_cidr_range = "10.30.0.0/20"
  }

  log_config {
    aggregation_interval = "INTERVAL_5_MIN"
    flow_sampling        = 0.5
  }
}

# rango reservado para servicios administrados con IP privada (Cloud SQL) = subred de datos
resource "google_compute_global_address" "rango_datos" {
  name          = "${var.nombre}-rango-datos"
  purpose       = "VPC_PEERING"
  address_type  = "INTERNAL"
  address       = "10.10.16.0"
  prefix_length = 20
  network       = google_compute_network.vpc.id
}

resource "google_service_networking_connection" "datos" {
  network                 = google_compute_network.vpc.id
  service                 = "servicenetworking.googleapis.com"
  reserved_peering_ranges = [google_compute_global_address.rango_datos.name]
}

# Salida a Internet de los nodos privados (API de IA, actualizaciones) sin IP publica: Cloud NAT
resource "google_compute_router" "router" {
  name    = "${var.nombre}-router"
  region  = var.region
  network = google_compute_network.vpc.id
}

resource "google_compute_router_nat" "nat" {
  name                               = "${var.nombre}-nat"
  router                             = google_compute_router.router.name
  region                             = var.region
  nat_ip_allocate_option             = "AUTO_ONLY"
  source_subnetwork_ip_ranges_to_nat = "LIST_OF_SUBNETWORKS"
  subnetwork {
    name                    = google_compute_subnetwork.app.id
    source_ip_ranges_to_nat = ["ALL_IP_RANGES"]
  }
  log_config {
    enable = true
    filter = "ERRORS_ONLY"
  }
}

# =====================================================================
#  Reglas de firewall (por defecto GCP niega todo el trafico entrante)
# =====================================================================
resource "google_compute_firewall" "health_checks" {
  name          = "${var.nombre}-permitir-health-checks"
  network       = google_compute_network.vpc.id
  description   = "Sondas del balanceador de Google hacia los pods (NEG) en el puerto de la app"
  direction     = "INGRESS"
  priority      = 1000
  source_ranges = ["35.191.0.0/16", "130.211.0.0/22"]
  allow {
    protocol = "tcp"
    ports    = ["8081"]
  }
}

resource "google_compute_firewall" "iap_ssh" {
  name          = "${var.nombre}-permitir-iap-ssh"
  network       = google_compute_network.vpc.id
  description   = "SSH al bastion solo a traves de Identity-Aware Proxy (sin exponer el puerto 22)"
  direction     = "INGRESS"
  source_ranges = ["35.235.240.0/20"]
  target_tags   = ["bastion"]
  allow {
    protocol = "tcp"
    ports    = ["22"]
  }
}

resource "google_compute_firewall" "interno" {
  name          = "${var.nombre}-permitir-interno"
  network       = google_compute_network.vpc.id
  description   = "Trafico entre subredes privadas de la VPC"
  direction     = "INGRESS"
  source_ranges = ["10.10.0.0/16", "10.20.0.0/16"]
  allow { protocol = "tcp" }
  allow { protocol = "udp" }
  allow { protocol = "icmp" }
}

resource "google_compute_firewall" "denegar_todo" {
  name          = "${var.nombre}-denegar-entrante"
  network       = google_compute_network.vpc.id
  description   = "Regla explicita de ultimo recurso: todo lo demas se niega y se registra"
  direction     = "INGRESS"
  priority      = 65000
  source_ranges = ["0.0.0.0/0"]
  deny { protocol = "all" }
  log_config { metadata = "INCLUDE_ALL_METADATA" }
}

# IP publica estatica del balanceador (la referencia el Ingress del overlay gke)
resource "google_compute_global_address" "ip_publica" {
  name = "${var.nombre}-ip"
}
