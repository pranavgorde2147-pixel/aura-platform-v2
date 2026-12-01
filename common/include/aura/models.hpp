#pragma once

#include <nlohmann/json.hpp>
#include <string>
#include <vector>

namespace aura {

struct AuthContext {
  std::string user_id;
  std::string email;
  std::string full_name;
  std::string role = "user";  // "user" or "admin"
  std::string brain_id;
  std::string ai_identity;
  std::string request_id;
};

inline nlohmann::json make_error(const std::string& code,
                                 const std::string& message,
                                 const nlohmann::json& details = nlohmann::json::object()) {
  return nlohmann::json{
      {"ok", false},
      {"error", {{"code", code}, {"message", message}, {"details", details}}},
  };
}

inline nlohmann::json make_ok(const nlohmann::json& data = nlohmann::json::object()) {
  return nlohmann::json{
      {"ok", true},
      {"data", data},
  };
}

}  // namespace aura
