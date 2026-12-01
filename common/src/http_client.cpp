#include "aura/http_client.hpp"

#include <curl/curl.h>

#include <algorithm>
#include <cctype>

namespace aura {

namespace {
struct CurlGlobalInit {
  CurlGlobalInit() { curl_global_init(CURL_GLOBAL_DEFAULT); }
  ~CurlGlobalInit() { curl_global_cleanup(); }
};
CurlGlobalInit g_curl_init;

size_t write_cb(void* contents, size_t size, size_t nmemb, void* userp) {
  size_t total = size * nmemb;
  static_cast<std::string*>(userp)->append(static_cast<char*>(contents), total);
  return total;
}

size_t header_cb(char* buffer, size_t size, size_t nitems, void* userdata) {
  size_t total = size * nitems;
  std::string line(buffer, total);
  auto colon = line.find(':');
  if (colon != std::string::npos) {
    std::string k = line.substr(0, colon);
    std::string v = line.substr(colon + 1);
    std::transform(k.begin(), k.end(), k.begin(), ::tolower);
    while (!v.empty() && (v.front() == ' ' || v.front() == '\t')) v.erase(v.begin());
    while (!v.empty() && (v.back() == '\r' || v.back() == '\n' || v.back() == ' ')) v.pop_back();
    (*static_cast<std::map<std::string, std::string>*>(userdata))[k] = v;
  }
  return total;
}
}  // namespace

nlohmann::json HttpResponse::json_or_empty() const {
  try {
    if (body.empty()) return nlohmann::json::object();
    return nlohmann::json::parse(body);
  } catch (...) {
    return nlohmann::json::object();
  }
}

HttpResponse HttpClient::request(const std::string& method,
                                 const std::string& url,
                                 const std::string& body,
                                 const std::map<std::string, std::string>& headers,
                                 long timeout_ms) {
  HttpResponse resp;
  CURL* curl = curl_easy_init();
  if (!curl) {
    resp.error_message = "curl_easy_init failed";
    return resp;
  }

  curl_easy_setopt(curl, CURLOPT_URL, url.c_str());
  curl_easy_setopt(curl, CURLOPT_TIMEOUT_MS, timeout_ms);
  curl_easy_setopt(curl, CURLOPT_CONNECTTIMEOUT_MS, 5000L);
  curl_easy_setopt(curl, CURLOPT_WRITEFUNCTION, write_cb);
  curl_easy_setopt(curl, CURLOPT_WRITEDATA, &resp.body);
  curl_easy_setopt(curl, CURLOPT_HEADERFUNCTION, header_cb);
  curl_easy_setopt(curl, CURLOPT_HEADERDATA, &resp.headers);
  curl_easy_setopt(curl, CURLOPT_FOLLOWLOCATION, 0L);

  if (method == "POST") {
    curl_easy_setopt(curl, CURLOPT_POST, 1L);
    curl_easy_setopt(curl, CURLOPT_POSTFIELDS, body.c_str());
    curl_easy_setopt(curl, CURLOPT_POSTFIELDSIZE, static_cast<long>(body.size()));
  } else if (method != "GET") {
    curl_easy_setopt(curl, CURLOPT_CUSTOMREQUEST, method.c_str());
    if (!body.empty()) {
      curl_easy_setopt(curl, CURLOPT_POSTFIELDS, body.c_str());
      curl_easy_setopt(curl, CURLOPT_POSTFIELDSIZE, static_cast<long>(body.size()));
    }
  }

  struct curl_slist* header_list = nullptr;
  for (const auto& [k, v] : headers) {
    std::string line = k + ": " + v;
    header_list = curl_slist_append(header_list, line.c_str());
  }
  if (header_list) {
    curl_easy_setopt(curl, CURLOPT_HTTPHEADER, header_list);
  }

  CURLcode res = curl_easy_perform(curl);
  if (res != CURLE_OK) {
    resp.error_message = curl_easy_strerror(res);
  } else {
    curl_easy_getinfo(curl, CURLINFO_RESPONSE_CODE, &resp.status_code);
  }

  if (header_list) curl_slist_free_all(header_list);
  curl_easy_cleanup(curl);
  return resp;
}

HttpResponse HttpClient::post_json(const std::string& url,
                                   const nlohmann::json& payload,
                                   const std::map<std::string, std::string>& headers,
                                   long timeout_ms) {
  auto merged = headers;
  merged["Content-Type"] = "application/json";
  return request("POST", url, payload.dump(), merged, timeout_ms);
}

HttpResponse HttpClient::get(const std::string& url,
                             const std::map<std::string, std::string>& headers,
                             long timeout_ms) {
  return request("GET", url, "", headers, timeout_ms);
}

HttpResponse HttpClient::del(const std::string& url,
                             const std::map<std::string, std::string>& headers,
                             long timeout_ms) {
  return request("DELETE", url, "", headers, timeout_ms);
}

}  // namespace aura
