#include <csignal>

#include "aura/config.hpp"
#include "aura/logger.hpp"
#include "server2/app.hpp"

namespace {
aura::server2::Server2App* g_app = nullptr;
void handle_signal(int) {
  if (g_app) g_app->http_server().stop();
}
}  // namespace

int main() {
  aura::Logger::set_service("aura-server-2");
  auto cfg = aura::Config::from_env();
  aura::Logger::set_level(cfg.log_level);

  aura::server2::Server2App app(cfg);
  g_app = &app;
  std::signal(SIGINT, handle_signal);
  std::signal(SIGTERM, handle_signal);

  app.setup_routes();
  aura::Logger::info("Starting AURA Server 2 (AI Gateway & Personal Brain Runtime - External LLM Only)",
                     {{"port", cfg.server2_port}, {"server3_url", cfg.server3_url}});
  if (!app.http_server().listen("0.0.0.0", cfg.server2_port)) {
    aura::Logger::error("Server 2 failed to bind", {{"port", cfg.server2_port}});
    return 1;
  }
  return 0;
}
