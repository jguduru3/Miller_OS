output "api_ip" { value = google_compute_global_address.api.address }
output "db_connection_name" { value = google_sql_database_instance.pg.connection_name }
output "events_topic" { value = google_pubsub_topic.events.id }
output "analytics_dataset" { value = google_bigquery_dataset.analytics.dataset_id }
