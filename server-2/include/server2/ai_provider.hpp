#pragma once

#include <memory>
#include <nlohmann/json.hpp>
#include <string>
#include <vector>

namespace aura::server2 {

struct ProviderConfig {
  std::string provider = "openai";  // openai, gemini, anthropic, openai_compatible
  std::string model = "gpt-4o-mini";
  std::string api_key;
  std::string base_url;
};

struct ToolCall {
  std::string id;
  std::string name;
  nlohmann::json arguments = nlohmann::json::object();
};

struct ChatMessage {
  std::string role;  // system, user, assistant, tool
  std::string content;
  std::string tool_call_id;
  std::string name;
  std::vector<ToolCall> tool_calls;
};

struct ProviderResult {
  bool ok = false;
  int http_status = 200;
  std::string error_code;
  std::string error_message;
  std::string assistant_text;
  std::vector<ToolCall> tool_calls;
};

class IAIProvider {
 public:
  virtual ~IAIProvider() = default;
  virtual ProviderResult chat(const ProviderConfig& cfg,
                              const std::vector<ChatMessage>& messages,
                              const nlohmann::json& tool_schemas) = 0;
};

std::unique_ptr<IAIProvider> create_provider(const std::string& provider_name);
nlohmann::json build_aura_tool_schemas();

}  // namespace aura::server2
