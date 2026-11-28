variable "project_id" { type = string }
variable "region" {
  type    = string
  default = "asia-south1" # Mumbai; data stays in India
}
variable "env" {
  type    = string
  default = "prod"
}
variable "domain" {
  type        = string
  description = "API hostname, e.g. api.millos.in"
}
variable "image" {
  type        = string
  description = "Container image for API and worker"
}
variable "db_tier" {
  type    = string
  default = "db-custom-4-16384" # 4 vCPU / 16 GB; load test saturated ~600 full intakes/s on 2 vCPU
}
variable "api_max_instances" {
  type    = number
  default = 40
}
variable "alert_email" { type = string }
