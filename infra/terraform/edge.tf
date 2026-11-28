# Global HTTPS load balancer with Cloud Armor (WAF + rate limits) in front of the API.
resource "google_compute_region_network_endpoint_group" "api" {
  name                  = "millos-api-neg"
  region                = var.region
  network_endpoint_type = "SERVERLESS"
  cloud_run { service = google_cloud_run_v2_service.api.name }
}

resource "google_compute_security_policy" "waf" {
  name = "millos-waf"
  rule {
    action   = "deny(403)"
    priority = 1000
    match {
      expr { expression = "evaluatePreconfiguredWaf('sqli-v33-stable') || evaluatePreconfiguredWaf('xss-v33-stable') || evaluatePreconfiguredWaf('lfi-v33-stable') || evaluatePreconfiguredWaf('rce-v33-stable')" }
    }
  }
  rule {
    action   = "throttle"
    priority = 2000
    match {
      versioned_expr = "SRC_IPS_V1"
      config { src_ip_ranges = ["*"] }
    }
    rate_limit_options {
      conform_action = "allow"
      exceed_action  = "deny(429)"
      enforce_on_key = "IP"
      rate_limit_threshold {
        count        = 600
        interval_sec = 60
      }
    }
  }
  rule {
    action   = "allow"
    priority = 2147483647
    match {
      versioned_expr = "SRC_IPS_V1"
      config { src_ip_ranges = ["*"] }
    }
  }
}

resource "google_compute_backend_service" "api" {
  name                  = "millos-api-backend"
  load_balancing_scheme = "EXTERNAL_MANAGED"
  protocol              = "HTTPS"
  security_policy       = google_compute_security_policy.waf.id
  log_config { enable = true }
  backend { group = google_compute_region_network_endpoint_group.api.id }
}
resource "google_compute_url_map" "api" {
  name            = "millos-api"
  default_service = google_compute_backend_service.api.id
}
resource "google_compute_managed_ssl_certificate" "api" {
  name = "millos-api-cert"
  managed { domains = [var.domain] }
}
resource "google_compute_target_https_proxy" "api" {
  name             = "millos-api-https"
  url_map          = google_compute_url_map.api.id
  ssl_certificates = [google_compute_managed_ssl_certificate.api.id]
}
resource "google_compute_global_address" "api" { name = "millos-api-ip" }
resource "google_compute_global_forwarding_rule" "api" {
  name                  = "millos-api-https"
  load_balancing_scheme = "EXTERNAL_MANAGED"
  target                = google_compute_target_https_proxy.api.id
  ip_address            = google_compute_global_address.api.id
  port_range            = "443"
}
