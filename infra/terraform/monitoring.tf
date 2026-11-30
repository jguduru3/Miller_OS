resource "google_monitoring_notification_channel" "email" {
  display_name = "MillOS on-call"
  type         = "email"
  labels       = { email_address = var.alert_email }
}

resource "google_monitoring_alert_policy" "api_5xx" {
  display_name = "MillOS API 5xx above 1%"
  combiner     = "OR"
  conditions {
    display_name = "5xx ratio"
    condition_monitoring_query_language {
      duration = "300s"
      query    = <<-MQL
        fetch cloud_run_revision
        | metric 'run.googleapis.com/request_count'
        | filter resource.service_name == 'millos-api'
        | align rate(1m)
        | group_by [], [errors: sum(if(metric.response_code_class == '5xx', val(), 0)), total: sum(val())]
        | value [ratio: errors / total]
        | condition ratio > 0.01
      MQL
    }
  }
  notification_channels = [google_monitoring_notification_channel.email.id]
}

resource "google_monitoring_alert_policy" "api_latency" {
  display_name = "MillOS API p95 latency above 800 ms"
  combiner     = "OR"
  conditions {
    display_name = "p95 latency"
    condition_threshold {
      filter          = "resource.type = \"cloud_run_revision\" AND resource.labels.service_name = \"millos-api\" AND metric.type = \"run.googleapis.com/request_latencies\""
      comparison      = "COMPARISON_GT"
      threshold_value = 800
      duration        = "300s"
      aggregations {
        alignment_period   = "60s"
        per_series_aligner = "ALIGN_PERCENTILE_95"
      }
    }
  }
  notification_channels = [google_monitoring_notification_channel.email.id]
}

resource "google_monitoring_alert_policy" "db_cpu" {
  display_name = "Cloud SQL CPU above 80%"
  combiner     = "OR"
  conditions {
    display_name = "db cpu"
    condition_threshold {
      filter          = "resource.type = \"cloudsql_database\" AND metric.type = \"cloudsql.googleapis.com/database/cpu/utilization\""
      comparison      = "COMPARISON_GT"
      threshold_value = 0.8
      duration        = "600s"
      aggregations {
        alignment_period   = "60s"
        per_series_aligner = "ALIGN_MEAN"
      }
    }
  }
  notification_channels = [google_monitoring_notification_channel.email.id]
}

# ---- Added for production readiness: capacity, availability, data integrity, backups, event delivery ----

resource "google_monitoring_alert_policy" "db_disk" {
  display_name = "Cloud SQL disk above 80%"
  combiner     = "OR"
  conditions {
    display_name = "disk utilisation"
    condition_threshold {
      filter          = "resource.type = \"cloudsql_database\" AND metric.type = \"cloudsql.googleapis.com/database/disk/utilization\""
      comparison      = "COMPARISON_GT"
      threshold_value = 0.8
      duration        = "900s"
      aggregations {
        alignment_period   = "300s"
        per_series_aligner = "ALIGN_MEAN"
      }
    }
  }
  documentation { content = "Disk grows automatically, but a sudden rise means runaway data (check the outbox backlog). See docs/runbook-gcp.md, 'Database disk'." }
  notification_channels = [google_monitoring_notification_channel.email.id]
}

resource "google_monitoring_alert_policy" "db_connections" {
  display_name = "Cloud SQL connections above 80% of max_connections"
  combiner     = "OR"
  conditions {
    display_name = "backends"
    condition_threshold {
      filter          = "resource.type = \"cloudsql_database\" AND metric.type = \"cloudsql.googleapis.com/database/postgresql/num_backends\""
      comparison      = "COMPARISON_GT"
      threshold_value = 320 # max_connections is 400 (database.tf)
      duration        = "300s"
      aggregations {
        alignment_period     = "60s"
        per_series_aligner   = "ALIGN_MEAN"
        cross_series_reducer = "REDUCE_SUM"
      }
    }
  }
  documentation { content = "API instances x pool size approaching the limit. Lower api_max_instances or the pool size before raising max_connections. See docs/runbook-gcp.md, 'Connections'." }
  notification_channels = [google_monitoring_notification_channel.email.id]
}

resource "google_monitoring_uptime_check_config" "api" {
  display_name = "MillOS API readiness"
  timeout      = "10s"
  period       = "60s"
  http_check {
    path         = "/actuator/health/readiness"
    port         = 443
    use_ssl      = true
    validate_ssl = true
  }
  monitored_resource {
    type   = "uptime_url"
    labels = { project_id = var.project_id, host = var.domain }
  }
  checker_type = "STATIC_IP_CHECKERS"
}
resource "google_monitoring_alert_policy" "api_down" {
  display_name = "MillOS API not answering"
  combiner     = "OR"
  conditions {
    display_name = "uptime check failing"
    condition_threshold {
      filter          = "metric.type = \"monitoring.googleapis.com/uptime_check/check_passed\" AND resource.type = \"uptime_url\" AND metric.label.check_id = \"${google_monitoring_uptime_check_config.api.uptime_check_id}\""
      comparison      = "COMPARISON_GT"
      threshold_value = 1
      duration        = "180s"
      aggregations {
        alignment_period     = "60s"
        per_series_aligner   = "ALIGN_NEXT_OLDER"
        cross_series_reducer = "REDUCE_COUNT_FALSE"
        group_by_fields      = ["resource.label.host"]
      }
    }
  }
  documentation { content = "More than one checker region cannot reach the API for 3 minutes. See docs/runbook-gcp.md, 'API down'." }
  notification_channels = [google_monitoring_notification_channel.email.id]
}

# Nightly integrity check (NightlyOps on the worker): alert when it reports a problem, and when it has not run at all.
resource "google_monitoring_alert_policy" "integrity_failed" {
  display_name = "MillOS nightly integrity check found a problem"
  combiner     = "OR"
  conditions {
    display_name = "integrity FAIL logged"
    condition_matched_log {
      filter = "resource.type=\"cloud_run_revision\" AND resource.labels.service_name=\"millos-worker\" AND \"millos.integrity status=FAIL\""
    }
  }
  alert_strategy {
    notification_rate_limit { period = "3600s" }
    auto_close = "86400s"
  }
  documentation { content = "Audit chain, row-level security, stock, settlement or CMR check failed. Do not edit data to make it pass. See docs/runbook-gcp.md, 'Integrity check failed'." }
  notification_channels = [google_monitoring_notification_channel.email.id]
}
resource "google_logging_metric" "nightly_ran" {
  name   = "millos/nightly_integrity_ran"
  filter = "resource.type=\"cloud_run_revision\" AND resource.labels.service_name=\"millos-worker\" AND (\"millos.integrity status=OK\" OR \"millos.integrity status=FAIL\")"
  metric_descriptor {
    metric_kind = "DELTA"
    value_type  = "INT64"
  }
}
resource "google_monitoring_alert_policy" "integrity_not_run" {
  display_name = "MillOS nightly integrity check did not run"
  combiner     = "OR"
  conditions {
    display_name = "no nightly result for 26 hours"
    condition_absent {
      filter   = "resource.type = \"cloud_run_revision\" AND metric.type = \"logging.googleapis.com/user/${google_logging_metric.nightly_ran.name}\""
      duration = "93600s"
      aggregations {
        alignment_period   = "3600s"
        per_series_aligner = "ALIGN_SUM"
      }
    }
  }
  documentation { content = "The worker did not run the 02:30 IST checks. Check the worker is up and OPS_NIGHTLY=true. See docs/runbook-gcp.md." }
  notification_channels = [google_monitoring_notification_channel.email.id]
}

# Off-region export (backup.tf): the scheduler call or the export itself failed.
resource "google_monitoring_alert_policy" "export_failed" {
  display_name = "MillOS nightly off-region export failed"
  combiner     = "OR"
  conditions {
    display_name = "export or scheduler error"
    condition_matched_log {
      filter = "(resource.type=\"cloud_scheduler_job\" AND resource.labels.job_id=\"${google_cloud_scheduler_job.db_export.name}\" AND severity>=ERROR) OR (resource.type=\"cloudsql_database\" AND protoPayload.methodName=\"cloudsql.instances.export\" AND severity>=ERROR)"
    }
  }
  alert_strategy {
    notification_rate_limit { period = "3600s" }
    auto_close = "86400s"
  }
  documentation { content = "Last night's off-region copy is missing. Run the export by hand (docs/runbook-gcp.md, 'Backups') the same day." }
  notification_channels = [google_monitoring_notification_channel.email.id]
}

# Outbox relay (worker): events cannot be handed to Pub/Sub.
resource "google_monitoring_alert_policy" "relay_failing" {
  display_name = "MillOS events not reaching Pub/Sub"
  combiner     = "OR"
  conditions {
    display_name = "relay publish errors"
    condition_matched_log {
      filter = "resource.type=\"cloud_run_revision\" AND resource.labels.service_name=\"millos-worker\" AND \"could not publish outbox event\""
    }
  }
  alert_strategy {
    notification_rate_limit { period = "3600s" }
    auto_close = "21600s"
  }
  documentation { content = "Events wait in outbox_event and are sent in order once Pub/Sub is reachable; nothing is lost. Analytics and notifications are delayed. See docs/runbook-gcp.md." }
  notification_channels = [google_monitoring_notification_channel.email.id]
}
