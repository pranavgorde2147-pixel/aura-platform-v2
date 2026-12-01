#pragma once

#include <chrono>
#include <mutex>
#include <nlohmann/json.hpp>
#include <optional>
#include <string>
#include <unordered_map>

#include "server2/brain_client.hpp"

namespace aura::server2 {

struct PendingConfirmation {
  std::string token;
  std::string user_id;
  std::string brain_id;
  std::string tool_name;
  nlohmann::json arguments;
  nlohmann::json preview;
  std::string user_request;
  std::chrono::steady_clock::time_point expires_at;
};

struct ToolExecutionResult {
  bool ok = false;
  bool confirmation_required = false;
  std::string error_code;
  std::string error_message;
  nlohmann::json output = nlohmann::json::object();
  nlohmann::json pending_confirmation = nlohmann::json::object();
};

class ToolExecutor {
 public:
  explicit ToolExecutor(BrainClient& brain_client);

  ToolExecutionResult execute(const std::string& user_id,
                              const std::string& brain_id,
                              const std::string& user_request,
                              const std::string& tool_name,
                              const nlohmann::json& args);

  ToolExecutionResult confirm_and_execute(const std::string& user_id,
                                          const std::string& brain_id,
                                          const std::string& confirmation_token);

 private:
  BrainClient& brain_;
  std::mutex confirm_mutex_;
  std::unordered_map<std::string, PendingConfirmation> pending_;

  std::string create_confirmation(const std::string& user_id,
                                  const std::string& brain_id,
                                  const std::string& tool_name,
                                  const nlohmann::json& args,
                                  const nlohmann::json& preview,
                                  const std::string& user_request);

  void log_select_or_failure(const std::string& user_id,
                             const std::string& brain_id,
                             const std::string& user_request,
                             const std::string& tool_name,
                             const std::string& op_type,
                             const std::string& target_table,
                             const std::string& target_id,
                             const std::string& sql,
                             int affected_rows,
                             const std::string& ver_status,
                             const std::string& ver_detail,
                             const std::string& status);
};

}  // namespace aura::server2
