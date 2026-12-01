locals {
  db_url = "jdbc:postgresql:///millos?cloudSqlInstance=${google_sql_database_instance.pg.connection_name}&socketFactory=com.google.cloud.sql.postgres.SocketFactory&enableIamAuth=true&ipTypes=PRIVATE&sslmode=disable"
  common_env = {
    SPRING_PROFILES_ACTIVE = "gcp"
    GCP_PROJECT            = var.project_id
    GCP_REGION             = var.region
    DB_URL                 = local.db_url
    EVENTS_TOPIC           = google_pubsub_topic.events.name
  }
}

resource "google_cloud_run_v2_service" "api" {
  name     = "millos-api"
  location = var.region
  ingress  = "INGRESS_TRAFFIC_INTERNAL_LOAD_BALANCER"
  labels   = local.labels
  template {
    service_account                  = google_service_account.api.email
    max_instance_request_concurrency = 80
    timeout                          = "30s"
    scaling {
      min_instance_count = 2 # never cold at the gate
      max_instance_count = var.api_max_instances
    }
    vpc_access {
      egress = "PRIVATE_RANGES_ONLY"
      network_interfaces {
        network    = google_compute_network.vpc.id
        subnetwork = google_compute_subnetwork.run.id
      }
    }
    containers {
      image = var.image
      resources {
        limits            = { cpu = "2", memory = "2Gi" }
        startup_cpu_boost = true
      }
      dynamic "env" {
        for_each = merge(local.common_env, { DB_APP_USER = google_sql_user.api.name, DB_APP_POOL = "8", OUTBOX_RELAY = "false", AI_PROVIDER = "rules", SPRING_FLYWAY_ENABLED = "false" })
        content {
          name  = env.key
          value = env.value
        }
      }
      env {
        name = "MILLOS_SECRETS_KEY"
        value_source {
          secret_key_ref {
            secret  = google_secret_manager_secret.secrets_key.secret_id
            version = "latest"
          }
        }
      }
      startup_probe {
        http_get { path = "/actuator/health/readiness" }
        period_seconds    = 3
        failure_threshold = 40
      }
      liveness_probe {
        http_get { path = "/actuator/health/liveness" }
      }
    }
  }
}

# Worker: outbox relay + platform admin API + scheduled jobs. Always-on CPU so the relay loop keeps running.
resource "google_cloud_run_v2_service" "worker" {
  name     = "millos-worker"
  location = var.region
  ingress  = "INGRESS_TRAFFIC_INTERNAL_ONLY"
  labels   = local.labels
  template {
    service_account = google_service_account.worker.email
    scaling {
      min_instance_count = 1
      max_instance_count = 3
    }
    vpc_access {
      egress = "PRIVATE_RANGES_ONLY"
      network_interfaces {
        network    = google_compute_network.vpc.id
        subnetwork = google_compute_subnetwork.run.id
      }
    }
    containers {
      image = var.image
      resources {
        limits           = { cpu = "1", memory = "1Gi" }
        cpu_idle         = false
        startup_cpu_boost = true
      }
      dynamic "env" {
        for_each = merge(local.common_env, { DB_PLATFORM_USER = google_sql_user.worker.name, DB_APP_USER = google_sql_user.worker.name, OUTBOX_RELAY = "true", OPS_NIGHTLY = "true", MESSAGING_SCHEDULER = "true" })
        content {
          name  = env.key
          value = env.value
        }
      }
      env {
        name = "MILLOS_SECRETS_KEY"
        value_source {
          secret_key_ref {
            secret  = google_secret_manager_secret.secrets_key.secret_id
            version = "latest"
          }
        }
      }
      env {
        name = "DB_OWNER_PASSWORD"
        value_source {
          secret_key_ref {
            secret  = google_secret_manager_secret.owner_password.secret_id
            version = "latest"
          }
        }
      }
      env {
        name  = "DB_OWNER_USER"
        value = google_sql_user.owner.name
      }
    }
  }
}

resource "google_cloud_run_v2_service_iam_member" "lb_invokes_api" {
  name     = google_cloud_run_v2_service.api.name
  location = var.region
  role     = "roles/run.invoker"
  member   = "allUsers" # ingress is restricted to the load balancer; auth is JWT inside the app
}
