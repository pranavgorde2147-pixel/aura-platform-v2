#include <csignal>
#include <memory>

#include "aura/config.hpp"
#include "aura/logger.hpp"
#include "server3/app.hpp"

namespace {
aura::server3::Server3App* g_app = nullptr;
void handle_signal(int) {
  if (g_app) g_app->http_server().stop();
}
}  // namespace

int main() {
  aura::Logger::set_service("aura-server-3");
  auto cfg = aura::Config::from_env();
  aura::Logger::set_level(cfg.log_level);

  aura::server3::Server3App app(cfg);
  g_app = &app;
  std::signal(SIGINT, handle_signal);
  std::signal(SIGTERM, handle_signal);

  app.setup_routes();
  aura::Logger::info("Starting AURA Server 3 (Storage & Brain Vault Engine)",
                     {{"port", cfg.server3_port}, {"data_root", cfg.data_root}});
  if (!app.http_server().listen("0.0.0.0", cfg.server3_port)) {
    aura::Logger::error("Server 3 failed to bind", {{"port", cfg.server3_port}});
    return 1;
  }
  return 0;
}
