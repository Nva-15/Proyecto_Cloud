variable "proyecto" {
  description = "ID del proyecto de Google Cloud"
  type        = string
}

variable "region" {
  description = "Region principal. southamerica-west1 (Santiago) es la region de GCP con menor latencia a Lima"
  type        = string
  default     = "southamerica-west1"
}

variable "region_dr" {
  description = "Region de recuperacion ante desastres (replica de la base de datos)"
  type        = string
  default     = "southamerica-east1"
}

variable "nombre" {
  description = "Prefijo de los recursos"
  type        = string
  default     = "panaderia"
}

variable "tipo_maquina_nodos" {
  description = "Tipo de maquina de los nodos de GKE (2 vCPU, 8 GB)"
  type        = string
  default     = "e2-standard-2"
}

variable "nodos_min_por_zona" {
  type    = number
  default = 1
}

variable "nodos_max_por_zona" {
  type    = number
  default = 2
}

variable "tier_cloud_sql" {
  description = "Tamano de Cloud SQL: 2 vCPU y 4 GB de RAM"
  type        = string
  default     = "db-custom-2-4096"
}

variable "redes_admin_autorizadas" {
  description = "CIDR desde donde el equipo puede usar kubectl contra el plano de control"
  type        = list(string)
  default     = ["0.0.0.0/0"]
}

variable "correo_alertas" {
  description = "Correo que recibe las alertas de Cloud Monitoring"
  type        = string
  default     = ""
}
