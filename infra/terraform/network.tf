resource "google_compute_network" "vpc" {
  name                    = "millos-${var.env}"
  auto_create_subnetworks = false
}
resource "google_compute_subnetwork" "run" {
  name                     = "millos-run-${var.env}"
  network                  = google_compute_network.vpc.id
  region                   = var.region
  ip_cidr_range            = "10.10.0.0/24"
  private_ip_google_access = true
}
# Private service access so Cloud SQL has only a private IP.
resource "google_compute_global_address" "psa" {
  name          = "millos-psa-${var.env}"
  purpose       = "VPC_PEERING"
  address_type  = "INTERNAL"
  prefix_length = 20
  network       = google_compute_network.vpc.id
}
resource "google_service_networking_connection" "psa" {
  network                 = google_compute_network.vpc.id
  service                 = "servicenetworking.googleapis.com"
  reserved_peering_ranges = [google_compute_global_address.psa.name]
}
