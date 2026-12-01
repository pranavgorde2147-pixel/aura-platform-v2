#pragma once

#include <httplib.h>

#include <chrono>
#include <mutex>
#include <optional>
#include <unordered_map>

#include "aura/config.hpp"
#include "aura/models.hpp"
#include "server1/platform_db.hpp"

namespace aura::server1 {

class Server1App {
 public:
  explicit Server1App(const Config& cfg);
  bool init();
  void setup_routes();
  httplib::Server& http_server() { return server_; }
  PlatformDb& platform_db() { return db_; }

 private:
  Config cfg_;
  PlatformDb db_;
  httplib::Server server_;

  std::mutex rate_mutex_;
  std::unordered_map<std::string, std::pair<int, std::chrono::steady_clock::time_point>> rate_buckets_;

  bool check_rate_limit(const std::string& key, int max_per_min = 180);
  std::optional<AuthContext> authenticate_request(const httplib::Request& req, httplib::Response& res);
  std::map<std::string, std::string> internal_headers(const AuthContext& ctx,
                                                      const std::string& actor = "user") const;

  void proxy_to_server3(const httplib::Request& req,
                        httplib::Response& res,
                        const AuthContext& ctx,
                        const std::string& method,
                        const std::string& s3_path,
                        const std::string& actor = "user");
  void setup_static_frontend();
};

}  // namespace aura::server1
