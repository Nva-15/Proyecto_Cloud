terraform {
  required_version = ">= 1.6"
  required_providers {
    google = {
      source  = "hashicorp/google"
      version = "~> 6.40"
    }
    random = {
      source  = "hashicorp/random"
      version = "~> 3.6"
    }
  }
  # Estado remoto compartido por el equipo (crear el bucket antes):
  # backend "gcs" {
  #   bucket = "panaderia-tfstate"
  #   prefix = "produccion"
  # }
}

provider "google" {
  project = var.proyecto
  region  = var.region
}
