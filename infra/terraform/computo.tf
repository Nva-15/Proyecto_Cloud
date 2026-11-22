# =====================================================================
#  GKE regional y privado (3 zonas): el plano de control y los nodos estan
#  replicados en varias zonas -> tolera la caida de una zona completa.
# =====================================================================
resource "google_service_account" "nodos" {
  account_id   = "${var.nombre}-nodos-gke"
  display_name = "Cuenta de servicio minima de los nodos de GKE"
}

resource "google_project_iam_member" "nodos" {
  for_each = toset([
    "roles/logging.logWriter",
    "roles/monitoring.metricWriter",
    "roles/monitoring.viewer",
    "roles/artifactregistry.reader",
  ])
  project = var.proyecto
  role    = each.value
  member  = "serviceAccount:${google_service_account.nodos.email}"
}

resource "google_container_cluster" "gke" {
  name     = "${var.nombre}-gke"
  location = var.region # regional = alta disponibilidad del plano de control

  network    = google_compute_network.vpc.id
  subnetwork = google_compute_subnetwork.app.id

  remove_default_node_pool = true
  initial_node_count       = 1
  deletion_protection      = true

  ip_allocation_policy {
    cluster_secondary_range_name  = "pods"
    services_secondary_range_name = "servicios"
  }

  # nodos sin IP publica; plano de control accesible solo desde redes autorizadas
  private_cluster_config {
    enable_private_nodes    = true
    enable_private_endpoint = false
    master_ipv4_cidr_block  = "172.16.0.0/28"
  }
  master_authorized_networks_config {
    dynamic "cidr_blocks" {
      for_each = var.redes_admin_autorizadas
      content {
        cidr_block   = cidr_blocks.value
        display_name = "administracion"
      }
    }
  }

  datapath_provider = "ADVANCED_DATAPATH" # Dataplane V2: aplica las NetworkPolicy
  release_channel { channel = "REGULAR" }
  workload_identity_config { workload_pool = "${var.proyecto}.svc.id.goog" }

  # escalado vertical recomendado de pods (VPA) y autoescalado de nodos
  vertical_pod_autoscaling { enabled = true }

  # observabilidad administrada: Cloud Logging + Managed Service for Prometheus
  logging_config { enable_components = ["SYSTEM_COMPONENTS", "WORKLOADS"] }
  monitoring_config {
    enable_components = ["SYSTEM_COMPONENTS", "DEPLOYMENT", "HPA", "POD"]
    managed_prometheus { enabled = true }
  }

  maintenance_policy {
    recurring_window {
      start_time = "2025-01-01T07:00:00Z" # 02:00 hora de Lima
      end_time   = "2025-01-01T11:00:00Z"
      recurrence = "FREQ=WEEKLY;BYDAY=SU"
    }
  }
}

resource "google_container_node_pool" "principal" {
  name     = "principal"
  cluster  = google_container_cluster.gke.id
  location = var.region

  # Cluster Autoscaler: agrega o quita nodos cuando el HPA crea pods que no caben
  autoscaling {
    min_node_count  = var.nodos_min_por_zona
    max_node_count  = var.nodos_max_por_zona
    location_policy = "BALANCED"
  }

  management {
    auto_repair  = true # reemplaza nodos danados (autorecuperacion)
    auto_upgrade = true
  }

  upgrade_settings {
    max_surge       = 1
    max_unavailable = 0
  }

  node_config {
    machine_type    = var.tipo_maquina_nodos
    disk_size_gb    = 50
    disk_type       = "pd-balanced"
    service_account = google_service_account.nodos.email
    oauth_scopes    = ["https://www.googleapis.com/auth/cloud-platform"]
    labels          = { capa = "aplicacion" }
    tags            = ["gke-nodo"]
    shielded_instance_config {
      enable_secure_boot = true
    }
    workload_metadata_config { mode = "GKE_METADATA" }
  }
}

# Bastion en la subred publica (sin IP publica: se entra por IAP) para administracion
resource "google_compute_instance" "bastion" {
  name         = "${var.nombre}-bastion"
  machine_type = "e2-micro"
  zone         = "${var.region}-a"
  tags         = ["bastion"]

  boot_disk {
    initialize_params { image = "debian-cloud/debian-12" }
  }
  network_interface {
    subnetwork = google_compute_subnetwork.publica.id
  }
  shielded_instance_config { enable_secure_boot = true }
  metadata = { enable-oslogin = "TRUE" }
}

# Registro privado de imagenes Docker
resource "google_artifact_registry_repository" "imagenes" {
  location      = var.region
  repository_id = var.nombre
  format        = "DOCKER"
  description   = "Imagenes de la aplicacion Panaderia Los Andes"
  cleanup_policies {
    id     = "conservar-10-ultimas"
    action = "KEEP"
    most_recent_versions { keep_count = 10 }
  }
}
