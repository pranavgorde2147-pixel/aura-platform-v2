#include <csignal>

#include "aura/config.hpp"
#include "aura/logger.hpp"
#include "server1/app.hpp"

namespace {
aura::server1::Server1App* g_app = nullptr;
void handle_signal(int) {
  if (g_app) g_app->http_server().stop();
}
}  // namespace

int main() {
  aura::Logger::set_service("aura-server-1");
  auto cfg = aura::Config::from_env();
  aura::Logger::set_level(cfg.log_level);

  aura::server1::Server1App app(cfg);
  if (!app.init()) {
    aura::Logger::error("Server 1 failed to initialize Platform DB");
    return 1;
  }

  g_app = &app;
  std::signal(SIGINT, handle_signal);
  std::signal(SIGTERM, handle_signal);

  app.setup_routes();
  aura::Logger::info("Starting AURA Server 1 (Core API Gateway)",
                     {{"port", cfg.server1_port},
                      {"server2_url", cfg.server2_url},
                      {"server3_url", cfg.server3_url}});
  if (!app.http_server().listen("0.0.0.0", cfg.server1_port)) {
    aura::Logger::error("Server 1 failed to bind", {{"port", cfg.server1_port}});
    return 1;
  }
  return 0;
}
