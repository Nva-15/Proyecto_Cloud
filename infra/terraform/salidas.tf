output "ip_publica" {
  description = "IP del balanceador HTTP(S) global (apuntar el dominio aqui)"
  value       = google_compute_global_address.ip_publica.address
}

output "cloud_sql_ip_privada" {
  description = "Reemplazar CLOUD_SQL_IP_PRIVADA en k8s/overlays/gke"
  value       = google_sql_database_instance.principal.private_ip_address
}

output "registro_imagenes" {
  value = "${var.region}-docker.pkg.dev/${var.proyecto}/${google_artifact_registry_repository.imagenes.repository_id}"
}

output "conectar_kubectl" {
  value = "gcloud container clusters get-credentials ${google_container_cluster.gke.name} --region ${var.region} --project ${var.proyecto}"
}

output "bucket_respaldos" {
  value = google_storage_bucket.respaldos.url
}
