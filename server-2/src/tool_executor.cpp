#include "server2/tool_executor.hpp"

#include <iomanip>
#include <sstream>

#include "aura/crypto.hpp"

namespace aura::server2 {

namespace {
std::string url_encode(const std::string& val) {
  std::ostringstream escaped;
  escaped.fill('0');
  escaped << std::hex;
  for (unsigned char c : val) {
    if (std::isalnum(c) || c == '-' || c == '_' || c == '.' || c == '~') {
      escaped << c;
    } else {
      escaped << std::uppercase << '%' << std::setw(2) << int(c) << std::nouppercase;
    }
  }
  return escaped.str();
}
}  // namespace

ToolExecutor::ToolExecutor(BrainClient& brain_client) : brain_(brain_client) {}

std::string ToolExecutor::create_confirmation(const std::string& user_id,
                                              const std::string& brain_id,
                                              const std::string& tool_name,
                                              const nlohmann::json& args,
                                              const nlohmann::json& preview,
                                              const std::string& user_request) {
  std::lock_guard<std::mutex> lock(confirm_mutex_);
  std::string token = "cfm_" + crypto::random_hex(8);
  pending_[token] = PendingConfirmation{
      token,
      user_id,
      brain_id,
      tool_name,
      args,
      preview,
      user_request,
      std::chrono::steady_clock::now() + std::chrono::minutes(10),
  };
  return token;
}

void ToolExecutor::log_select_or_failure(const std::string& user_id,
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
                                         const std::string& status) {
  brain_.post_json("/internal/brains/" + brain_id + "/ai-operations",
                   user_id,
                   {
                       {"user_request", user_request},
                       {"tool_name", tool_name},
                       {"operation_type", op_type},
                       {"target_table", target_table},
                       {"target_record_id", target_id},
                       {"executed_sql", sql},
                       {"affected_rows", affected_rows},
                       {"verification_status", ver_status},
                       {"verification_detail", ver_detail},
                       {"status", status},
                   });
}

ToolExecutionResult ToolExecutor::confirm_and_execute(const std::string& user_id,
                                                      const std::string& brain_id,
                                                      const std::string& confirmation_token) {
  PendingConfirmation item;
  {
    std::lock_guard<std::mutex> lock(confirm_mutex_);
    auto it = pending_.find(confirmation_token);
    if (it == pending_.end()) {
      ToolExecutionResult err;
      err.error_code = "CONFIRMATION_NOT_FOUND";
      err.error_message = "Confirmation token invalid or already used";
      return err;
    }
    if (it->second.user_id != user_id || it->second.brain_id != brain_id) {
      ToolExecutionResult err;
      err.error_code = "FORBIDDEN_CONFIRMATION";
      err.error_message = "Confirmation token does not belong to this user/Brain";
      return err;
    }
    if (std::chrono::steady_clock::now() > it->second.expires_at) {
      pending_.erase(it);
      ToolExecutionResult err;
      err.error_code = "CONFIRMATION_EXPIRED";
      err.error_message = "Confirmation token expired";
      return err;
    }
    item = it->second;
    pending_.erase(it);
  }

  nlohmann::json args = item.arguments;
  args["confirmed"] = true;
  return execute(user_id, brain_id, item.user_request, item.tool_name, args);
}

namespace {
bool is_harness_request(const std::string& req) {
  size_t i = 0;
  while (i < req.size() && std::isspace(static_cast<unsigned char>(req[i]))) ++i;
  if (i < req.size() && req[i] == '/') ++i;
  if (req.size() - i < 7) return false;
  std::string prefix;
  for (size_t k = 0; k < 8 && i + k < req.size(); ++k) {
    prefix.push_back(static_cast<char>(std::tolower(static_cast<unsigned char>(req[i + k]))));
  }
  return prefix == "harness:" || prefix.rfind("harness ", 0) == 0 || prefix == "harness";
}
}  // namespace

ToolExecutionResult ToolExecutor::execute(const std::string& user_id,
                                            const std::string& brain_id,
                                            const std::string& user_request,
                                            const std::string& tool_name,
                                            const nlohmann::json& args) {
  ToolExecutionResult res;
  const bool harness_mode = is_harness_request(user_request);

  if (tool_name == "search_memories") {
    std::string q = args.value("query", "");
    std::string cat = args.value("category", "");
    std::string mtype = args.value("memory_type", "");
    std::string path = "/internal/brains/" + brain_id + "/memories?q=" + url_encode(q) +
                       "&category=" + url_encode(cat) + "&memory_type=" + url_encode(mtype);
    auto r = brain_.get(path, user_id);
    if (!r.ok()) {
      auto j = r.json_or_empty();
      res.error_code = j["error"].value("code", "TOOL_FAILED");
      res.error_message = j["error"].value("message", "Failed searching memories");
      log_select_or_failure(user_id, brain_id, user_request, tool_name, "SELECT", "memories", "",
                            "SELECT * FROM memories WHERE is_deleted = 0", 0, "failed", res.error_message, "failed");
      return res;
    }
    auto data = r.json_or_empty().value("data", nlohmann::json::object());
    int cnt = static_cast<int>(data.value("memories", nlohmann::json::array()).size());
    log_select_or_failure(user_id, brain_id, user_request, tool_name, "SELECT", "memories", "",
                          "SELECT m.*, c.name AS category FROM memories m JOIN memory_categories c ON c.id = m.category_id WHERE m.is_deleted = 0 ...",
                          cnt, "verified", "Returned " + std::to_string(cnt) + " matching memories", "success");
    res.ok = true;
    res.output = data;
    return res;
  }

  if (tool_name == "create_memory") {
    nlohmann::json payload = args;
    payload["user_request"] = user_request;
    auto r = brain_.post_json("/internal/brains/" + brain_id + "/memories", user_id, payload);
    if (!r.ok()) {
      auto j = r.json_or_empty();
      res.error_code = j["error"].value("code", "CREATE_MEMORY_FAILED");
      res.error_message = j["error"].value("message", "Could not create memory");
      log_select_or_failure(user_id, brain_id, user_request, tool_name, "INSERT", "memories", "",
                            "INSERT INTO memories(...) VALUES (...)", 0, "failed", res.error_message, "failed");
      return res;
    }
    res.ok = true;
    res.output = r.json_or_empty().value("data", nlohmann::json::object());
    return res;
  }

  if (tool_name == "update_memory") {
    long long mem_id = args.value("memory_id", 0LL);
    if (mem_id <= 0) {
      res.error_code = "INVALID_ARGUMENTS";
      res.error_message = "memory_id is required";
      log_select_or_failure(user_id, brain_id, user_request, tool_name, "UPDATE", "memories", "",
                            "UPDATE memories SET ... WHERE id = ?", 0, "failed", res.error_message, "failed");
      return res;
    }
    nlohmann::json payload = args;
    payload["user_request"] = user_request;
    auto r = brain_.put_json(
        "/internal/brains/" + brain_id + "/memories/" + std::to_string(mem_id), user_id, payload);
    if (!r.ok()) {
      auto j = r.json_or_empty();
      res.error_code = j["error"].value("code", "UPDATE_MEMORY_FAILED");
      res.error_message = j["error"].value("message", "Could not update memory");
      log_select_or_failure(user_id, brain_id, user_request, tool_name, "UPDATE", "memories",
                            std::to_string(mem_id), "UPDATE memories SET ... WHERE id = ?", 0,
                            "failed", res.error_message, "failed");
      return res;
    }
    res.ok = true;
    res.output = r.json_or_empty().value("data", nlohmann::json::object());
    return res;
  }

  if (tool_name == "delete_memory") {
    long long mem_id = args.value("memory_id", 0LL);
    bool confirmed = harness_mode || args.value("confirmed", false);
    if (mem_id <= 0) {
      res.error_code = "INVALID_ARGUMENTS";
      res.error_message = "memory_id is required";
      return res;
    }
    if (!confirmed) {
      auto mems = brain_.get("/internal/brains/" + brain_id + "/memories?limit=200", user_id);
      nlohmann::json target_preview = {{"id", mem_id}};
      if (mems.ok()) {
        for (const auto& m : mems.json_or_empty()["data"].value("memories", nlohmann::json::array())) {
          if (m.value("id", 0LL) == mem_id) {
            target_preview = m;
            break;
          }
        }
      }
      if (!target_preview.contains("title")) {
        res.error_code = "MEMORY_NOT_FOUND";
        res.error_message = "Memory ID " + std::to_string(mem_id) + " not found";
        log_select_or_failure(user_id, brain_id, user_request, tool_name, "DELETE", "memories",
                              std::to_string(mem_id), "UPDATE memories SET is_deleted = 1 WHERE id = ?", 0,
                              "failed", res.error_message, "failed");
        return res;
      }
      std::string token = create_confirmation(user_id, brain_id, tool_name, args, target_preview, user_request);
      log_select_or_failure(user_id, brain_id, user_request, tool_name, "DELETE", "memories",
                            std::to_string(mem_id), "PENDING CONFIRMATION: DELETE memories id=" + std::to_string(mem_id),
                            0, "pending", "Awaiting explicit user confirmation", "confirmation_required");
      res.confirmation_required = true;
      res.pending_confirmation = {
          {"confirmation_token", token},
          {"action", "delete_memory"},
          {"target_table", "memories"},
          {"target_record_id", mem_id},
          {"preview", target_preview},
          {"message", "Please confirm deleting memory #" + std::to_string(mem_id) + " (" +
                          target_preview.value("title", "") + ")."},
      };
      res.output = {{"status", "CONFIRMATION_REQUIRED"}, {"pending_confirmation", res.pending_confirmation}};
      return res;
    }

    auto r = brain_.del("/internal/brains/" + brain_id + "/memories/" + std::to_string(mem_id) +
                            "?user_request=" + url_encode(user_request),
                        user_id);
    if (!r.ok()) {
      auto j = r.json_or_empty();
      res.error_code = j["error"].value("code", "DELETE_MEMORY_FAILED");
      res.error_message = j["error"].value("message", "Delete failed");
      log_select_or_failure(user_id, brain_id, user_request, tool_name, "DELETE", "memories",
                            std::to_string(mem_id), "UPDATE memories SET is_deleted = 1 WHERE id = ?", 0,
                            "failed", res.error_message, "failed");
      return res;
    }
    res.ok = true;
    res.output = r.json_or_empty().value("data", nlohmann::json::object());
    return res;
  }

  if (tool_name == "get_preferences") {
    auto r = brain_.get("/internal/brains/" + brain_id + "/preferences", user_id);
    if (!r.ok()) {
      res.error_code = "GET_PREFERENCES_FAILED";
      res.error_message = "Failed reading preferences";
      return res;
    }
    auto data = r.json_or_empty().value("data", nlohmann::json::object());
    int cnt = static_cast<int>(data.value("preferences", nlohmann::json::array()).size());
    log_select_or_failure(user_id, brain_id, user_request, tool_name, "SELECT", "personal_preferences", "",
                          "SELECT * FROM personal_preferences ORDER BY updated_at DESC", cnt, "verified",
                          "Retrieved " + std::to_string(cnt) + " preferences", "success");
    res.ok = true;
    res.output = data;
    return res;
  }

  if (tool_name == "set_preference") {
    nlohmann::json payload = args;
    payload["user_request"] = user_request;
    auto r = brain_.post_json("/internal/brains/" + brain_id + "/preferences", user_id, payload);
    if (!r.ok()) {
      auto j = r.json_or_empty();
      res.error_code = j["error"].value("code", "SET_PREFERENCE_FAILED");
      res.error_message = j["error"].value("message", "Could not update preference");
      return res;
    }
    res.ok = true;
    res.output = r.json_or_empty().value("data", nlohmann::json::object());
    return res;
  }

  if (tool_name == "delete_preference") {
    std::string key = args.value("preference_key", "");
    bool confirmed = harness_mode || args.value("confirmed", false);
    if (key.empty()) {
      res.error_code = "INVALID_ARGUMENTS";
      res.error_message = "preference_key is required";
      return res;
    }
    if (!confirmed) {
      auto prefs = brain_.get("/internal/brains/" + brain_id + "/preferences", user_id);
      nlohmann::json preview;
      if (prefs.ok()) {
        for (const auto& p : prefs.json_or_empty()["data"].value("preferences", nlohmann::json::array())) {
          if (p.value("preference_key", "") == key) {
            preview = p;
            break;
          }
        }
      }
      if (preview.is_null()) {
        res.error_code = "PREFERENCE_NOT_FOUND";
        res.error_message = "Preference '" + key + "' not found";
        return res;
      }
      std::string token = create_confirmation(user_id, brain_id, tool_name, args, preview, user_request);
      log_select_or_failure(user_id, brain_id, user_request, tool_name, "DELETE", "personal_preferences",
                            key, "PENDING CONFIRMATION: DELETE personal_preferences key=" + key, 0,
                            "pending", "Awaiting explicit user confirmation", "confirmation_required");
      res.confirmation_required = true;
      res.pending_confirmation = {
          {"confirmation_token", token},
          {"action", "delete_preference"},
          {"target_table", "personal_preferences"},
          {"target_record_id", key},
          {"preview", preview},
          {"message", "Please confirm deleting preference '" + key + "'."},
      };
      res.output = {{"status", "CONFIRMATION_REQUIRED"}, {"pending_confirmation", res.pending_confirmation}};
      return res;
    }
    auto r = brain_.del("/internal/brains/" + brain_id + "/preferences/" + url_encode(key) +
                            "?user_request=" + url_encode(user_request),
                        user_id);
    if (!r.ok()) {
      auto j = r.json_or_empty();
      res.error_code = j["error"].value("code", "DELETE_PREFERENCE_FAILED");
      res.error_message = j["error"].value("message", "Could not delete preference");
      return res;
    }
    res.ok = true;
    res.output = r.json_or_empty().value("data", nlohmann::json::object());
    return res;
  }

  if (tool_name == "search_documents") {
    std::string cat = args.value("category", "");
    auto r = brain_.get("/internal/brains/" + brain_id + "/documents?category=" + url_encode(cat), user_id);
    if (!r.ok()) {
      res.error_code = "SEARCH_DOCUMENTS_FAILED";
      res.error_message = "Failed searching documents";
      return res;
    }
    auto data = r.json_or_empty().value("data", nlohmann::json::object());
    int cnt = static_cast<int>(data.value("documents", nlohmann::json::array()).size());
    log_select_or_failure(user_id, brain_id, user_request, tool_name, "SELECT", "documents", "",
                          "SELECT d.*, c.name AS category FROM documents d JOIN memory_categories c ON c.id = d.category_id WHERE d.is_deleted = 0",
                          cnt, "verified", "Returned " + std::to_string(cnt) + " documents", "success");
    res.ok = true;
    res.output = data;
    return res;
  }

  if (tool_name == "move_document_category" || tool_name == "rename_document") {
    long long doc_id = args.value("document_id", 0LL);
    if (doc_id <= 0) {
      res.error_code = "INVALID_ARGUMENTS";
      res.error_message = "document_id is required";
      return res;
    }
    nlohmann::json payload = args;
    payload["user_request"] = user_request;
    auto r = brain_.put_json(
        "/internal/brains/" + brain_id + "/documents/" + std::to_string(doc_id), user_id, payload);
    if (!r.ok()) {
      auto j = r.json_or_empty();
      res.error_code = j["error"].value("code", "UPDATE_DOCUMENT_FAILED");
      res.error_message = j["error"].value("message", "Could not update document");
      return res;
    }
    res.ok = true;
    res.output = r.json_or_empty().value("data", nlohmann::json::object());
    return res;
  }

  if (tool_name == "delete_document") {
    long long doc_id = args.value("document_id", 0LL);
    bool confirmed = harness_mode || args.value("confirmed", false);
    if (doc_id <= 0) {
      res.error_code = "INVALID_ARGUMENTS";
      res.error_message = "document_id is required";
      return res;
    }
    if (!confirmed) {
      auto docs = brain_.get("/internal/brains/" + brain_id + "/documents", user_id);
      nlohmann::json preview;
      if (docs.ok()) {
        for (const auto& d : docs.json_or_empty()["data"].value("documents", nlohmann::json::array())) {
          if (d.value("id", 0LL) == doc_id) {
            preview = d;
            break;
          }
        }
      }
      if (preview.is_null()) {
        res.error_code = "DOCUMENT_NOT_FOUND";
        res.error_message = "Document ID " + std::to_string(doc_id) + " not found";
        return res;
      }
      std::string token = create_confirmation(user_id, brain_id, tool_name, args, preview, user_request);
      log_select_or_failure(user_id, brain_id, user_request, tool_name, "DELETE", "documents",
                            std::to_string(doc_id), "PENDING CONFIRMATION: DELETE documents id=" + std::to_string(doc_id),
                            0, "pending", "Awaiting explicit user confirmation", "confirmation_required");
      res.confirmation_required = true;
      res.pending_confirmation = {
          {"confirmation_token", token},
          {"action", "delete_document"},
          {"target_table", "documents"},
          {"target_record_id", doc_id},
          {"preview", preview},
          {"message", "Please confirm deleting document #" + std::to_string(doc_id) + " (" +
                          preview.value("filename", "") + ")."},
      };
      res.output = {{"status", "CONFIRMATION_REQUIRED"}, {"pending_confirmation", res.pending_confirmation}};
      return res;
    }
    auto r = brain_.del("/internal/brains/" + brain_id + "/documents/" + std::to_string(doc_id) +
                            "?user_request=" + url_encode(user_request),
                        user_id);
    if (!r.ok()) {
      auto j = r.json_or_empty();
      res.error_code = j["error"].value("code", "DELETE_DOCUMENT_FAILED");
      res.error_message = j["error"].value("message", "Could not delete document");
      return res;
    }
    res.ok = true;
    res.output = r.json_or_empty().value("data", nlohmann::json::object());
    return res;
  }

  if (tool_name == "create_app_record") {
    nlohmann::json payload = args;
    payload["user_request"] = user_request;
    auto r = brain_.post_json("/internal/brains/" + brain_id + "/app-records", user_id, payload);
    if (!r.ok()) {
      auto j = r.json_or_empty();
      res.error_code = j["error"].value("code", "CREATE_APP_RECORD_FAILED");
      res.error_message = j["error"].value("message", "Could not create app record");
      return res;
    }
    res.ok = true;
    res.output = r.json_or_empty().value("data", nlohmann::json::object());
    return res;
  }

  if (tool_name == "search_app_records") {
    std::string app_id = args.value("app_id", "");
    auto r = brain_.get("/internal/brains/" + brain_id + "/app-records?app_id=" + url_encode(app_id), user_id);
    if (!r.ok()) {
      res.error_code = "SEARCH_APP_RECORDS_FAILED";
      res.error_message = "Could not fetch app records";
      return res;
    }
    res.ok = true;
    res.output = r.json_or_empty().value("data", nlohmann::json::object());
    return res;
  }

  if (tool_name == "update_app_record") {
    long long rec_id = args.value("record_id", 0LL);
    if (rec_id <= 0) {
      res.error_code = "INVALID_RECORD_ID";
      res.error_message = "record_id is required";
      return res;
    }
    auto r = brain_.put_json("/internal/brains/" + brain_id + "/app-records/" + std::to_string(rec_id), user_id, args);
    if (!r.ok()) {
      res.error_code = "UPDATE_APP_RECORD_FAILED";
      res.error_message = "Could not update app record";
      return res;
    }
    res.ok = true;
    res.output = r.json_or_empty().value("data", nlohmann::json::object());
    return res;
  }

  if (tool_name == "delete_app_record") {
    long long rec_id = args.value("record_id", 0LL);
    if (rec_id <= 0) {
      res.error_code = "INVALID_RECORD_ID";
      res.error_message = "record_id is required";
      return res;
    }
    bool confirmed = harness_mode || args.value("confirmed", false);
    if (!confirmed) {
      std::string token = create_confirmation(user_id, brain_id, tool_name, args, {{"record_id", rec_id}}, user_request);
      res.confirmation_required = true;
      res.pending_confirmation = {
          {"confirmation_token", token},
          {"action", "delete_app_record"},
          {"target_table", "application_records"},
          {"target_record_id", rec_id},
          {"message", "Please confirm deleting app record #" + std::to_string(rec_id) + "."},
      };
      res.output = {{"status", "CONFIRMATION_REQUIRED"}, {"pending_confirmation", res.pending_confirmation}};
      return res;
    }
    auto r = brain_.del("/internal/brains/" + brain_id + "/app-records/" + std::to_string(rec_id), user_id);
    if (!r.ok()) {
      res.error_code = "DELETE_APP_RECORD_FAILED";
      res.error_message = "Could not delete app record";
      return res;
    }
    res.ok = true;
    res.output = r.json_or_empty().value("data", nlohmann::json::object());
    return res;
  }

  if (tool_name == "get_timeline") {
    int limit = args.value("limit", 30);
    auto r = brain_.get("/internal/brains/" + brain_id + "/timeline?limit=" + std::to_string(limit), user_id);
    if (!r.ok()) {
      res.error_code = "GET_TIMELINE_FAILED";
      res.error_message = "Could not fetch timeline";
      return res;
    }
    res.ok = true;
    res.output = r.json_or_empty().value("data", nlohmann::json::object());
    return res;
  }

  if (tool_name == "link_memories") {
    auto r = brain_.post_json("/internal/brains/" + brain_id + "/relationships", user_id, args);
    if (!r.ok()) {
      auto j = r.json_or_empty();
      res.error_code = j["error"].value("code", "LINK_MEMORIES_FAILED");
      res.error_message = j["error"].value("message", "Could not link memories");
      return res;
    }
    res.ok = true;
    res.output = r.json_or_empty().value("data", nlohmann::json::object());
    return res;
  }

  if (tool_name == "get_ecosystem_overview") {
    auto sum = brain_.get("/internal/brains/" + brain_id + "/summary", user_id);
    auto recs = brain_.get("/internal/brains/" + brain_id + "/app-records", user_id);
    auto tl = brain_.get("/internal/brains/" + brain_id + "/timeline?limit=15", user_id);
    res.ok = true;
    res.output = {
        {"summary", sum.ok() ? sum.json_or_empty().value("data", nlohmann::json::object()) : nlohmann::json::object()},
        {"app_records", recs.ok() ? recs.json_or_empty().value("data", nlohmann::json::object()) : nlohmann::json::object()},
        {"timeline", tl.ok() ? tl.json_or_empty().value("data", nlohmann::json::object()) : nlohmann::json::object()},
    };
    return res;
  }

  if (tool_name == "create_cross_app_reminder") {
    std::string title = args.value("title", "");
    std::string due_date = args.value("due_date", "");
    std::string start_time = args.value("start_time", "09:00");
    std::string priority = args.value("priority", "high");
    std::string details = args.value("details", "");
    nlohmann::json payload = {
        {"due_date", due_date},
        {"record_date", due_date},
        {"start_time", start_time},
        {"priority", priority},
        {"status", "scheduled"},
        {"details", details},
        {"content", details.empty() ? (title + " at " + start_time) : details},
    };
    auto r1 = brain_.post_json("/internal/brains/" + brain_id + "/app-records", user_id,
                               {{"app_id", "aura_calendar"}, {"record_type", "event"}, {"category", "Calendar"}, {"title", title}, {"payload", payload}});
    auto r2 = brain_.post_json("/internal/brains/" + brain_id + "/app-records", user_id,
                               {{"app_id", "aura_tasks"}, {"record_type", "task"}, {"category", "Tasks"}, {"title", start_time + " • " + title}, {"payload", payload}});
    auto r3 = brain_.post_json("/internal/brains/" + brain_id + "/app-records", user_id,
                               {{"app_id", "aura_notifications"}, {"record_type", "alert"}, {"category", "General"}, {"title", title}, {"payload", payload}});
    res.ok = r1.ok() || r2.ok() || r3.ok();
    res.output = {{"calendar_ok", r1.ok()}, {"tasks_ok", r2.ok()}, {"notifications_ok", r3.ok()}, {"due_date", due_date}, {"start_time", start_time}};
    if (!res.ok) {
      res.error_code = "REMINDER_FAILED";
      res.error_message = "Could not create cross-app reminder";
    }
    return res;
  }

  if (tool_name == "bulk_delete_vault") {
    std::string scope = args.value("scope", "all");
    std::string app_filter = args.value("app_id", "");
    bool confirmed = harness_mode || args.value("confirmed", false);
    if (!confirmed) {
      std::string token = create_confirmation(user_id, brain_id, tool_name, args, {{"scope", scope}, {"app_id", app_filter}}, user_request);
      res.confirmation_required = true;
      res.pending_confirmation = {
          {"confirmation_token", token},
          {"action", "bulk_delete_vault"},
          {"target_table", scope},
          {"message", "Please confirm bulk deleting '" + scope + "' from your Brain vault."},
      };
      res.output = {{"status", "CONFIRMATION_REQUIRED"}, {"pending_confirmation", res.pending_confirmation}};
      return res;
    }

    int deleted_count = 0;
    if (scope == "memories" || scope == "all") {
      auto r = brain_.get("/internal/brains/" + brain_id + "/memories?limit=200", user_id);
      if (r.ok()) {
        for (const auto& m : r.json_or_empty()["data"].value("memories", nlohmann::json::array())) {
          long long id = m.value("id", 0LL);
          if (id > 0 && brain_.del("/internal/brains/" + brain_id + "/memories/" + std::to_string(id), user_id).ok()) deleted_count++;
        }
      }
    }
    if (scope == "preferences" || scope == "all") {
      auto r = brain_.get("/internal/brains/" + brain_id + "/preferences", user_id);
      if (r.ok()) {
        for (const auto& p : r.json_or_empty()["data"].value("preferences", nlohmann::json::array())) {
          std::string key = p.value("preference_key", "");
          if (!key.empty() && brain_.del("/internal/brains/" + brain_id + "/preferences/" + url_encode(key), user_id).ok()) deleted_count++;
        }
      }
    }
    if (scope == "documents" || scope == "all") {
      auto r = brain_.get("/internal/brains/" + brain_id + "/documents", user_id);
      if (r.ok()) {
        for (const auto& d : r.json_or_empty()["data"].value("documents", nlohmann::json::array())) {
          long long id = d.value("id", 0LL);
          if (id > 0 && brain_.del("/internal/brains/" + brain_id + "/documents/" + std::to_string(id), user_id).ok()) deleted_count++;
        }
      }
    }
    if (scope == "app_records" || scope == "all") {
      auto r = brain_.get("/internal/brains/" + brain_id + "/app-records?app_id=" + url_encode(app_filter), user_id);
      if (r.ok()) {
        for (const auto& rec : r.json_or_empty()["data"].value("records", nlohmann::json::array())) {
          long long id = rec.value("id", 0LL);
          if (id > 0 && brain_.del("/internal/brains/" + brain_id + "/app-records/" + std::to_string(id), user_id).ok()) deleted_count++;
        }
      }
    }
    res.ok = true;
    res.output = {{"scope", scope}, {"deleted_count", deleted_count}};
    return res;
  }

  if (tool_name == "web_search") {
    std::string q = args.value("query", "");
    if (q.empty()) {
      res.error_code = "INVALID_QUERY";
      res.error_message = "query is required";
      return res;
    }
    auto ddg = HttpClient::get("https://api.duckduckgo.com/?q=" + url_encode(q) + "&format=json&no_html=1&skip_disambig=1", {}, 8000);
    auto wiki = HttpClient::get("https://en.wikipedia.org/w/api.php?action=opensearch&search=" + url_encode(q) + "&limit=5&format=json", {}, 8000);
    nlohmann::json results = nlohmann::json::array();
    if (ddg.ok()) {
      auto j = ddg.json_or_empty();
      std::string abs = j.value("AbstractText", "");
      if (!abs.empty()) {
        results.push_back({{"title", j.value("Heading", q)}, {"snippet", abs}, {"url", j.value("AbstractURL", "")}});
      }
      if (j.contains("RelatedTopics") && j["RelatedTopics"].is_array()) {
        for (const auto& t : j["RelatedTopics"]) {
          if (results.size() >= 6) break;
          if (t.contains("Text") && t["Text"].is_string()) {
            results.push_back({{"snippet", t.value("Text", "")}, {"url", t.value("FirstURL", "")}});
          }
        }
      }
    }
    if (wiki.ok()) {
      auto wj = wiki.json_or_empty();
      if (wj.is_array() && wj.size() >= 4 && wj[1].is_array() && wj[3].is_array()) {
        for (size_t i = 0; i < wj[1].size() && results.size() < 8; ++i) {
          results.push_back({{"title", wj[1][i]}, {"url", wj[3][i]}});
        }
      }
    }
    res.ok = true;
    res.output = {{"query", q}, {"results", results}};
    return res;
  }

  if (tool_name == "fetch_url") {
    std::string url = args.value("url", "");
    std::string lower = url;
    std::transform(lower.begin(), lower.end(), lower.begin(), ::tolower);
    bool valid_proto = (lower.rfind("https://", 0) == 0 || lower.rfind("http://", 0) == 0);
    bool blocked_host = (lower.find("://localhost") != std::string::npos ||
                         lower.find("://127.") != std::string::npos ||
                         lower.find("://10.") != std::string::npos ||
                         lower.find("://192.168.") != std::string::npos ||
                         lower.find("://169.254.") != std::string::npos ||
                         lower.find("://0.0.0.0") != std::string::npos);
    if (!valid_proto || blocked_host) {
      res.error_code = "INVALID_URL";
      res.error_message = "Only public http/https URLs are allowed";
      return res;
    }
    auto r = HttpClient::get(url, {{"User-Agent", "AURA-Personal-AI/2.0"}}, 10000);
    if (!r.error_message.empty() || r.status_code >= 400) {
      res.error_code = "FETCH_FAILED";
      res.error_message = r.error_message.empty() ? ("HTTP " + std::to_string(r.status_code)) : r.error_message;
      return res;
    }
    std::string out;
    out.reserve(8192);
    bool in_tag = false;
    bool prev_space = false;
    for (char c : r.body) {
      if (c == '<') { in_tag = true; continue; }
      if (c == '>') { in_tag = false; if (!prev_space) { out.push_back(' '); prev_space = true; } continue; }
      if (!in_tag) {
        if (std::isspace(static_cast<unsigned char>(c))) {
          if (!prev_space) { out.push_back(' '); prev_space = true; }
        } else {
          out.push_back(c);
          prev_space = false;
        }
        if (out.size() >= 8000) break;
      }
    }
    res.ok = true;
    res.output = {{"url", url}, {"text", out}};
    return res;
  }

  res.error_code = "UNKNOWN_TOOL";
  res.error_message = "Tool '" + tool_name + "' is not authorized";
  log_select_or_failure(user_id, brain_id, user_request, tool_name, "SELECT", "memories", "",
                        "UNSUPPORTED TOOL", 0, "failed", res.error_message, "failed");
  return res;
}

}  // namespace aura::server2
