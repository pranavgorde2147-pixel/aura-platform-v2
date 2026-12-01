#pragma once

#include <httplib.h>

#include "aura/config.hpp"
#include "server2/brain_client.hpp"
#include "server2/tool_executor.hpp"

namespace aura::server2 {

class Server2App {
 public:
  explicit Server2App(const Config& cfg);
  void setup_routes();
  httplib::Server& http_server() { return server_; }

 private:
  Config cfg_;
  BrainClient brain_client_;
  ToolExecutor tool_executor_;
  httplib::Server server_;

  bool authenticate_internal(const httplib::Request& req, httplib::Response& res);
};

}  // namespace aura::server2
