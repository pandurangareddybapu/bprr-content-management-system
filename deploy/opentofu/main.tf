# Provisions the ECM application layer on an existing Kubernetes cluster (one stack per site).
# Platform services (Rook/Ceph, PostgreSQL, Kafka, OpenSearch, Keycloak, OpenBao) are separate stacks
# with their own state, so each site can be recovered independently.
terraform {
  required_version = ">= 1.6.0"
  required_providers {
    kubernetes = { source = "hashicorp/kubernetes", version = "~> 2.35" }
    helm       = { source = "hashicorp/helm", version = "~> 2.17" }
  }
}

variable "kubeconfig_path" { type = string }
variable "site" {
  type        = string
  description = "primary or dr"
  validation {
    condition     = contains(["primary", "dr"], var.site)
    error_message = "site must be primary or dr"
  }
}
variable "hostname" { type = string }
variable "image_tag" { type = string }
variable "api_replicas" {
  type    = number
  default = 3
}

provider "kubernetes" { config_path = var.kubeconfig_path }
provider "helm" {
  kubernetes { config_path = var.kubeconfig_path }
}

resource "kubernetes_namespace" "ecm" {
  metadata {
    name   = "ecm"
    labels = { "ecm/site" = var.site }
  }
}

resource "helm_release" "ecm" {
  name      = "ecm"
  namespace = kubernetes_namespace.ecm.metadata[0].name
  chart     = "${path.module}/../helm/ecm-platform"
  values = [yamlencode({
    image   = { backend = "registry.example.com/ecm/backend:${var.image_tag}", web = "registry.example.com/ecm/web:${var.image_tag}" }
    ingress = { host = var.hostname }
    # A DR site starts with workers scaled down; the recovery runbook scales them up.
    api = { replicas = var.api_replicas }
  })]
}
