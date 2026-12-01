#pragma once

#include <map>
#include <nlohmann/json.hpp>
#include <string>

namespace aura {

struct HttpResponse {
  long status_code = 0;
  std::string body;
  std::map<std::string, std::string> headers;
  std::string error_message;

  bool ok() const { return error_message.empty() && status_code >= 200 && status_code < 300; }
  nlohmann::json json_or_empty() const;
};

class HttpClient {
 public:
  static HttpResponse request(const std::string& method,
                              const std::string& url,
                              const std::string& body = "",
                              const std::map<std::string, std::string>& headers = {},
                              long timeout_ms = 15000);

  static HttpResponse post_json(const std::string& url,
                                const nlohmann::json& payload,
                                const std::map<std::string, std::string>& headers = {},
                                long timeout_ms = 30000);

  static HttpResponse get(const std::string& url,
                          const std::map<std::string, std::string>& headers = {},
                          long timeout_ms = 15000);

  static HttpResponse del(const std::string& url,
                          const std::map<std::string, std::string>& headers = {},
                          long timeout_ms = 15000);
};

}  // namespace aura
