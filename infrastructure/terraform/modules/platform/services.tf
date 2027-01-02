# The eight services. A new service needs only a new entry here.
#
# The key is the short name. It prefixes the environment variables (CATALOG_DB_HOST), and names
# the database, its roles, the private host and the start script of the image (start-catalog).
#
# - name:    repository, ECS service and CI image.
# - tables:  privileges of the application role on the tables that exist today.
# - uses:    private dependencies: catalog (gRPC), kafka, rabbitmq and mail. The brokers also enable events.
# - routes:  public routes, exactly as API Gateway receives them.
# - paths:   the same paths for the load balancer. It replaces the prefix with the one of the service.
# - strict_routes: routes with the limits of authentication.
variable "services" {
  description = "Services of the platform by short name."
  type = map(object({
    name        = string
    port        = number
    tables      = map(string)
    uses        = optional(list(string), [])
    environment = optional(map(string), {})
    routes      = list(string)
    paths = list(object({
      pattern = string
      prefix  = string
      target  = string
    }))
    strict_routes = optional(list(string), [])
  }))
  nullable = false

  default = {
    catalog = {
      name   = "product-catalog"
      port   = 8081
      tables = { products = "SELECT, INSERT, UPDATE" }
      routes = [
        "GET /api/catalog/products",
        "POST /api/catalog/products",
        "GET /api/catalog/products/{id}",
        "PUT /api/catalog/products/{id}",
        "DELETE /api/catalog/products/{id}",
      ]
      paths = [{
        pattern = "^/api/catalog/products(/[A-Za-z0-9_-]+)?$"
        prefix  = "/api/catalog/"
        target  = "/api/v1/"
      }]
    }

    inventory = {
      name = "inventory-management"
      port = 8082
      tables = {
        inventory_items = "SELECT, INSERT, UPDATE"
        stock_movements = "SELECT, INSERT"
        outbox_events   = "SELECT, INSERT, UPDATE"
      }
      uses = ["catalog", "kafka"]
      routes = [
        "GET /api/inventory/items",
        "GET /api/inventory/items/{id}",
        "GET /api/inventory/movements",
        "POST /api/inventory/movements",
      ]
      paths = [{
        pattern = "^/api/inventory/(items(/[A-Za-z0-9_-]+)?|movements)$"
        prefix  = "/api/inventory/"
        target  = "/api/v1/inventory/"
      }]
    }

    identity = {
      name = "identity-management"
      port = 8083
      tables = {
        users              = "SELECT, INSERT"
        tenant_memberships = "SELECT, INSERT"
      }
      routes = [
        "POST /api/identity/register",
        "POST /api/identity/login",
        "GET /api/identity/me",
      ]
      strict_routes = [
        "POST /api/identity/register",
        "POST /api/identity/login",
      ]
      paths = [{
        pattern = "^/api/identity/(register|login|me)$"
        prefix  = "/api/identity/"
        target  = "/api/v1/auth/"
      }]
    }

    expiration = {
      name = "expiration-management"
      port = 8084
      tables = {
        product_batches     = "SELECT, INSERT, UPDATE"
        expiration_settings = "SELECT, INSERT, UPDATE"
      }
      uses        = ["catalog"]
      environment = { EXPIRATION_TIME_ZONE = "America/Guayaquil" }
      routes = [
        "GET /api/expiration/batches",
        "POST /api/expiration/batches",
        "GET /api/expiration/batches/{id}",
        "PUT /api/expiration/batches/{id}",
        "POST /api/expiration/batches/{id}/close",
        "GET /api/expiration/summary",
        "GET /api/expiration/settings",
        "PUT /api/expiration/settings",
      ]
      paths = [
        {
          pattern = "^/api/expiration/(summary|settings)$"
          prefix  = "/api/expiration/"
          target  = "/api/v1/expiration/"
        },
        {
          pattern = "^/api/expiration/batches(/[A-Za-z0-9_-]+(/close)?)?$"
          prefix  = "/api/expiration/"
          target  = "/api/v1/"
        },
      ]
    }

    monitoring = {
      name = "monitoring-management"
      port = 8085
      tables = {
        monitoring_settings = "SELECT, INSERT, UPDATE"
        product_rules       = "SELECT, INSERT, UPDATE, DELETE"
        product_stock       = "SELECT, INSERT, UPDATE"
        processed_events    = "SELECT, INSERT"
        outbox_events       = "SELECT, INSERT, UPDATE"
      }
      uses = ["kafka"]
      routes = [
        "GET /api/monitoring/settings",
        "PUT /api/monitoring/settings",
        "GET /api/monitoring/rules",
        "PUT /api/monitoring/rules/{id}",
        "DELETE /api/monitoring/rules/{id}",
        "GET /api/monitoring/products",
      ]
      paths = [{
        pattern = "^/api/monitoring/(settings|products|rules(/[A-Za-z0-9_-]+)?)$"
        prefix  = "/api/monitoring/"
        target  = "/api/v1/monitoring/"
      }]
    }

    alert = {
      name = "alert-management"
      port = 8086
      tables = {
        alerts           = "SELECT, INSERT, UPDATE"
        processed_events = "SELECT, INSERT"
        outbox_messages  = "SELECT, INSERT, UPDATE"
      }
      uses = ["kafka", "rabbitmq"]
      routes = [
        "GET /api/alerts",
        "GET /api/alerts/summary",
        "GET /api/alerts/{id}",
        "POST /api/alerts/{id}/acknowledge",
      ]
      paths = [{
        pattern = "^/api/alerts(/[A-Za-z0-9_-]+(/acknowledge)?)?$"
        prefix  = "/api/"
        target  = "/api/v1/"
      }]
    }

    notification = {
      name = "notification-management"
      port = 8087
      tables = {
        notification_settings = "SELECT, INSERT, UPDATE"
        deliveries            = "SELECT, INSERT, UPDATE"
      }
      uses = ["rabbitmq", "mail"]
      routes = [
        "GET /api/notifications",
        "GET /api/notifications/{id}",
        "GET /api/notifications/settings",
        "PUT /api/notifications/settings",
      ]
      paths = [{
        pattern = "^/api/notifications(/[A-Za-z0-9_-]+)?$"
        prefix  = "/api/"
        target  = "/api/v1/"
      }]
    }

    replenishment = {
      name = "replenishment-management"
      port = 8088
      tables = {
        replenishment_settings = "SELECT, INSERT, UPDATE"
        product_targets        = "SELECT, INSERT, UPDATE, DELETE"
        product_stock          = "SELECT, INSERT, UPDATE"
        suggestions            = "SELECT, INSERT, UPDATE"
        processed_events       = "SELECT, INSERT"
      }
      uses = ["kafka"]
      routes = [
        "GET /api/replenishment/settings",
        "PUT /api/replenishment/settings",
        "GET /api/replenishment/targets",
        "PUT /api/replenishment/targets/{id}",
        "DELETE /api/replenishment/targets/{id}",
        "GET /api/replenishment/suggestions",
        "GET /api/replenishment/suggestions/{id}",
        "POST /api/replenishment/suggestions/{id}/accept",
        "POST /api/replenishment/suggestions/{id}/dismiss",
      ]
      paths = [{
        pattern = "^/api/replenishment/(settings|targets(/[A-Za-z0-9_-]+)?|suggestions(/[A-Za-z0-9_-]+(/(accept|dismiss))?)?)$"
        prefix  = "/api/replenishment/"
        target  = "/api/v1/replenishment/"
      }]
    }
  }

  validation {
    condition = alltrue(flatten([for service in var.services : [
      for need in service.uses : contains(["catalog", "kafka", "rabbitmq", "mail"], need)
    ]]))
    error_message = "A service can use catalog, kafka, rabbitmq and mail."
  }

  validation {
    condition     = alltrue([for key, service in var.services : can(regex("^[a-z]{2,13}$", key))])
    error_message = "Short names are part of AWS names with a limit of 32 characters. Use 2 to 13 lowercase letters."
  }

  validation {
    condition     = alltrue(flatten([for service in var.services : [for path in service.paths : length(path.pattern) <= 128]]))
    error_message = "A path pattern of the load balancer has at most 128 characters."
  }

  validation {
    condition     = length(distinct([for service in var.services : service.port])) == length(var.services)
    error_message = "Every service needs its own port. The priority of its load balancer rules comes from it."
  }
}
