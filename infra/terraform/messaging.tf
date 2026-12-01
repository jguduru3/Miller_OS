# The server key that encrypts mills' WhatsApp/SMS API keys (AES-256-GCM in the app). Generated here, kept only in
# Secret Manager, read by the API (saving keys) and the worker (scheduled sends). Rotating it makes stored keys
# unreadable: mills then re-enter their API keys.
resource "random_bytes" "secrets_key" {
  length = 32
}

resource "google_secret_manager_secret" "secrets_key" {
  secret_id = "millos-secrets-key"
  replication {
    user_managed {
      replicas { location = var.region }
    }
  }
}

resource "google_secret_manager_secret_version" "secrets_key" {
  secret      = google_secret_manager_secret.secrets_key.id
  secret_data = random_bytes.secrets_key.base64
}

resource "google_secret_manager_secret_iam_member" "api_reads_secrets_key" {
  secret_id = google_secret_manager_secret.secrets_key.id
  role      = "roles/secretmanager.secretAccessor"
  member    = "serviceAccount:${google_service_account.api.email}"
}

resource "google_secret_manager_secret_iam_member" "worker_reads_secrets_key" {
  secret_id = google_secret_manager_secret.secrets_key.id
  role      = "roles/secretmanager.secretAccessor"
  member    = "serviceAccount:${google_service_account.worker.email}"
}
