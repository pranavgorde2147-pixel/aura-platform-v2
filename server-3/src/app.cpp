#include "server3/app.hpp"

#include "aura/crypto.hpp"
#include "aura/logger.hpp"
#include "aura/models.hpp"

namespace aura::server3 {

namespace {
void send_outcome(httplib::Response& res, const OpOutcome& outcome) {
  res.status = outcome.http_status;
  if (outcome.ok) {
    res.set_content(make_ok(outcome.data).dump(), "application/json");
  } else {
    res.set_content(make_error(outcome.error_code, outcome.error_message).dump(), "application/json");
  }
}

nlohmann::json parse_body(const httplib::Request& req) {
  if (req.body.empty()) return nlohmann::json::object();
  auto j = nlohmann::json::parse(req.body, nullptr, false);
  return j.is_discarded() ? nlohmann::json::object() : j;
}

std::string hdr(const httplib::Request& req, const char* key, const std::string& fallback = "") {
  if (req.has_header(key)) return req.get_header_value(key);
  return fallback;
}
}  // namespace

Server3App::Server3App(const Config& cfg)
    : cfg_(cfg), manager_(cfg.data_root, cfg.max_brain_storage_bytes), inspector_(manager_) {}

bool Server3App::authenticate_internal(const httplib::Request& req, httplib::Response& res) {
  if (!req.has_header("X-Internal-Token") ||
      !crypto::constant_time_equals(req.get_header_value("X-Internal-Token"),
                                    cfg_.internal_service_token)) {
    res.status = 401;
    res.set_content(make_error("UNAUTHORIZED_INTERNAL", "Invalid internal service token").dump(),
                    "application/json");
    return false;
  }
  return true;
}

void Server3App::setup_routes() {
  server_.Get("/health", [](const httplib::Request&, httplib::Response& res) {
    res.status = 200;
    res.set_content(make_ok({{"service", "aura-server-3"}, {"status", "healthy"}}).dump(),
                    "application/json");
  });

  server_.Get("/ready", [this](const httplib::Request&, httplib::Response& res) {
    bool ok = std::filesystem::exists(manager_.data_root() / "brains");
    res.status = ok ? 200 : 503;
    res.set_content(make_ok({{"service", "aura-server-3"}, {"ready", ok}}).dump(),
                    "application/json");
  });

  // Provision & lifecycle
  server_.Post("/internal/brains/provision", [this](const httplib::Request& req, httplib::Response& res) {
    if (!authenticate_internal(req, res)) return;
    auto body = parse_body(req);
    send_outcome(res,
                 manager_.provision_brain(body.value("brain_id", ""),
                                          body.value("user_id", ""),
                                          body.value("ai_identity", ""),
                                          body.value("display_name", "User")));
  });

  server_.Delete(R"(/internal/brains/([A-Za-z0-9_\-]+))",
                 [this](const httplib::Request& req, httplib::Response& res) {
                   if (!authenticate_internal(req, res)) return;
                   std::string brain_id = req.matches[1];
                   std::string user_id = hdr(req, "X-Aura-User-Id");
                   send_outcome(res, manager_.delete_brain(brain_id, user_id));
                 });

  server_.Get(R"(/internal/brains/([A-Za-z0-9_\-]+)/summary)",
              [this](const httplib::Request& req, httplib::Response& res) {
                if (!authenticate_internal(req, res)) return;
                send_outcome(res, manager_.get_brain_summary(req.matches[1], hdr(req, "X-Aura-User-Id")));
              });

  // Categories
  server_.Get(R"(/internal/brains/([A-Za-z0-9_\-]+)/categories)",
              [this](const httplib::Request& req, httplib::Response& res) {
                if (!authenticate_internal(req, res)) return;
                send_outcome(res, manager_.list_categories(req.matches[1], hdr(req, "X-Aura-User-Id")));
              });

  server_.Post(R"(/internal/brains/([A-Za-z0-9_\-]+)/categories)",
               [this](const httplib::Request& req, httplib::Response& res) {
                 if (!authenticate_internal(req, res)) return;
                 auto body = parse_body(req);
                 send_outcome(res,
                              manager_.create_category(req.matches[1],
                                                       hdr(req, "X-Aura-User-Id"),
                                                       body.value("name", ""),
                                                       body.value("description", ""),
                                                       hdr(req, "X-Aura-Actor", "user"),
                                                       body.value("user_request", "")));
               });

  // Memories
  server_.Get(R"(/internal/brains/([A-Za-z0-9_\-]+)/memories/semantic)",
              [this](const httplib::Request& req, httplib::Response& res) {
                if (!authenticate_internal(req, res)) return;
                std::string q = req.has_param("q") ? req.get_param_value("q") : "";
                int limit = req.has_param("limit") ? std::stoi(req.get_param_value("limit")) : 15;
                bool excl = hdr(req, "X-Aura-Exclude-Special", "0") == "1";
                send_outcome(res,
                             manager_.semantic_search_memories(req.matches[1],
                                                               hdr(req, "X-Aura-User-Id"),
                                                               q,
                                                               limit,
                                                               excl));
              });

  server_.Get(R"(/internal/brains/([A-Za-z0-9_\-]+)/memories)",
              [this](const httplib::Request& req, httplib::Response& res) {
                if (!authenticate_internal(req, res)) return;
                std::string q = req.has_param("q") ? req.get_param_value("q") : "";
                std::string cat = req.has_param("category") ? req.get_param_value("category") : "";
                std::string mtype = req.has_param("memory_type") ? req.get_param_value("memory_type") : "";
                std::string app = req.has_param("source_app") ? req.get_param_value("source_app") : "";
                int limit = req.has_param("limit") ? std::stoi(req.get_param_value("limit")) : 100;
                bool excl = hdr(req, "X-Aura-Exclude-Special", "0") == "1";
                send_outcome(res,
                             manager_.list_memories(req.matches[1],
                                                    hdr(req, "X-Aura-User-Id"),
                                                    q,
                                                    cat,
                                                    mtype,
                                                    app,
                                                    limit,
                                                    excl));
              });

  server_.Post(R"(/internal/brains/([A-Za-z0-9_\-]+)/memories)",
               [this](const httplib::Request& req, httplib::Response& res) {
                 if (!authenticate_internal(req, res)) return;
                 auto body = parse_body(req);
                 send_outcome(res,
                              manager_.create_memory(req.matches[1],
                                                     hdr(req, "X-Aura-User-Id"),
                                                     body,
                                                     hdr(req, "X-Aura-Actor", "user"),
                                                     body.value("user_request", "")));
               });

  server_.Put(R"(/internal/brains/([A-Za-z0-9_\-]+)/memories/(\d+))",
              [this](const httplib::Request& req, httplib::Response& res) {
                if (!authenticate_internal(req, res)) return;
                auto body = parse_body(req);
                long long mem_id = std::stoll(req.matches[2]);
                send_outcome(res,
                             manager_.update_memory(req.matches[1],
                                                    hdr(req, "X-Aura-User-Id"),
                                                    mem_id,
                                                    body,
                                                    hdr(req, "X-Aura-Actor", "user"),
                                                    body.value("user_request", "")));
              });

  server_.Delete(R"(/internal/brains/([A-Za-z0-9_\-]+)/memories/(\d+))",
                 [this](const httplib::Request& req, httplib::Response& res) {
                   if (!authenticate_internal(req, res)) return;
                   long long mem_id = std::stoll(req.matches[2]);
                   std::string user_req = req.has_param("user_request") ? req.get_param_value("user_request") : "";
                   send_outcome(res,
                                manager_.delete_memory(req.matches[1],
                                                       hdr(req, "X-Aura-User-Id"),
                                                       mem_id,
                                                       hdr(req, "X-Aura-Actor", "user"),
                                                       user_req));
                 });

  server_.Post(R"(/internal/brains/([A-Za-z0-9_\-]+)/relationships)",
               [this](const httplib::Request& req, httplib::Response& res) {
                 if (!authenticate_internal(req, res)) return;
                 auto body = parse_body(req);
                 send_outcome(res,
                              manager_.link_memories(req.matches[1],
                                                     hdr(req, "X-Aura-User-Id"),
                                                     body.value("source_memory_id", 0LL),
                                                     body.value("target_memory_id", 0LL),
                                                     body.value("relation_type", "related_to"),
                                                     body.value("source_app", "aura_brain"),
                                                     hdr(req, "X-Aura-Actor", "user")));
               });

  server_.Get(R"(/internal/brains/([A-Za-z0-9_\-]+)/relationships)",
              [this](const httplib::Request& req, httplib::Response& res) {
                if (!authenticate_internal(req, res)) return;
                send_outcome(res, manager_.list_relationships(req.matches[1], hdr(req, "X-Aura-User-Id")));
              });

  // Preferences
  server_.Get(R"(/internal/brains/([A-Za-z0-9_\-]+)/preferences)",
              [this](const httplib::Request& req, httplib::Response& res) {
                if (!authenticate_internal(req, res)) return;
                send_outcome(res, manager_.list_preferences(req.matches[1], hdr(req, "X-Aura-User-Id")));
              });

  server_.Post(R"(/internal/brains/([A-Za-z0-9_\-]+)/preferences)",
               [this](const httplib::Request& req, httplib::Response& res) {
                 if (!authenticate_internal(req, res)) return;
                 auto body = parse_body(req);
                 send_outcome(res,
                              manager_.upsert_preference(req.matches[1],
                                                         hdr(req, "X-Aura-User-Id"),
                                                         body,
                                                         hdr(req, "X-Aura-Actor", "user"),
                                                         body.value("user_request", "")));
               });

  server_.Delete(R"(/internal/brains/([A-Za-z0-9_\-]+)/preferences/([A-Za-z0-9_\-\.]+))",
                 [this](const httplib::Request& req, httplib::Response& res) {
                   if (!authenticate_internal(req, res)) return;
                   std::string user_req = req.has_param("user_request") ? req.get_param_value("user_request") : "";
                   send_outcome(res,
                                manager_.delete_preference(req.matches[1],
                                                           hdr(req, "X-Aura-User-Id"),
                                                           req.matches[2],
                                                           hdr(req, "X-Aura-Actor", "user"),
                                                           user_req));
                 });

  // Application Records
  server_.Get(R"(/internal/brains/([A-Za-z0-9_\-]+)/app-records)",
              [this](const httplib::Request& req, httplib::Response& res) {
                if (!authenticate_internal(req, res)) return;
                std::string app_id = req.has_param("app_id") ? req.get_param_value("app_id") : "";
                send_outcome(res,
                             manager_.list_app_records(req.matches[1], hdr(req, "X-Aura-User-Id"), app_id));
              });

  server_.Post(R"(/internal/brains/([A-Za-z0-9_\-]+)/app-records)",
               [this](const httplib::Request& req, httplib::Response& res) {
                 if (!authenticate_internal(req, res)) return;
                 auto body = parse_body(req);
                 send_outcome(res,
                              manager_.create_app_record(req.matches[1],
                                                         hdr(req, "X-Aura-User-Id"),
                                                         body,
                                                         hdr(req, "X-Aura-Actor", "app"),
                                                         body.value("user_request", "")));
               });

  server_.Put(R"(/internal/brains/([A-Za-z0-9_\-]+)/app-records/(\d+))",
              [this](const httplib::Request& req, httplib::Response& res) {
                if (!authenticate_internal(req, res)) return;
                auto body = parse_body(req);
                send_outcome(res,
                             manager_.update_app_record(req.matches[1],
                                                        hdr(req, "X-Aura-User-Id"),
                                                        std::stoll(req.matches[2]),
                                                        body,
                                                        hdr(req, "X-Aura-Actor", "app"),
                                                        body.value("user_request", "")));
              });

  server_.Delete(R"(/internal/brains/([A-Za-z0-9_\-]+)/app-records/(\d+))",
                 [this](const httplib::Request& req, httplib::Response& res) {
                   if (!authenticate_internal(req, res)) return;
                   std::string user_req = req.has_param("user_request") ? req.get_param_value("user_request") : "";
                   send_outcome(res,
                                manager_.delete_app_record(req.matches[1],
                                                           hdr(req, "X-Aura-User-Id"),
                                                           std::stoll(req.matches[2]),
                                                           hdr(req, "X-Aura-Actor", "app"),
                                                           user_req));
                 });

  // Timeline & Conversations
  server_.Get(R"(/internal/brains/([A-Za-z0-9_\-]+)/timeline)",
              [this](const httplib::Request& req, httplib::Response& res) {
                if (!authenticate_internal(req, res)) return;
                int limit = req.has_param("limit") ? std::stoi(req.get_param_value("limit")) : 100;
                send_outcome(res, manager_.get_timeline(req.matches[1], hdr(req, "X-Aura-User-Id"), limit));
              });

  server_.Get(R"(/internal/brains/([A-Za-z0-9_\-]+)/conversations)",
              [this](const httplib::Request& req, httplib::Response& res) {
                if (!authenticate_internal(req, res)) return;
                send_outcome(res, manager_.get_conversations(req.matches[1], hdr(req, "X-Aura-User-Id")));
              });

  server_.Get(R"(/internal/brains/([A-Za-z0-9_\-]+)/conversations/(\d+)/messages)",
              [this](const httplib::Request& req, httplib::Response& res) {
                if (!authenticate_internal(req, res)) return;
                send_outcome(res,
                             manager_.get_conversation_messages(req.matches[1],
                                                                hdr(req, "X-Aura-User-Id"),
                                                                std::stoll(req.matches[2])));
              });

  server_.Post(R"(/internal/brains/([A-Za-z0-9_\-]+)/conversations/append)",
               [this](const httplib::Request& req, httplib::Response& res) {
                 if (!authenticate_internal(req, res)) return;
                 auto body = parse_body(req);
                 send_outcome(res,
                              manager_.append_conversation_turn(req.matches[1],
                                                                hdr(req, "X-Aura-User-Id"),
                                                                body.value("conversation_id", 0LL),
                                                                body.value("title", ""),
                                                                body.value("source_app", "aura_home"),
                                                                body.value("user_message", ""),
                                                                body.value("assistant_message", ""),
                                                                body.value("tool_calls", nlohmann::json::array())));
               });

  // Documents (supports both JSON base64 upload and multipart form-data upload)
  server_.Get(R"(/internal/brains/([A-Za-z0-9_\-]+)/documents)",
              [this](const httplib::Request& req, httplib::Response& res) {
                if (!authenticate_internal(req, res)) return;
                std::string cat = req.has_param("category") ? req.get_param_value("category") : "";
                bool excl = hdr(req, "X-Aura-Exclude-Special", "0") == "1";
                send_outcome(res, manager_.list_documents(req.matches[1], hdr(req, "X-Aura-User-Id"), cat, excl));
              });

  server_.Post(R"(/internal/brains/([A-Za-z0-9_\-]+)/documents)",
               [this](const httplib::Request& req, httplib::Response& res) {
                 if (!authenticate_internal(req, res)) return;
                 std::string brain_id = req.matches[1];
                 std::string user_id = hdr(req, "X-Aura-User-Id");
                 std::string actor = hdr(req, "X-Aura-Actor", "user");

                 if (req.is_multipart_form_data() && req.has_file("file")) {
                   auto file = req.get_file_value("file");
                   std::string media_type = req.has_file("media_type")
                                                ? req.get_file_value("media_type").content
                                                : "documents";
                   std::string cat = req.has_file("category")
                                         ? req.get_file_value("category").content
                                         : "General";
                   std::string source_app = req.has_file("source_app")
                                                ? req.get_file_value("source_app").content
                                                : "aura_vault";
                   send_outcome(res,
                                manager_.upload_document(brain_id,
                                                         user_id,
                                                         file.filename,
                                                         media_type,
                                                         file.content_type,
                                                         cat,
                                                         source_app,
                                                         file.content,
                                                         actor));
                   return;
                 }

                 auto body = parse_body(req);
                 std::string raw_content;
                 if (body.contains("content_base64")) {
                   auto dec = crypto::base64_decode(body.value("content_base64", ""));
                   if (!dec) {
                     res.status = 400;
                     res.set_content(make_error("INVALID_BASE64", "Invalid content_base64").dump(),
                                     "application/json");
                     return;
                   }
                   raw_content = *dec;
                 } else {
                   raw_content = body.value("content", "");
                 }
                 send_outcome(res,
                              manager_.upload_document(brain_id,
                                                       user_id,
                                                       body.value("filename", "document.txt"),
                                                       body.value("media_type", "documents"),
                                                       body.value("mime_type", "text/plain"),
                                                       body.value("category", "General"),
                                                       body.value("source_app", "aura_vault"),
                                                       raw_content,
                                                       actor,
                                                       body.value("user_request", "")));
               });

  server_.Get(R"(/internal/brains/([A-Za-z0-9_\-]+)/documents/(\d+)/download)",
              [this](const httplib::Request& req, httplib::Response& res) {
                if (!authenticate_internal(req, res)) return;
                std::string bytes;
                std::string mime;
                std::string fname;
                bool excl = hdr(req, "X-Aura-Exclude-Special", "0") == "1";
                auto out = manager_.download_document(req.matches[1],
                                                      hdr(req, "X-Aura-User-Id"),
                                                      std::stoll(req.matches[2]),
                                                      bytes,
                                                      mime,
                                                      fname,
                                                      excl);
                if (!out.ok) {
                  send_outcome(res, out);
                  return;
                }
                res.status = 200;
                res.set_header("Content-Disposition", "attachment; filename=\"" + fname + "\"");
                res.set_content(bytes, mime);
              });

  server_.Put(R"(/internal/brains/([A-Za-z0-9_\-]+)/documents/(\d+))",
              [this](const httplib::Request& req, httplib::Response& res) {
                if (!authenticate_internal(req, res)) return;
                auto body = parse_body(req);
                send_outcome(res,
                             manager_.update_document(req.matches[1],
                                                      hdr(req, "X-Aura-User-Id"),
                                                      std::stoll(req.matches[2]),
                                                      body,
                                                      hdr(req, "X-Aura-Actor", "user"),
                                                      body.value("user_request", "")));
              });

  server_.Delete(R"(/internal/brains/([A-Za-z0-9_\-]+)/documents/(\d+))",
                 [this](const httplib::Request& req, httplib::Response& res) {
                   if (!authenticate_internal(req, res)) return;
                   std::string user_req = req.has_param("user_request") ? req.get_param_value("user_request") : "";
                   send_outcome(res,
                                manager_.delete_document(req.matches[1],
                                                         hdr(req, "X-Aura-User-Id"),
                                                         std::stoll(req.matches[2]),
                                                         hdr(req, "X-Aura-Actor", "user"),
                                                         user_req));
                 });

  // Versions, Export/Import, Backup
  server_.Get(R"(/internal/brains/([A-Za-z0-9_\-]+)/versions)",
              [this](const httplib::Request& req, httplib::Response& res) {
                if (!authenticate_internal(req, res)) return;
                std::string table = req.has_param("table") ? req.get_param_value("table") : "";
                long long rec_id = req.has_param("record_id") ? std::stoll(req.get_param_value("record_id")) : 0;
                send_outcome(res,
                             manager_.list_versions(req.matches[1], hdr(req, "X-Aura-User-Id"), table, rec_id));
              });

  server_.Post(R"(/internal/brains/([A-Za-z0-9_\-]+)/versions/(\d+)/restore)",
               [this](const httplib::Request& req, httplib::Response& res) {
                 if (!authenticate_internal(req, res)) return;
                 send_outcome(res,
                              manager_.restore_version(req.matches[1],
                                                       hdr(req, "X-Aura-User-Id"),
                                                       std::stoll(req.matches[2]),
                                                       hdr(req, "X-Aura-Actor", "user")));
               });

  server_.Post(R"(/internal/brains/([A-Za-z0-9_\-]+)/export)",
               [this](const httplib::Request& req, httplib::Response& res) {
                 if (!authenticate_internal(req, res)) return;
                 send_outcome(res, manager_.export_vault(req.matches[1], hdr(req, "X-Aura-User-Id")));
               });

  server_.Post(R"(/internal/brains/([A-Za-z0-9_\-]+)/import)",
               [this](const httplib::Request& req, httplib::Response& res) {
                 if (!authenticate_internal(req, res)) return;
                 send_outcome(res,
                              manager_.import_vault(req.matches[1],
                                                    hdr(req, "X-Aura-User-Id"),
                                                    parse_body(req),
                                                    hdr(req, "X-Aura-Actor", "user")));
               });

  server_.Post(R"(/internal/brains/([A-Za-z0-9_\-]+)/backup)",
               [this](const httplib::Request& req, httplib::Response& res) {
                 if (!authenticate_internal(req, res)) return;
                 send_outcome(res, manager_.create_backup(req.matches[1], hdr(req, "X-Aura-User-Id")));
               });

  server_.Post(R"(/internal/brains/([A-Za-z0-9_\-]+)/backup/encrypted)",
               [this](const httplib::Request& req, httplib::Response& res) {
                 if (!authenticate_internal(req, res)) return;
                 auto body = parse_body(req);
                 send_outcome(res,
                              manager_.create_encrypted_backup(req.matches[1],
                                                               hdr(req, "X-Aura-User-Id"),
                                                               body.value("passphrase", "")));
               });

  server_.Post(R"(/internal/brains/([A-Za-z0-9_\-]+)/restore/encrypted)",
               [this](const httplib::Request& req, httplib::Response& res) {
                 if (!authenticate_internal(req, res)) return;
                 auto body = parse_body(req);
                 send_outcome(res,
                              manager_.restore_encrypted_backup(req.matches[1],
                                                                hdr(req, "X-Aura-User-Id"),
                                                                body.value("passphrase", ""),
                                                                body.value("encrypted_payload", "")));
               });

  server_.Post(R"(/internal/brains/([A-Za-z0-9_\-]+)/ai-operations)",
               [this](const httplib::Request& req, httplib::Response& res) {
                 if (!authenticate_internal(req, res)) return;
                 send_outcome(res,
                              manager_.record_ai_operation(req.matches[1],
                                                             hdr(req, "X-Aura-User-Id"),
                                                             parse_body(req)));
               });

  // Database Inspector endpoints
  server_.Get("/internal/inspector/brains", [this](const httplib::Request& req, httplib::Response& res) {
    if (!authenticate_internal(req, res)) return;
    if (hdr(req, "X-Aura-Role") != "admin") {
      res.status = 403;
      res.set_content(make_error("ADMIN_REQUIRED", "Platform-level Brain explorer requires admin role").dump(),
                      "application/json");
      return;
    }
    send_outcome(res, inspector_.list_all_brains());
  });

  server_.Get(R"(/internal/inspector/brains/([A-Za-z0-9_\-]+)/tables)",
              [this](const httplib::Request& req, httplib::Response& res) {
                if (!authenticate_internal(req, res)) return;
                bool is_admin = hdr(req, "X-Aura-Role") == "admin";
                send_outcome(res, inspector_.list_tables(req.matches[1], hdr(req, "X-Aura-User-Id"), is_admin));
              });

  server_.Get(R"(/internal/inspector/brains/([A-Za-z0-9_\-]+)/tables/([A-Za-z0-9_]+))",
              [this](const httplib::Request& req, httplib::Response& res) {
                if (!authenticate_internal(req, res)) return;
                bool is_admin = hdr(req, "X-Aura-Role") == "admin";
                int limit = req.has_param("limit") ? std::stoi(req.get_param_value("limit")) : 100;
                int offset = req.has_param("offset") ? std::stoi(req.get_param_value("offset")) : 0;
                send_outcome(res,
                             inspector_.get_table_rows(req.matches[1],
                                                       hdr(req, "X-Aura-User-Id"),
                                                       is_admin,
                                                       req.matches[2],
                                                       limit,
                                                       offset));
              });

  server_.Get(R"(/internal/inspector/brains/([A-Za-z0-9_\-]+)/activity)",
              [this](const httplib::Request& req, httplib::Response& res) {
                if (!authenticate_internal(req, res)) return;
                bool is_admin = hdr(req, "X-Aura-Role") == "admin";
                int limit = req.has_param("limit") ? std::stoi(req.get_param_value("limit")) : 100;
                send_outcome(res,
                             inspector_.get_activity(req.matches[1],
                                                     hdr(req, "X-Aura-User-Id"),
                                                     is_admin,
                                                     limit));
              });
}

}  // namespace aura::server3
