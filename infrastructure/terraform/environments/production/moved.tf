# The network, the Elastic IP and the server existed before the platform module. They keep their
# identity and only change their address in the state.
moved {
  from = module.networking
  to   = module.platform.module.networking
}

moved {
  from = module.security
  to   = module.platform.module.security
}

moved {
  from = module.public_ip
  to   = module.platform.module.public_ip
}

moved {
  from = module.compute
  to   = module.platform.module.compute
}
