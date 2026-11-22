# =====================================================================
#  Almacenamiento: Cloud SQL para MySQL (relacional, PaaS) + Cloud Storage
# =====================================================================
resource "random_password" "db" {
  length  = 24
  special = false
}

resource "google_sql_database_instance" "principal" {
  name                = "${var.nombre}-mysql"
  database_version    = "MYSQL_8_4"
  region              = var.region
  deletion_protection = true
  depends_on          = [google_service_networking_connection.datos]

  settings {
    tier              = var.tier_cloud_sql
    edition           = "ENTERPRISE"
    availability_type = "REGIONAL" # ALTA DISPONIBILIDAD: instancia en espera en otra zona y failover automatico
    disk_type         = "PD_SSD"
    disk_size         = 20
    disk_autoresize   = true # el almacenamiento crece solo (elasticidad de disco)

    ip_configuration {
      ipv4_enabled    = false # SIN IP publica: solo accesible desde la VPC
      private_network = google_compute_network.vpc.id
      ssl_mode        = "ENCRYPTED_ONLY"
    }

    backup_configuration {
      enabled                        = true
      binary_log_enabled             = true    # recuperacion a un punto en el tiempo (PITR)
      start_time                     = "08:00" # 03:00 hora de Lima
      transaction_log_retention_days = 7
      backup_retention_settings {
        retained_backups = 14
      }
    }

    maintenance_window {
      day  = 7
      hour = 8
    }

    insights_config {
      query_insights_enabled = true
    }

    database_flags {
      name  = "max_connections"
      value = "300"
    }
  }
}

# Replica de lectura en OTRA REGION: base de la recuperacion ante desastres regional
resource "google_sql_database_instance" "replica_dr" {
  name                 = "${var.nombre}-mysql-dr"
  database_version     = "MYSQL_8_4"
  region               = var.region_dr
  master_instance_name = google_sql_database_instance.principal.name
  deletion_protection  = true

  replica_configuration {
    failover_target = false
  }

  settings {
    tier              = var.tier_cloud_sql
    edition           = "ENTERPRISE"
    availability_type = "ZONAL"
    disk_autoresize   = true
    ip_configuration {
      ipv4_enabled    = false
      private_network = google_compute_network.vpc.id
      ssl_mode        = "ENCRYPTED_ONLY"
    }
  }
}

resource "google_sql_database" "app" {
  name     = "panaderia_los_andes"
  instance = google_sql_database_instance.principal.name
  charset  = "utf8mb4"
}

resource "google_sql_user" "app" {
  name     = "panaderia"
  instance = google_sql_database_instance.principal.name
  password = random_password.db.result
}

# La contrasena se guarda en Secret Manager, nunca en el repositorio
resource "google_secret_manager_secret" "db_password" {
  secret_id = "${var.nombre}-db-password"
  replication {
    auto {}
  }
}

resource "google_secret_manager_secret_version" "db_password" {
  secret      = google_secret_manager_secret.db_password.id
  secret_data = random_password.db.result
}

# Cloud Storage: exportaciones de la base de datos y reportes (almacenamiento de objetos)
resource "google_storage_bucket" "respaldos" {
  name                        = "${var.proyecto}-${var.nombre}-respaldos"
  location                    = "SOUTHAMERICA-WEST1"
  storage_class               = "STANDARD"
  uniform_bucket_level_access = true
  public_access_prevention    = "enforced"

  versioning { enabled = true } # protege contra borrados o sobrescrituras accidentales

  lifecycle_rule {
    condition { age = 30 }
    action {
      type          = "SetStorageClass"
      storage_class = "NEARLINE" # los respaldos viejos pasan a un almacenamiento mas barato
    }
  }
  lifecycle_rule {
    condition { age = 365 }
    action { type = "Delete" }
  }
}
