terraform {
  required_version = ">= 1.6"
  required_providers {
    google      = { source = "hashicorp/google", version = "~> 6.10" }
    google-beta = { source = "hashicorp/google-beta", version = "~> 6.10" }
    random      = { source = "hashicorp/random", version = "~> 3.6" }
  }
  backend "gcs" {} # terraform init -backend-config="bucket=<state-bucket>" -backend-config="prefix=millos/<env>"
}

provider "google" {
  project = var.project_id
  region  = var.region
}
provider "google-beta" {
  project = var.project_id
  region  = var.region
}
