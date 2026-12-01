#include "aura/logger.hpp"

#include <algorithm>
#include <chrono>
#include <ctime>
#include <iomanip>
#include <iostream>
#include <mutex>
#include <sstream>

namespace aura {

namespace {
std::mutex g_log_mutex;
std::string g_service_name = "aura";
LogLevel g_min_level = LogLevel::Info;

std::string level_to_string(LogLevel lvl) {
  switch (lvl) {
    case LogLevel::Debug:
      return "DEBUG";
    case LogLevel::Info:
      return "INFO";
    case LogLevel::Warn:
      return "WARN";
    case LogLevel::Error:
      return "ERROR";
  }
  return "INFO";
}

nlohmann::json redact_sensitive(const nlohmann::json& j) {
  if (j.is_object()) {
    nlohmann::json out = nlohmann::json::object();
    for (auto it = j.begin(); it != j.end(); ++it) {
      std::string k = it.key();
      std::string lower = k;
      std::transform(lower.begin(), lower.end(), lower.begin(), ::tolower);
      if (lower.find("password") != std::string::npos ||
          lower.find("secret") != std::string::npos ||
          lower.find("api_key") != std::string::npos ||
          lower.find("token") != std::string::npos ||
          lower.find("authorization") != std::string::npos) {
        out[k] = "[REDACTED]";
      } else {
        out[k] = redact_sensitive(it.value());
      }
    }
    return out;
  }
  if (j.is_array()) {
    nlohmann::json arr = nlohmann::json::array();
    for (const auto& el : j) arr.push_back(redact_sensitive(el));
    return arr;
  }
  return j;
}
}  // namespace

void Logger::set_service(const std::string& service_name) {
  std::lock_guard<std::mutex> lock(g_log_mutex);
  g_service_name = service_name;
}

void Logger::set_level(const std::string& level_str) {
  std::lock_guard<std::mutex> lock(g_log_mutex);
  std::string l = level_str;
  std::transform(l.begin(), l.end(), l.begin(), ::tolower);
  if (l == "debug")
    g_min_level = LogLevel::Debug;
  else if (l == "warn")
    g_min_level = LogLevel::Warn;
  else if (l == "error")
    g_min_level = LogLevel::Error;
  else
    g_min_level = LogLevel::Info;
}

std::string Logger::current_iso_timestamp() {
  auto now = std::chrono::system_clock::now();
  std::time_t t = std::chrono::system_clock::to_time_t(now);
  std::tm tm_utc{};
  gmtime_r(&t, &tm_utc);
  std::ostringstream oss;
  oss << std::put_time(&tm_utc, "%Y-%m-%dT%H:%M:%SZ");
  return oss.str();
}

void Logger::log(LogLevel lvl, const std::string& msg, const nlohmann::json& fields) {
  std::lock_guard<std::mutex> lock(g_log_mutex);
  if (static_cast<int>(lvl) < static_cast<int>(g_min_level)) return;

  nlohmann::json entry = {
      {"ts", current_iso_timestamp()},
      {"service", g_service_name},
      {"level", level_to_string(lvl)},
      {"msg", msg},
  };
  if (fields.is_object() && !fields.empty()) {
    entry["fields"] = redact_sensitive(fields);
  }
  std::ostream& out = (lvl == LogLevel::Error) ? std::cerr : std::cout;
  out << entry.dump() << "\n" << std::flush;
}

void Logger::debug(const std::string& msg, const nlohmann::json& fields) {
  log(LogLevel::Debug, msg, fields);
}
void Logger::info(const std::string& msg, const nlohmann::json& fields) {
  log(LogLevel::Info, msg, fields);
}
void Logger::warn(const std::string& msg, const nlohmann::json& fields) {
  log(LogLevel::Warn, msg, fields);
}
void Logger::error(const std::string& msg, const nlohmann::json& fields) {
  log(LogLevel::Error, msg, fields);
}

}  // namespace aura
