#pragma once

#include <httplib.h>
#include <memory>

#include "aura/config.hpp"
#include "server3/brain_manager.hpp"
#include "server3/inspector.hpp"

namespace aura::server3 {

class Server3App {
 public:
  explicit Server3App(const Config& cfg);
  void setup_routes();
  httplib::Server& http_server() { return server_; }
  BrainManager& brain_manager() { return manager_; }

 private:
  Config cfg_;
  BrainManager manager_;
  DatabaseInspector inspector_;
  httplib::Server server_;

  bool authenticate_internal(const httplib::Request& req, httplib::Response& res);
};

}  // namespace aura::server3
