#include "aura/config.hpp"

#include <cstdlib>
#include <fstream>
#include <sstream>

namespace aura {

namespace {
std::string trim(const std::string& s) {
  auto start = s.find_first_not_of(" \t\r\n");
  if (start == std::string::npos) return "";
  auto end = s.find_last_not_of(" \t\r\n");
  return s.substr(start, end - start + 1);
}

void load_dotenv_if_present(const std::string& path = ".env") {
  std::ifstream in(path);
  if (!in.is_open()) return;
  std::string line;
  while (std::getline(in, line)) {
    line = trim(line);
    if (line.empty() || line[0] == '#') continue;
    auto eq = line.find('=');
    if (eq == std::string::npos) continue;
    std::string key = trim(line.substr(0, eq));
    std::string val = trim(line.substr(eq + 1));
    if (val.size() >= 2 && ((val.front() == '"' && val.back() == '"') ||
                            (val.front() == '\'' && val.back() == '\''))) {
      val = val.substr(1, val.size() - 2);
    }
    if (!key.empty() && std::getenv(key.c_str()) == nullptr) {
      setenv(key.c_str(), val.c_str(), 0);
    }
  }
}
}  // namespace

std::string get_env_or(const char* name, const std::string& fallback) {
  const char* val = std::getenv(name);
  if (!val || std::string(val).empty()) return fallback;
  return std::string(val);
}

int get_env_int_or(const char* name, int fallback) {
  const char* val = std::getenv(name);
  if (!val || std::string(val).empty()) return fallback;
  try {
    return std::stoi(val);
  } catch (...) {
    return fallback;
  }
}

Config Config::from_env() {
  load_dotenv_if_present();
  Config cfg;
  cfg.server1_port = get_env_int_or("PORT", get_env_int_or("SERVER_1_PORT", 10000));
  cfg.server2_port = get_env_int_or("SERVER_2_PORT", 8002);
  cfg.server3_port = get_env_int_or("SERVER_3_PORT", 8003);

  cfg.env = get_env_or("AURA_ENV", "development");
  cfg.log_level = get_env_or("LOG_LEVEL", "info");
  cfg.database_url = get_env_or("DATABASE_URL", get_env_or("POSTGRES_URL", "sqlite://./data/platform/platform.db"));

  cfg.jwt_secret = get_env_or("JWT_SECRET", get_env_or("JWT_SECRET_KEY", "dev-insecure-jwt-secret-change-in-production"));
  cfg.internal_service_token = get_env_or(
      "INTERNAL_SERVICE_TOKEN",
      get_env_or("INTERNAL_API_TOKEN", "dev-insecure-internal-token-change-in-production"));
  cfg.master_key = get_env_or("AURA_MASTER_KEY", "dev-insecure-master-key-32bytes!!");

  std::string env_s2 = get_env_or("SERVER_2_URL", get_env_or("AI_SERVER_URL", ""));
  std::string env_s3 = get_env_or("SERVER_3_URL", get_env_or("STORAGE_SERVER_URL", ""));
  cfg.server2_url = env_s2.empty() ? "http://127.0.0.1:8002" : env_s2;
  if (!env_s3.empty()) {
    cfg.server3_url = env_s3;
  } else if (!env_s2.empty()) {
    // Single-tunnel mode: route Server 3 calls through Server 2's authenticated proxy
    cfg.server3_url = cfg.server2_url;
  } else {
    cfg.server3_url = "http://127.0.0.1:8003";
  }
  while (!cfg.server2_url.empty() && cfg.server2_url.back() == '/') cfg.server2_url.pop_back();
  while (!cfg.server3_url.empty() && cfg.server3_url.back() == '/') cfg.server3_url.pop_back();

  cfg.default_ai_provider = get_env_or("DEFAULT_AI_PROVIDER", "openai");
  cfg.default_ai_model = get_env_or("DEFAULT_AI_MODEL", "gpt-4o-mini");
  cfg.openai_base_url = get_env_or("OPENAI_BASE_URL", "https://api.openai.com/v1");
  cfg.gemini_base_url = get_env_or("GEMINI_BASE_URL", "https://generativelanguage.googleapis.com/v1beta");
  cfg.anthropic_base_url = get_env_or("ANTHROPIC_BASE_URL", "https://api.anthropic.com/v1");

  cfg.data_root = get_env_or("AURA_DATA_ROOT", "./data");
  cfg.frontend_dir = get_env_or("FRONTEND_DIR", "./frontend");

  const std::string max_bytes_str = get_env_or("MAX_BRAIN_STORAGE_BYTES", "536870912");
  try {
    cfg.max_brain_storage_bytes = std::stoull(max_bytes_str);
  } catch (...) {
    cfg.max_brain_storage_bytes = 536870912ULL;
  }
  return cfg;
}

}  // namespace aura
