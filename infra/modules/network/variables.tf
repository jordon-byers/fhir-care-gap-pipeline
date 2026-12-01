variable "region" {
  type = string
}

variable "subnet_cidr" {
  description = "Primary IP range of the app subnet."
  type        = string
  default     = "10.0.1.0/24"
}