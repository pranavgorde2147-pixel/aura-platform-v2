#include "server2/brain_client.hpp"

#include <future>
#include <sstream>

namespace aura::server2 {

BrainClient::BrainClient(std::string server3_url, std::string internal_token)
    : server3_url_(std::move(server3_url)), internal_token_(std::move(internal_token)) {
  while (!server3_url_.empty() && server3_url_.back() == '/') server3_url_.pop_back();
}

std::map<std::string, std::string> BrainClient::headers(const std::string& user_id,
                                                        const std::string& actor) const {
  return {
      {"X-Internal-Token", internal_token_},
      {"X-Aura-User-Id", user_id},
      {"X-Aura-Actor", actor},
  };
}

HttpResponse BrainClient::get(const std::string& path,
                              const std::string& user_id,
                              const std::string& actor,
                              bool exclude_special) const {
  auto h = headers(user_id, actor);
  if (exclude_special) h["X-Aura-Exclude-Special"] = "1";
  return HttpClient::get(server3_url_ + path, h, 45000);
}

HttpResponse BrainClient::post_json(const std::string& path,
                                    const std::string& user_id,
                                    const nlohmann::json& body,
                                    const std::string& actor) const {
  return HttpClient::post_json(server3_url_ + path, body, headers(user_id, actor), 45000);
}

HttpResponse BrainClient::put_json(const std::string& path,
                                   const std::string& user_id,
                                   const nlohmann::json& body,
                                   const std::string& actor) const {
  auto h = headers(user_id, actor);
  h["Content-Type"] = "application/json";
  return HttpClient::request("PUT", server3_url_ + path, body.dump(), h, 45000);
}

HttpResponse BrainClient::del(const std::string& path,
                              const std::string& user_id,
                              const std::string& actor) const {
  return HttpClient::del(server3_url_ + path, headers(user_id, actor), 45000);
}

nlohmann::json BrainClient::build_brain_context(const std::string& brain_id,
                                                const std::string& user_id,
                                                const std::string& query_hint,
                                                bool include_special) const {
  nlohmann::json ctx = nlohmann::json::object();

  auto f_summary = std::async(std::launch::async, [&] {
    return get("/internal/brains/" + brain_id + "/summary", user_id);
  });
  auto f_prefs = std::async(std::launch::async, [&] {
    return get("/internal/brains/" + brain_id + "/preferences", user_id);
  });
  auto f_mems = std::async(std::launch::async, [&] {
    if (!query_hint.empty()) {
      std::string enc;
      for (unsigned char c : query_hint) {
        if (std::isalnum(c) || c == '-' || c == '_' || c == '.') enc.push_back(static_cast<char>(c));
        else if (c == ' ') enc += "%20";
      }
      if (!enc.empty()) {
        auto sem = get("/internal/brains/" + brain_id + "/memories/semantic?q=" + enc + "&limit=20", user_id, "ai_runtime", !include_special);
        if (sem.ok()) return sem;
      }
    }
    return get("/internal/brains/" + brain_id + "/memories?limit=25", user_id, "ai_runtime", !include_special);
  });
  auto f_docs = std::async(std::launch::async, [&] {
    return get("/internal/brains/" + brain_id + "/documents", user_id, "ai_runtime", !include_special);
  });
  auto f_timeline = std::async(std::launch::async, [&] {
    return get("/internal/brains/" + brain_id + "/timeline?limit=12", user_id);
  });
  auto f_app_recs = std::async(std::launch::async, [&] {
    return get("/internal/brains/" + brain_id + "/app-records", user_id);
  });

  auto summary = f_summary.get();
  if (summary.ok()) ctx["summary"] = summary.json_or_empty().value("data", nlohmann::json::object());

  auto prefs = f_prefs.get();
  if (prefs.ok()) ctx["preferences"] = prefs.json_or_empty()["data"].value("preferences", nlohmann::json::array());

  auto mems = f_mems.get();
  if (mems.ok()) ctx["recent_memories"] = mems.json_or_empty()["data"].value("memories", nlohmann::json::array());

  auto docs = f_docs.get();
  if (docs.ok()) ctx["documents"] = docs.json_or_empty()["data"].value("documents", nlohmann::json::array());

  auto timeline = f_timeline.get();
  if (timeline.ok()) ctx["timeline"] = timeline.json_or_empty()["data"].value("timeline", nlohmann::json::array());

  auto app_recs = f_app_recs.get();
  if (app_recs.ok()) ctx["app_records"] = app_recs.json_or_empty()["data"].value("records", nlohmann::json::array());

  return ctx;
}

}  // namespace aura::server2
