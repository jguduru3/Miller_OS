# Domain events from the transactional outbox -> Pub/Sub -> BigQuery (analytics, dashboards, AI training data).
resource "google_pubsub_topic" "events" {
  name                       = "millos-events"
  message_retention_duration = "604800s"
  labels                     = local.labels
}
resource "google_bigquery_dataset" "analytics" {
  dataset_id = "millos_${var.env}"
  location   = var.region
  labels     = local.labels
}
resource "google_bigquery_table" "events" {
  dataset_id          = google_bigquery_dataset.analytics.dataset_id
  table_id            = "events"
  deletion_protection = true
  time_partitioning {
    type  = "DAY"
    field = "publish_time"
  }
  clustering = ["subscription_name"]
  schema = jsonencode([
    { name = "subscription_name", type = "STRING" }, { name = "message_id", type = "STRING" },
    { name = "publish_time", type = "TIMESTAMP" }, { name = "data", type = "JSON" }, { name = "attributes", type = "JSON" }
  ])
}
data "google_project" "this" {}
resource "google_bigquery_dataset_iam_member" "pubsub_writer" {
  dataset_id = google_bigquery_dataset.analytics.dataset_id
  role       = "roles/bigquery.dataEditor"
  member     = "serviceAccount:service-${data.google_project.this.number}@gcp-sa-pubsub.iam.gserviceaccount.com"
}
resource "google_pubsub_subscription" "to_bigquery" {
  name                    = "millos-events-to-bq"
  topic                   = google_pubsub_topic.events.id
  enable_message_ordering = true
  bigquery_config {
    table          = "${var.project_id}.${google_bigquery_dataset.analytics.dataset_id}.${google_bigquery_table.events.table_id}"
    write_metadata = true
  }
  depends_on = [google_bigquery_dataset_iam_member.pubsub_writer]
}
# Notifications (WhatsApp/SMS/email) and alerting consumers subscribe separately.
resource "google_pubsub_subscription" "notifications" {
  name                       = "millos-events-notifications"
  topic                      = google_pubsub_topic.events.id
  enable_message_ordering    = true
  ack_deadline_seconds       = 30
  filter                     = "attributes.event_type = \"qc.tested\" OR attributes.event_type = \"cmr.delivered\" OR attributes.event_type = \"weighment.recorded\""
  dead_letter_policy {
    dead_letter_topic     = google_pubsub_topic.dead_letter.id
    max_delivery_attempts = 10
  }
}
resource "google_pubsub_topic" "dead_letter" { name = "millos-events-dlq" }

resource "google_storage_bucket" "documents" {
  name                        = "${var.project_id}-millos-documents"
  location                    = var.region
  uniform_bucket_level_access = true
  public_access_prevention    = "enforced"
  versioning { enabled = true }
  lifecycle_rule {
    condition { age = 365 }
    action {
      type          = "SetStorageClass"
      storage_class = "COLDLINE"
    }
  }
}
