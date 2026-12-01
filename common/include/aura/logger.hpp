#pragma once

#include <nlohmann/json.hpp>
#include <string>

namespace aura {

enum class LogLevel { Debug, Info, Warn, Error };

class Logger {
 public:
  static void set_service(const std::string& service_name);
  static void set_level(const std::string& level_str);

  static void debug(const std::string& msg, const nlohmann::json& fields = nlohmann::json::object());
  static void info(const std::string& msg, const nlohmann::json& fields = nlohmann::json::object());
  static void warn(const std::string& msg, const nlohmann::json& fields = nlohmann::json::object());
  static void error(const std::string& msg, const nlohmann::json& fields = nlohmann::json::object());

  static std::string current_iso_timestamp();

 private:
  static void log(LogLevel lvl, const std::string& msg, const nlohmann::json& fields);
};

}  // namespace aura
