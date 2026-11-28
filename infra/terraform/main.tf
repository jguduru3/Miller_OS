locals {
  services = ["run.googleapis.com", "sqladmin.googleapis.com", "servicenetworking.googleapis.com", "compute.googleapis.com",
    "pubsub.googleapis.com", "bigquery.googleapis.com", "secretmanager.googleapis.com", "artifactregistry.googleapis.com",
    "cloudbuild.googleapis.com", "identitytoolkit.googleapis.com", "aiplatform.googleapis.com", "cloudscheduler.googleapis.com",
  "monitoring.googleapis.com", "logging.googleapis.com", "cloudtrace.googleapis.com", "cloudkms.googleapis.com"]
  labels = { app = "millos", env = var.env }
}

resource "google_project_service" "enabled" {
  for_each           = toset(local.services)
  service            = each.value
  disable_on_destroy = false
}

resource "google_artifact_registry_repository" "images" {
  repository_id = "millos"
  location      = var.region
  format        = "DOCKER"
  labels        = local.labels
}

# One identity per workload, least privilege.
resource "google_service_account" "api" {
  account_id   = "millos-api"
  display_name = "MillOS API (mill-facing, tenant-scoped DB role)"
}
resource "google_service_account" "worker" {
  account_id   = "millos-worker"
  display_name = "MillOS worker (outbox relay, platform admin, scheduled jobs)"
}

resource "google_project_iam_member" "api_roles" {
  for_each = toset(["roles/cloudsql.client", "roles/cloudsql.instanceUser", "roles/cloudtrace.agent", "roles/monitoring.metricWriter", "roles/logging.logWriter", "roles/aiplatform.user"])
  project  = var.project_id
  role     = each.value
  member   = "serviceAccount:${google_service_account.api.email}"
}
resource "google_project_iam_member" "worker_roles" {
  for_each = toset(["roles/cloudsql.client", "roles/cloudsql.instanceUser", "roles/pubsub.publisher", "roles/cloudtrace.agent", "roles/monitoring.metricWriter", "roles/logging.logWriter"])
  project  = var.project_id
  role     = each.value
  member   = "serviceAccount:${google_service_account.worker.email}"
}
