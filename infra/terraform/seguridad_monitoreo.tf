# =====================================================================
#  Cloud Armor (WAF) delante del balanceador + monitoreo y alertas
# =====================================================================
resource "google_compute_security_policy" "armor" {
  name        = "${var.nombre}-cloud-armor"
  description = "WAF: bloquea inyeccion SQL / XSS y limita peticiones por IP"

  rule {
    action      = "deny(403)"
    priority    = 1000
    description = "Inyeccion SQL"
    match {
      expr { expression = "evaluatePreconfiguredWaf('sqli-v33-stable', {'sensitivity': 1})" }
    }
  }

  rule {
    action      = "deny(403)"
    priority    = 1001
    description = "Cross-site scripting"
    match {
      expr { expression = "evaluatePreconfiguredWaf('xss-v33-stable', {'sensitivity': 1})" }
    }
  }

  rule {
    action      = "throttle"
    priority    = 2000
    description = "Throttling: maximo 300 peticiones por minuto por IP"
    match {
      versioned_expr = "SRC_IPS_V1"
      config { src_ip_ranges = ["*"] }
    }
    rate_limit_options {
      conform_action = "allow"
      exceed_action  = "deny(429)"
      enforce_on_key = "IP"
      rate_limit_threshold {
        count        = 300
        interval_sec = 60
      }
    }
  }

  rule {
    action   = "allow"
    priority = 2147483647
    match {
      versioned_expr = "SRC_IPS_V1"
      config { src_ip_ranges = ["*"] }
    }
    description = "Regla por defecto"
  }
}

# Verificacion de disponibilidad desde varias regiones del mundo (cada minuto)
resource "google_monitoring_uptime_check_config" "app" {
  display_name = "${var.nombre}-disponibilidad"
  timeout      = "10s"
  period       = "60s"

  http_check {
    path         = "/login"
    port         = 80
    validate_ssl = false
  }
  monitored_resource {
    type = "uptime_url"
    labels = {
      project_id = var.proyecto
      host       = google_compute_global_address.ip_publica.address
    }
  }
}

resource "google_monitoring_notification_channel" "correo" {
  count        = var.correo_alertas == "" ? 0 : 1
  display_name = "Equipo Panaderia"
  type         = "email"
  labels       = { email_address = var.correo_alertas }
}

resource "google_monitoring_alert_policy" "caida" {
  display_name = "${var.nombre} - sitio no disponible"
  combiner     = "OR"
  conditions {
    display_name = "La verificacion de disponibilidad falla"
    condition_threshold {
      filter          = "metric.type=\"monitoring.googleapis.com/uptime_check/check_passed\" AND resource.type=\"uptime_url\" AND metric.label.check_id=\"${google_monitoring_uptime_check_config.app.uptime_check_id}\""
      comparison      = "COMPARISON_GT"
      threshold_value = 1
      duration        = "120s"
      aggregations {
        alignment_period     = "60s"
        per_series_aligner   = "ALIGN_NEXT_OLDER"
        cross_series_reducer = "REDUCE_COUNT_FALSE"
        group_by_fields      = ["resource.label.host"]
      }
    }
  }
  notification_channels = google_monitoring_notification_channel.correo[*].id
}

resource "google_monitoring_alert_policy" "cloud_sql_cpu" {
  display_name = "${var.nombre} - CPU de Cloud SQL alta"
  combiner     = "OR"
  conditions {
    display_name = "CPU > 80 % durante 5 minutos"
    condition_threshold {
      filter          = "resource.type=\"cloudsql_database\" AND metric.type=\"cloudsql.googleapis.com/database/cpu/utilization\""
      comparison      = "COMPARISON_GT"
      threshold_value = 0.8
      duration        = "300s"
      aggregations {
        alignment_period   = "60s"
        per_series_aligner = "ALIGN_MEAN"
      }
    }
  }
  notification_channels = google_monitoring_notification_channel.correo[*].id
}
