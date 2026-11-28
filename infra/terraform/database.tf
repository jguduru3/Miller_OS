resource "google_sql_database_instance" "pg" {
  name                = "millos-pg-${var.env}"
  database_version    = "POSTGRES_16"
  region              = var.region
  deletion_protection = true
  depends_on          = [google_service_networking_connection.psa]

  settings {
    tier                        = var.db_tier
    edition                     = "ENTERPRISE"
    availability_type           = "REGIONAL" # synchronous standby in a second zone, automatic failover
    disk_type                   = "PD_SSD"
    disk_autoresize             = true
    deletion_protection_enabled = true
    user_labels                 = local.labels

    ip_configuration {
      ipv4_enabled    = false
      private_network = google_compute_network.vpc.id
      ssl_mode        = "ENCRYPTED_ONLY"
    }
    backup_configuration {
      enabled                        = true
      point_in_time_recovery_enabled = true
      transaction_log_retention_days = 7
      start_time                     = "20:30" # 02:00 IST
      backup_retention_settings { retained_backups = 30 }
    }
    maintenance_window {
      day  = 7
      hour = 21 # Sunday 02:30 IST
    }
    insights_config {
      query_insights_enabled  = true
      record_application_tags = true
    }
    database_flags {
      name  = "cloudsql.iam_authentication"
      value = "on"
    }
    database_flags {
      name  = "max_connections"
      value = "400"
    }
    database_flags {
      name  = "log_min_duration_statement"
      value = "500"
    }
  }
}

resource "google_sql_database" "millos" {
  name     = "millos"
  instance = google_sql_database_instance.pg.name
}

# Services log in with IAM (no passwords). After the first Flyway run, grant roles once:
#   GRANT millos_app TO "millos-api@PROJECT.iam";  GRANT millos_platform TO "millos-worker@PROJECT.iam";
resource "google_sql_user" "api" {
  name     = trimsuffix(google_service_account.api.email, ".gserviceaccount.com")
  instance = google_sql_database_instance.pg.name
  type     = "CLOUD_IAM_SERVICE_ACCOUNT"
}
resource "google_sql_user" "worker" {
  name     = trimsuffix(google_service_account.worker.email, ".gserviceaccount.com")
  instance = google_sql_database_instance.pg.name
  type     = "CLOUD_IAM_SERVICE_ACCOUNT"
}

# Migration owner (Flyway) password lives only in Secret Manager.
resource "random_password" "owner" {
  length  = 32
  special = false
}
resource "google_sql_user" "owner" {
  name     = "millos_owner"
  instance = google_sql_database_instance.pg.name
  password = random_password.owner.result
}
resource "google_secret_manager_secret" "owner_password" {
  secret_id = "millos-db-owner-password"
  replication {
    user_managed {
      replicas { location = var.region }
    }
  }
}
resource "google_secret_manager_secret_version" "owner_password" {
  secret      = google_secret_manager_secret.owner_password.id
  secret_data = random_password.owner.result
}
resource "google_secret_manager_secret_iam_member" "worker_reads_owner" {
  secret_id = google_secret_manager_secret.owner_password.id
  role      = "roles/secretmanager.secretAccessor"
  member    = "serviceAccount:${google_service_account.worker.email}"
}
