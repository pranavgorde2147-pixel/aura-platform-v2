#pragma once

#include <cstdint>
#include <string>

namespace aura {

struct Config {
  int server1_port = 10000;
  int server2_port = 8002;
  int server3_port = 8003;

  std::string env = "development";
  std::string log_level = "info";
  std::string database_url = "sqlite://./data/platform/platform.db";

  std::string jwt_secret;
  std::string internal_service_token;
  std::string master_key;

  std::string server2_url = "http://127.0.0.1:8002";
  std::string server3_url = "http://127.0.0.1:8003";

  std::string default_ai_provider = "openai";
  std::string default_ai_model = "gpt-4o-mini";
  std::string openai_base_url = "https://api.openai.com/v1";
  std::string gemini_base_url = "https://generativelanguage.googleapis.com/v1beta";
  std::string anthropic_base_url = "https://api.anthropic.com/v1";

  std::string data_root = "./data";
  std::string frontend_dir = "./frontend";
  std::uint64_t max_brain_storage_bytes = 536870912ULL;  // 512 MB

  static Config from_env();
};

std::string get_env_or(const char* name, const std::string& fallback = "");
int get_env_int_or(const char* name, int fallback);

}  // namespace aura
