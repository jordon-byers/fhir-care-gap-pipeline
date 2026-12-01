output "network_id" {
  description = "The ID of the VPC network."
  value       = google_compute_network.caregap_vpc.id
  depends_on  = [google_service_networking_connection.private_vpc_connection]
}

output "subnet_id" {
  description = "The ID of the subnet."
  value       = google_compute_subnetwork.caregap_app_subnet.id
  depends_on  = [google_service_networking_connection.private_vpc_connection]
}
