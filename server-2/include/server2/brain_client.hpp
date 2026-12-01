#pragma once

#include <nlohmann/json.hpp>
#include <string>

#include "aura/http_client.hpp"

namespace aura::server2 {

class BrainClient {
 public:
  BrainClient(std::string server3_url, std::string internal_token);

  HttpResponse get(const std::string& path,
                   const std::string& user_id,
                   const std::string& actor = "ai_runtime",
                   bool exclude_special = false) const;
  HttpResponse post_json(const std::string& path,
                         const std::string& user_id,
                         const nlohmann::json& body,
                         const std::string& actor = "ai_runtime") const;
  HttpResponse put_json(const std::string& path,
                        const std::string& user_id,
                        const nlohmann::json& body,
                        const std::string& actor = "ai_runtime") const;
  HttpResponse del(const std::string& path,
                   const std::string& user_id,
                   const std::string& actor = "ai_runtime") const;

  nlohmann::json build_brain_context(const std::string& brain_id,
                                     const std::string& user_id,
                                     const std::string& query_hint,
                                     bool include_special = false) const;

 private:
  std::string server3_url_;
  std::string internal_token_;
  std::map<std::string, std::string> headers(const std::string& user_id, const std::string& actor) const;
};

}  // namespace aura::server2
