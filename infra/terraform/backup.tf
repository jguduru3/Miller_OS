# Off-region backups. Cloud SQL's own backups (database.tf) live with the instance: they cover a bad deploy or a lost zone,
# but not losing the region or the project, or someone deleting the instance with its backups. So every night a full
# logical export also goes to a bucket in another region, kept 35 days and versioned, readable only by the restore path.

resource "google_storage_bucket" "db_exports" {
  name                        = "${var.project_id}-millos-db-exports"
  location                    = var.backup_region
  storage_class               = "NEARLINE"
  uniform_bucket_level_access = true
  public_access_prevention    = "enforced"
  labels                      = local.labels
  # The export keeps one name; each night's file becomes a new version and older ones are kept 35 days. (A bucket
  # retention policy cannot be combined with versioning, so protection against deletion comes from soft delete.)
  versioning { enabled = true }
  soft_delete_policy { retention_duration_seconds = 35 * 24 * 3600 } # deleted or overwritten files recoverable for 35 days
  lifecycle_rule {
    condition {
      days_since_noncurrent_time = 35
      with_state                 = "ARCHIVED"
    }
    action { type = "Delete" }
  }
}

# The Cloud SQL instance writes the export file itself.
resource "google_storage_bucket_iam_member" "sql_writes_exports" {
  bucket = google_storage_bucket.db_exports.name
  role   = "roles/storage.objectCreator"
  member = "serviceAccount:${google_sql_database_instance.pg.service_account_email_address}"
}

# The scheduler may start an export and nothing else.
resource "google_project_iam_custom_role" "sql_exporter" {
  role_id     = "millosSqlExporter"
  title       = "MillOS nightly database export"
  permissions = ["cloudsql.instances.export"]
}
resource "google_service_account" "backup" {
  account_id   = "millos-backup"
  display_name = "MillOS nightly export"
}
resource "google_project_iam_member" "backup_exports" {
  project = var.project_id
  role    = google_project_iam_custom_role.sql_exporter.id
  member  = "serviceAccount:${google_service_account.backup.email}"
}

# 03:30 IST, after Cloud SQL's own backup (02:00) and the nightly integrity check (02:30).
resource "google_cloud_scheduler_job" "db_export" {
  name        = "millos-db-export"
  region      = var.region
  schedule    = "30 3 * * *"
  time_zone   = "Asia/Kolkata"
  description = "Nightly full export of the MillOS database to the off-region bucket"
  retry_config { retry_count = 3 }
  http_target {
    http_method = "POST"
    uri         = "https://sqladmin.googleapis.com/v1/projects/${var.project_id}/instances/${google_sql_database_instance.pg.name}/export"
    headers     = { "Content-Type" = "application/json" }
    body = base64encode(jsonencode({
      exportContext = {
        fileType  = "SQL"
        uri       = "gs://${google_storage_bucket.db_exports.name}/millos-nightly.sql.gz"
        databases = [google_sql_database.millos.name]
      }
    }))
    oauth_token {
      service_account_email = google_service_account.backup.email
      scope                 = "https://www.googleapis.com/auth/cloud-platform"
    }
  }
}
