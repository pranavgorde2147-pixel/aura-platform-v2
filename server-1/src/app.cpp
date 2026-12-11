#include "server1/app.hpp"

#include <chrono>
#include <cstdio>
#include <filesystem>
#include <fstream>
#include <future>
#include <sstream>
#include <thread>

#include "aura/crypto.hpp"
#include "aura/http_client.hpp"
#include "aura/logger.hpp"
#include "aura/validator.hpp"

namespace aura::server1 {

namespace {
nlohmann::json parse_body(const httplib::Request& req) {
  if (req.body.empty()) return nlohmann::json::object();
  auto j = nlohmann::json::parse(req.body, nullptr, false);
  return j.is_discarded() ? nlohmann::json::object() : j;
}

void send_upstream(httplib::Response& res, const HttpResponse& upstream) {
  if (!upstream.error_message.empty()) {
    res.status = 502;
    res.set_content(
        make_error("UPSTREAM_UNAVAILABLE", "Downstream service waking up or unreachable: " + upstream.error_message).dump(),
        "application/json");
    return;
  }
  res.status = static_cast<int>(upstream.status_code);
  res.set_content(upstream.body, "application/json");
}

bool is_transient_upstream(const HttpResponse& r) {
  return !r.error_message.empty() || r.status_code == 502 || r.status_code == 503 || r.status_code == 504;
}

HttpResponse request_with_retry(const std::string& method,
                                const std::string& url,
                                const std::string& body,
                                const std::map<std::string, std::string>& headers,
                                long timeout_ms,
                                int max_attempts = 3) {
  HttpResponse resp;
  for (int attempt = 0; attempt < max_attempts; ++attempt) {
    resp = HttpClient::request(method, url, body, headers, timeout_ms);
    if (!is_transient_upstream(resp) || attempt + 1 == max_attempts) {
      return resp;
    }
    std::this_thread::sleep_for(std::chrono::milliseconds(2000 * (attempt + 1)));
  }
  return resp;
}

HttpResponse post_json_with_retry(const std::string& url,
                                  const nlohmann::json& body,
                                  const std::map<std::string, std::string>& headers,
                                  long timeout_ms,
                                  int max_attempts = 3) {
  auto h = headers;
  h["Content-Type"] = "application/json";
  return request_with_retry("POST", url, body.dump(), h, timeout_ms, max_attempts);
}

std::string build_query_string(const httplib::Request& req) {
  if (req.params.empty()) return "";
  std::ostringstream oss;
  bool first = true;
  for (const auto& [k, v] : req.params) {
    if (k == "token") continue;
    oss << (first ? "?" : "&") << k << "=" << v;
    first = false;
  }
  return oss.str();
}
}  // namespace

Server1App::Server1App(const Config& cfg) : cfg_(cfg), db_(cfg.database_url) {}

bool Server1App::init() { return db_.connect_and_migrate(); }

bool Server1App::check_rate_limit(const std::string& key, int max_per_min) {
  std::lock_guard<std::mutex> lock(rate_mutex_);
  auto now = std::chrono::steady_clock::now();
  auto it = rate_buckets_.find(key);
  if (it == rate_buckets_.end() || now > it->second.second) {
    rate_buckets_[key] = {1, now + std::chrono::minutes(1)};
    return true;
  }
  if (it->second.first >= max_per_min) return false;
  it->second.first++;
  return true;
}

std::optional<AuthContext> Server1App::authenticate_request(const httplib::Request& req,
                                                            httplib::Response& res) {
  std::string token;
  if (req.has_header("Authorization")) {
    std::string auth = req.get_header_value("Authorization");
    if (auth.rfind("Bearer ", 0) == 0) token = auth.substr(7);
  } else if (req.has_param("token")) {
    token = req.get_param_value("token");
  }

  if (token.empty()) {
    res.status = 401;
    res.set_content(make_error("UNAUTHORIZED", "Missing Bearer token").dump(), "application/json");
    return std::nullopt;
  }

  auto claims = crypto::verify_jwt(token, cfg_.jwt_secret);
  if (!claims) {
    res.status = 401;
    res.set_content(make_error("INVALID_TOKEN", "Invalid or expired token").dump(), "application/json");
    return std::nullopt;
  }

  std::string user_id = claims->value("sub", "");
  auto ures = db_.query(
      "SELECT u.user_id, u.email, u.full_name, u.role, u.is_active, b.brain_id, b.ai_identity, b.status "
      "FROM users u LEFT JOIN brains b ON b.user_id = u.user_id WHERE u.user_id = $1 LIMIT 1;",
      {user_id});

  if (!ures.ok || ures.rows.empty()) {
    res.status = 401;
    res.set_content(make_error("USER_NOT_FOUND", "Authenticated user no longer exists").dump(),
                    "application/json");
    return std::nullopt;
  }

  const auto& row = ures.rows[0];
  AuthContext ctx;
  ctx.user_id = row.value("user_id", "");
  ctx.email = row.value("email", "");
  ctx.full_name = row.value("full_name", "");
  ctx.role = row.value("role", "user");
  ctx.brain_id = row["brain_id"].is_string() ? row["brain_id"].get<std::string>() : "";
  ctx.ai_identity = row["ai_identity"].is_string() ? row["ai_identity"].get<std::string>() : "";
  ctx.request_id = req.has_header("X-Request-Id") ? req.get_header_value("X-Request-Id")
                                                  : ("req_" + crypto::random_hex(6));
  return ctx;
}

std::map<std::string, std::string> Server1App::internal_headers(const AuthContext& ctx,
                                                                const std::string& actor) const {
  return {
      {"X-Internal-Token", cfg_.internal_service_token},
      {"X-Aura-User-Id", ctx.user_id},
      {"X-Aura-Brain-Id", ctx.brain_id},
      {"X-Aura-Role", ctx.role},
      {"X-Aura-Actor", actor},
      {"X-Request-Id", ctx.request_id},
  };
}

void Server1App::proxy_to_server3(const httplib::Request& req,
                                  httplib::Response& res,
                                  const AuthContext& ctx,
                                  const std::string& method,
                                  const std::string& s3_path,
                                  const std::string& actor) {
  if (ctx.brain_id.empty()) {
    res.status = 409;
    res.set_content(make_error("BRAIN_NOT_READY", "User Brain is not provisioned").dump(),
                    "application/json");
    return;
  }
  std::string client_app = req.has_header("X-Aura-Client-App") ? req.get_header_value("X-Aura-Client-App") : "";
  bool is_non_core = !client_app.empty() && client_app != "aura_core" && client_app != "aura_home";
  if (is_non_core) {
    if (req.has_param("category")) {
      std::string cat_l = req.get_param_value("category");
      std::transform(cat_l.begin(), cat_l.end(), cat_l.begin(), ::tolower);
      if (cat_l == "specialvault") {
        res.status = 403;
        res.set_content(make_error("SPECIAL_VAULT_CORE_ONLY", "Special Document Vault is accessible only from AURA Core").dump(),
                        "application/json");
        return;
      }
    }
  }
  std::string url = cfg_.server3_url + s3_path + build_query_string(req);
  auto headers = internal_headers(ctx, actor);
  if (is_non_core) headers["X-Aura-Exclude-Special"] = "1";
  if (!req.body.empty()) headers["Content-Type"] = "application/json";
  auto resp = request_with_retry(method, url, req.body, headers, 45000);
  send_upstream(res, resp);
}

void Server1App::setup_static_frontend() {
  std::filesystem::path dir(cfg_.frontend_dir);
  if (!std::filesystem::exists(dir)) return;

  auto serve_file = [dir](const std::string& rel, const std::string& mime, httplib::Response& res) {
    auto full = validator::safe_join_under_root(dir, rel);
    if (!full || !std::filesystem::exists(*full)) {
      res.status = 404;
      res.set_content("Not found", "text/plain");
      return;
    }
    std::ifstream in(*full, std::ios::binary);
    std::ostringstream ss;
    ss << in.rdbuf();
    res.status = 200;
    res.set_content(ss.str(), mime);
  };

  server_.Get("/", [serve_file](const httplib::Request&, httplib::Response& res) {
    serve_file("index.html", "text/html; charset=utf-8", res);
  });
  server_.Get("/styles.css", [serve_file](const httplib::Request&, httplib::Response& res) {
    serve_file("styles.css", "text/css; charset=utf-8", res);
  });
  server_.Get("/app.js", [serve_file](const httplib::Request&, httplib::Response& res) {
    serve_file("app.js", "application/javascript; charset=utf-8", res);
  });
}

void Server1App::setup_routes() {
  server_.set_pre_routing_handler([this](const httplib::Request& req, httplib::Response& res) {
    res.set_header("X-Content-Type-Options", "nosniff");
    res.set_header("X-Frame-Options", "DENY");
    res.set_header("Access-Control-Allow-Origin", "*");
    res.set_header("Access-Control-Allow-Headers", "Authorization, Content-Type, X-Request-Id, X-Aura-Client-App");
    res.set_header("Access-Control-Allow-Methods", "GET, POST, PUT, DELETE, OPTIONS");
    if (req.method == "OPTIONS") {
      res.status = 204;
      return httplib::Server::HandlerResponse::Handled;
    }
    if (!check_rate_limit(req.remote_addr.empty() ? "local" : req.remote_addr, 300)) {
      res.status = 429;
      res.set_content(make_error("RATE_LIMITED", "Too many requests").dump(), "application/json");
      return httplib::Server::HandlerResponse::Handled;
    }
    return httplib::Server::HandlerResponse::Unhandled;
  });

  // Health & Ready
  server_.Get("/health", [this](const httplib::Request&, httplib::Response& res) {
    res.status = 200;
    res.set_content(
        make_ok({{"service", "aura-server-1"},
                 {"status", "healthy"},
                 {"platform_db", db_.is_postgres() ? "postgresql" : "sqlite"}})
            .dump(),
        "application/json");
  });

  server_.Get("/ready", [this](const httplib::Request&, httplib::Response& res) {
    bool db_ok = db_.is_connected();
    auto s2 = HttpClient::get(cfg_.server2_url + "/health", {}, 2500);
    bool s3_ok = false;
    if (cfg_.server3_url == cfg_.server2_url) {
      auto s3_via_s2 = HttpClient::get(cfg_.server2_url + "/ready", {}, 2500);
      s3_ok = s3_via_s2.ok();
    } else {
      auto s3 = HttpClient::get(cfg_.server3_url + "/health", {}, 2500);
      s3_ok = s3.ok();
    }
    bool all_ok = db_ok && s2.ok() && s3_ok;
    res.status = all_ok ? 200 : 503;
    res.set_content(
        make_ok({{"ready", all_ok},
                 {"platform_db", db_ok},
                 {"server2_healthy", s2.ok()},
                 {"server3_healthy", s3_ok}})
            .dump(),
        "application/json");
  });

  // Auth: Register + Transactional Brain Provisioning
  server_.Post("/api/auth/register", [this](const httplib::Request& req, httplib::Response& res) {
    auto body = parse_body(req);
    std::string client_app = req.has_header("X-Aura-Client-App")
                                 ? req.get_header_value("X-Aura-Client-App")
                                 : body.value("client_app", "aura_core");
    if (client_app != "aura_core") {
      res.status = 403;
      res.set_content(
          make_error("CORE_APP_REQUIRED",
                     "Account creation is only permitted from AURA Core. Other apps must sign in with an existing account.")
              .dump(),
          "application/json");
      return;
    }
    std::string email = body.value("email", "");
    std::string password = body.value("password", "");
    std::string full_name = body.value("full_name", "");
    if (!validator::is_valid_email(email)) {
      res.status = 400;
      res.set_content(make_error("INVALID_EMAIL", "Valid email address is required").dump(),
                      "application/json");
      return;
    }
    if (password.size() < 6) {
      res.status = 400;
      res.set_content(make_error("WEAK_PASSWORD", "Password must be at least 6 characters").dump(),
                      "application/json");
      return;
    }
    if (full_name.empty()) full_name = email.substr(0, email.find('@'));

    // Check duplicate email
    auto dup = db_.query("SELECT user_id FROM users WHERE lower(email) = lower($1) LIMIT 1;", {email});
    if (!dup.ok) {
      res.status = 500;
      res.set_content(make_error("DB_ERROR", dup.error).dump(), "application/json");
      return;
    }
    if (!dup.rows.empty()) {
      res.status = 409;
      res.set_content(make_error("EMAIL_EXISTS", "Email is already registered").dump(),
                      "application/json");
      return;
    }

    // Optional admin role only when matching bootstrap secret or explicitly requested in non-prod
    std::string role = "user";
    std::string requested_role = body.value("role", "user");
    std::string admin_secret = get_env_or("AURA_ADMIN_BOOTSTRAP_SECRET", "");
    if (requested_role == "admin") {
      if (!admin_secret.empty() && body.value("admin_secret", "") == admin_secret) {
        role = "admin";
      } else if (admin_secret.empty() && cfg_.env != "production") {
        role = "admin";
      } else {
        res.status = 403;
        res.set_content(make_error("FORBIDDEN_ROLE", "Admin registration requires valid admin_secret").dump(),
                        "application/json");
        return;
      }
    }

    std::string user_id = "usr_" + crypto::random_hex(8);
    std::string slug = validator::slugify_display_name(full_name);
    std::string brain_id = "brain_" + slug + "_" + crypto::random_hex(4);
    std::string ai_identity = "aura_" + slug + "_" + crypto::random_hex(3);
    std::string display_folder = full_name + "'s Brain";
    std::string pw_hash = crypto::hash_password(password);
    std::string now = Logger::current_iso_timestamp();

    auto u_ins = db_.execute(
        "INSERT INTO users(user_id, email, full_name, password_hash, role, is_active, created_at, updated_at) "
        "VALUES ($1, $2, $3, $4, $5, 1, $6, $7);",
        {user_id, email, full_name, pw_hash, role, now, now});
    if (!u_ins.ok) {
      res.status = 500;
      res.set_content(make_error("USER_CREATE_FAILED", u_ins.error).dump(), "application/json");
      return;
    }

    auto ai_ins = db_.execute(
        "INSERT INTO ai_identities(ai_identity, user_id, display_name, created_at) VALUES ($1, $2, $3, $4);",
        {ai_identity, user_id, full_name + " AI", now});
    auto br_ins = db_.execute(
        "INSERT INTO brains(brain_id, user_id, ai_identity, display_folder_name, status, storage_namespace, created_at, updated_at) "
        "VALUES ($1, $2, $3, $4, 'provisioning', $5, $6, $7);",
        {brain_id, user_id, ai_identity, display_folder, "brains/" + brain_id, now, now});

    if (!ai_ins.ok || !br_ins.ok) {
      db_.execute("DELETE FROM users WHERE user_id = $1;", {user_id});
      res.status = 500;
      res.set_content(make_error("REGISTRY_INSERT_FAILED", "Could not register Brain").dump(),
                      "application/json");
      return;
    }

    // Grant default app permissions for all 8 registered AURA applications
    auto apps = db_.query("SELECT app_id FROM applications;");
    if (apps.ok) {
      for (const auto& a : apps.rows) {
        db_.execute(
            "INSERT INTO user_app_permissions(user_id, app_id, can_read, can_write, can_delete, allowed_categories_json, updated_at) "
            "VALUES ($1, $2, 1, 1, 0, '[\"*\"]', $3) ON CONFLICT (user_id, app_id) DO NOTHING;",
            {user_id, a.value("app_id", ""), now});
      }
    }

    // Provision private SQLite Brain & Storage Namespace on Server 3
    auto s3_resp = HttpClient::post_json(
        cfg_.server3_url + "/internal/brains/provision",
        {{"brain_id", brain_id},
         {"user_id", user_id},
         {"ai_identity", ai_identity},
         {"display_name", full_name}},
        {{"X-Internal-Token", cfg_.internal_service_token}},
        20000);

    if (!s3_resp.ok()) {
      // Roll back user/brain registry so no partial state remains
      db_.execute("DELETE FROM users WHERE user_id = $1;", {user_id});
      res.status = 502;
      res.set_content(
          make_error("BRAIN_PROVISIONING_FAILED",
                     "Failed to provision Brain database on Server 3: " + s3_resp.error_message)
              .dump(),
          "application/json");
      return;
    }

    auto s3_data = s3_resp.json_or_empty().value("data", nlohmann::json::object());
    db_.execute(
        "UPDATE brains SET status = 'ready', db_path = $1, updated_at = $2 WHERE brain_id = $3;",
        {s3_data.value("db_path", ""), Logger::current_iso_timestamp(), brain_id});

    std::string jwt = crypto::sign_jwt(
        {{"sub", user_id}, {"email", email}, {"role", role}, {"brain_id", brain_id}}, cfg_.jwt_secret);

    res.status = 201;
    res.set_content(
        make_ok({
                    {"token", jwt},
                    {"user",
                     {{"user_id", user_id},
                      {"email", email},
                      {"full_name", full_name},
                      {"role", role}}},
                    {"brain",
                     {{"brain_id", brain_id},
                      {"ai_identity", ai_identity},
                      {"display_folder_name", display_folder},
                      {"status", "ready"},
                      {"directory", s3_data.value("directory", "")},
                      {"db_path", s3_data.value("db_path", "")}}},
                })
            .dump(),
        "application/json");
  });

  // Auth: Login
  server_.Post("/api/auth/login", [this](const httplib::Request& req, httplib::Response& res) {
    auto body = parse_body(req);
    std::string email = body.value("email", "");
    std::string password = body.value("password", "");
    auto q = db_.query(
        "SELECT u.user_id, u.email, u.full_name, u.password_hash, u.role, "
        "b.brain_id, b.ai_identity, b.display_folder_name, b.status, b.db_path "
        "FROM users u LEFT JOIN brains b ON b.user_id = u.user_id WHERE lower(u.email) = lower($1) LIMIT 1;",
        {email});
    if (!q.ok || q.rows.empty() || !crypto::verify_password(password, q.rows[0].value("password_hash", ""))) {
      res.status = 401;
      res.set_content(make_error("INVALID_CREDENTIALS", "Invalid email or password").dump(),
                      "application/json");
      return;
    }

    const auto& row = q.rows[0];
    std::string user_id = row.value("user_id", "");
    std::string role = row.value("role", "user");
    std::string brain_id = row["brain_id"].is_string() ? row["brain_id"].get<std::string>() : "";
    std::string jwt = crypto::sign_jwt(
        {{"sub", user_id}, {"email", row.value("email", "")}, {"role", role}, {"brain_id", brain_id}},
        cfg_.jwt_secret);

    std::thread([u2 = cfg_.server2_url, u3 = cfg_.server3_url]() {
      HttpClient::get(u2 + "/health", {}, 5000);
      HttpClient::get(u3 + "/health", {}, 5000);
    }).detach();

    res.status = 200;
    res.set_content(
        make_ok({
                    {"token", jwt},
                    {"user",
                     {{"user_id", user_id},
                      {"email", row.value("email", "")},
                      {"full_name", row.value("full_name", "")},
                      {"role", role}}},
                    {"brain",
                     {{"brain_id", brain_id},
                      {"ai_identity", row["ai_identity"].is_string() ? row["ai_identity"].get<std::string>() : ""},
                      {"display_folder_name",
                       row["display_folder_name"].is_string() ? row["display_folder_name"].get<std::string>() : ""},
                      {"status", row["status"].is_string() ? row["status"].get<std::string>() : ""}}},
                })
            .dump(),
        "application/json");
  });

  server_.Get("/api/auth/me", [this](const httplib::Request& req, httplib::Response& res) {
    auto ctx = authenticate_request(req, res);
    if (!ctx) return;
    res.status = 200;
    res.set_content(
        make_ok({
                    {"user",
                     {{"user_id", ctx->user_id},
                      {"email", ctx->email},
                      {"full_name", ctx->full_name},
                      {"role", ctx->role}}},
                    {"brain", {{"brain_id", ctx->brain_id}, {"ai_identity", ctx->ai_identity}}},
                })
            .dump(),
        "application/json");
  });

  // Explicit Brain & Account Deletion
  server_.Delete("/api/account/brain", [this](const httplib::Request& req, httplib::Response& res) {
    auto ctx = authenticate_request(req, res);
    if (!ctx) return;
    auto body = parse_body(req);
    if (body.value("confirm_phrase", "") != "DELETE MY BRAIN") {
      res.status = 400;
      res.set_content(make_error("CONFIRMATION_REQUIRED",
                                 "Send {\"confirm_phrase\": \"DELETE MY BRAIN\"} to delete your Brain.")
                          .dump(),
                      "application/json");
      return;
    }
    auto s3 = HttpClient::del(cfg_.server3_url + "/internal/brains/" + ctx->brain_id,
                              internal_headers(*ctx, "user"),
                              20000);
    if (!s3.ok()) {
      send_upstream(res, s3);
      return;
    }
    db_.execute("DELETE FROM users WHERE user_id = $1;", {ctx->user_id});
    res.status = 200;
    res.set_content(make_ok({{"deleted", true}, {"brain_id", ctx->brain_id}}).dump(), "application/json");
  });

  // Brain & Vault Routes -> Server 3
  server_.Get("/api/brain/summary", [this](const httplib::Request& req, httplib::Response& res) {
    auto ctx = authenticate_request(req, res);
    if (!ctx) return;
    proxy_to_server3(req, res, *ctx, "GET", "/internal/brains/" + ctx->brain_id + "/summary");
  });

  server_.Get("/api/brain/categories", [this](const httplib::Request& req, httplib::Response& res) {
    auto ctx = authenticate_request(req, res);
    if (!ctx) return;
    proxy_to_server3(req, res, *ctx, "GET", "/internal/brains/" + ctx->brain_id + "/categories");
  });

  server_.Post("/api/brain/categories", [this](const httplib::Request& req, httplib::Response& res) {
    auto ctx = authenticate_request(req, res);
    if (!ctx) return;
    proxy_to_server3(req, res, *ctx, "POST", "/internal/brains/" + ctx->brain_id + "/categories");
  });

  server_.Get("/api/brain/memories", [this](const httplib::Request& req, httplib::Response& res) {
    auto ctx = authenticate_request(req, res);
    if (!ctx) return;
    proxy_to_server3(req, res, *ctx, "GET", "/internal/brains/" + ctx->brain_id + "/memories");
  });

  server_.Post("/api/brain/memories", [this](const httplib::Request& req, httplib::Response& res) {
    auto ctx = authenticate_request(req, res);
    if (!ctx) return;
    proxy_to_server3(req, res, *ctx, "POST", "/internal/brains/" + ctx->brain_id + "/memories");
  });

  server_.Put(R"(/api/brain/memories/(\d+))", [this](const httplib::Request& req, httplib::Response& res) {
    auto ctx = authenticate_request(req, res);
    if (!ctx) return;
    proxy_to_server3(req, res, *ctx, "PUT",
                     "/internal/brains/" + ctx->brain_id + "/memories/" + req.matches[1].str());
  });

  server_.Delete(R"(/api/brain/memories/(\d+))", [this](const httplib::Request& req, httplib::Response& res) {
    auto ctx = authenticate_request(req, res);
    if (!ctx) return;
    proxy_to_server3(req, res, *ctx, "DELETE",
                     "/internal/brains/" + ctx->brain_id + "/memories/" + req.matches[1].str());
  });

  server_.Get("/api/brain/relationships", [this](const httplib::Request& req, httplib::Response& res) {
    auto ctx = authenticate_request(req, res);
    if (!ctx) return;
    proxy_to_server3(req, res, *ctx, "GET", "/internal/brains/" + ctx->brain_id + "/relationships");
  });

  server_.Post("/api/brain/relationships", [this](const httplib::Request& req, httplib::Response& res) {
    auto ctx = authenticate_request(req, res);
    if (!ctx) return;
    proxy_to_server3(req, res, *ctx, "POST", "/internal/brains/" + ctx->brain_id + "/relationships");
  });

  server_.Get("/api/brain/preferences", [this](const httplib::Request& req, httplib::Response& res) {
    auto ctx = authenticate_request(req, res);
    if (!ctx) return;
    proxy_to_server3(req, res, *ctx, "GET", "/internal/brains/" + ctx->brain_id + "/preferences");
  });

  server_.Post("/api/brain/preferences", [this](const httplib::Request& req, httplib::Response& res) {
    auto ctx = authenticate_request(req, res);
    if (!ctx) return;
    proxy_to_server3(req, res, *ctx, "POST", "/internal/brains/" + ctx->brain_id + "/preferences");
  });

  server_.Delete(R"(/api/brain/preferences/([A-Za-z0-9_\-\.]+))",
                 [this](const httplib::Request& req, httplib::Response& res) {
                   auto ctx = authenticate_request(req, res);
                   if (!ctx) return;
                   proxy_to_server3(req, res, *ctx, "DELETE",
                                    "/internal/brains/" + ctx->brain_id + "/preferences/" + req.matches[1].str());
                 });

  server_.Get("/api/brain/timeline", [this](const httplib::Request& req, httplib::Response& res) {
    auto ctx = authenticate_request(req, res);
    if (!ctx) return;
    proxy_to_server3(req, res, *ctx, "GET", "/internal/brains/" + ctx->brain_id + "/timeline");
  });

  server_.Get("/api/brain/conversations", [this](const httplib::Request& req, httplib::Response& res) {
    auto ctx = authenticate_request(req, res);
    if (!ctx) return;
    proxy_to_server3(req, res, *ctx, "GET", "/internal/brains/" + ctx->brain_id + "/conversations");
  });

  server_.Get(R"(/api/brain/conversations/(\d+)/messages)",
              [this](const httplib::Request& req, httplib::Response& res) {
                auto ctx = authenticate_request(req, res);
                if (!ctx) return;
                proxy_to_server3(req, res, *ctx, "GET",
                                 "/internal/brains/" + ctx->brain_id + "/conversations/" +
                                     req.matches[1].str() + "/messages");
              });

  // Vault Document & Backup Management -> Server 3
  server_.Get("/api/vault/documents", [this](const httplib::Request& req, httplib::Response& res) {
    auto ctx = authenticate_request(req, res);
    if (!ctx) return;
    proxy_to_server3(req, res, *ctx, "GET", "/internal/brains/" + ctx->brain_id + "/documents");
  });

  server_.Post("/api/vault/documents", [this](const httplib::Request& req, httplib::Response& res) {
    auto ctx = authenticate_request(req, res);
    if (!ctx) return;
    std::string client_app = req.has_header("X-Aura-Client-App") ? req.get_header_value("X-Aura-Client-App") : "";
    bool is_non_core = !client_app.empty() && client_app != "aura_core" && client_app != "aura_home";
    if (req.is_multipart_form_data() && req.has_file("file")) {
      auto file = req.get_file_value("file");
      std::string media_type = req.has_file("media_type") ? req.get_file_value("media_type").content : "documents";
      std::string cat = req.has_file("category") ? req.get_file_value("category").content : "General";
      std::string cat_l = cat;
      std::transform(cat_l.begin(), cat_l.end(), cat_l.begin(), ::tolower);
      if (is_non_core && cat_l == "specialvault") {
        res.status = 403;
        res.set_content(make_error("SPECIAL_VAULT_CORE_ONLY", "Special Document Vault is accessible only from AURA Core").dump(),
                        "application/json");
        return;
      }
      std::string source_app = req.has_file("source_app") ? req.get_file_value("source_app").content : "aura_vault";
      nlohmann::json payload = {
          {"filename", file.filename},
          {"media_type", media_type},
          {"mime_type", file.content_type},
          {"category", cat},
          {"source_app", source_app},
          {"content_base64",
           crypto::base64_encode(reinterpret_cast<const unsigned char*>(file.content.data()),
                                 file.content.size())},
      };
      auto resp = HttpClient::post_json(
          cfg_.server3_url + "/internal/brains/" + ctx->brain_id + "/documents",
          payload,
          internal_headers(*ctx, "user"),
          30000);
      send_upstream(res, resp);
      return;
    }
    proxy_to_server3(req, res, *ctx, "POST", "/internal/brains/" + ctx->brain_id + "/documents");
  });

  server_.Get(R"(/api/vault/documents/(\d+)/download)",
              [this](const httplib::Request& req, httplib::Response& res) {
                auto ctx = authenticate_request(req, res);
                if (!ctx) return;
                auto resp = HttpClient::get(cfg_.server3_url + "/internal/brains/" + ctx->brain_id +
                                                "/documents/" + req.matches[1].str() + "/download",
                                            internal_headers(*ctx, "user"),
                                            30000);
                if (!resp.ok()) {
                  send_upstream(res, resp);
                  return;
                }
                res.status = 200;
                auto cd = resp.headers.find("content-disposition");
                if (cd != resp.headers.end()) res.set_header("Content-Disposition", cd->second);
                auto ct = resp.headers.find("content-type");
                res.set_content(resp.body, ct != resp.headers.end() ? ct->second : "application/octet-stream");
              });

  server_.Put(R"(/api/vault/documents/(\d+))", [this](const httplib::Request& req, httplib::Response& res) {
    auto ctx = authenticate_request(req, res);
    if (!ctx) return;
    proxy_to_server3(req, res, *ctx, "PUT",
                     "/internal/brains/" + ctx->brain_id + "/documents/" + req.matches[1].str());
  });

  server_.Delete(R"(/api/vault/documents/(\d+))", [this](const httplib::Request& req, httplib::Response& res) {
    auto ctx = authenticate_request(req, res);
    if (!ctx) return;
    proxy_to_server3(req, res, *ctx, "DELETE",
                     "/internal/brains/" + ctx->brain_id + "/documents/" + req.matches[1].str());
  });

  // Special Document Vault (AURA Core ONLY: Aadhaar, PAN, Land Docs, Passports)
  server_.Post("/api/vault/special-documents", [this](const httplib::Request& req, httplib::Response& res) {
    auto ctx = authenticate_request(req, res);
    if (!ctx) return;
    std::string client_app = req.has_header("X-Aura-Client-App") ? req.get_header_value("X-Aura-Client-App") : "aura_core";
    if (client_app != "aura_core" && client_app != "aura_home") {
      res.status = 403;
      res.set_content(make_error("SPECIAL_VAULT_CORE_ONLY", "Special Document Vault is accessible only from AURA Core").dump(),
                      "application/json");
      return;
    }

    std::string filename = "special_doc.bin";
    std::string media_type = "images";
    std::string mime_type = "application/octet-stream";
    std::string content_b64;
    std::string doc_label;
    std::string doc_details;

    if (req.is_multipart_form_data() && req.has_file("file")) {
      auto file = req.get_file_value("file");
      filename = file.filename;
      mime_type = file.content_type;
      media_type = (mime_type.rfind("image/", 0) == 0) ? "images" : "documents";
      content_b64 = crypto::base64_encode(reinterpret_cast<const unsigned char*>(file.content.data()), file.content.size());
      doc_label = req.has_file("doc_label") ? req.get_file_value("doc_label").content : filename;
      doc_details = req.has_file("doc_details") ? req.get_file_value("doc_details").content : "";
    } else {
      auto body = parse_body(req);
      filename = body.value("filename", "special_doc.txt");
      mime_type = body.value("mime_type", "text/plain");
      media_type = body.value("media_type", "documents");
      content_b64 = body.value("content_base64", "");
      if (content_b64.empty() && body.contains("content")) {
        std::string raw = body.value("content", "");
        content_b64 = crypto::base64_encode(reinterpret_cast<const unsigned char*>(raw.data()), raw.size());
      }
      doc_label = body.value("doc_label", filename);
      doc_details = body.value("doc_details", "");
    }

    auto doc_resp = HttpClient::post_json(
        cfg_.server3_url + "/internal/brains/" + ctx->brain_id + "/documents",
        {{"filename", filename},
         {"media_type", media_type},
         {"mime_type", mime_type},
         {"category", "SpecialVault"},
         {"source_app", "aura_core"},
         {"content_base64", content_b64}},
        internal_headers(*ctx, "aura_core"),
        30000);
    if (!doc_resp.ok()) {
      send_upstream(res, doc_resp);
      return;
    }

    if (!doc_details.empty() || !doc_label.empty()) {
      HttpClient::post_json(
          cfg_.server3_url + "/internal/brains/" + ctx->brain_id + "/memories",
          {{"title", "Special Document: " + doc_label},
           {"content", doc_details.empty() ? ("Stored special document file: " + filename) : doc_details},
           {"category", "SpecialVault"},
           {"memory_type", "structured"},
           {"source_app", "aura_core"},
           {"importance", 10}},
          internal_headers(*ctx, "aura_core"),
          15000);
    }

    res.status = 201;
    res.set_content(doc_resp.body, "application/json");
  });

  server_.Get("/api/vault/versions", [this](const httplib::Request& req, httplib::Response& res) {
    auto ctx = authenticate_request(req, res);
    if (!ctx) return;
    proxy_to_server3(req, res, *ctx, "GET", "/internal/brains/" + ctx->brain_id + "/versions");
  });

  server_.Post(R"(/api/vault/versions/(\d+)/restore)",
               [this](const httplib::Request& req, httplib::Response& res) {
                 auto ctx = authenticate_request(req, res);
                 if (!ctx) return;
                 proxy_to_server3(req, res, *ctx, "POST",
                                  "/internal/brains/" + ctx->brain_id + "/versions/" +
                                      req.matches[1].str() + "/restore");
               });

  server_.Post("/api/vault/export", [this](const httplib::Request& req, httplib::Response& res) {
    auto ctx = authenticate_request(req, res);
    if (!ctx) return;
    proxy_to_server3(req, res, *ctx, "POST", "/internal/brains/" + ctx->brain_id + "/export");
  });

  server_.Post("/api/vault/import", [this](const httplib::Request& req, httplib::Response& res) {
    auto ctx = authenticate_request(req, res);
    if (!ctx) return;
    proxy_to_server3(req, res, *ctx, "POST", "/internal/brains/" + ctx->brain_id + "/import");
  });

  server_.Get("/api/brain/memories/semantic", [this](const httplib::Request& req, httplib::Response& res) {
    auto ctx = authenticate_request(req, res);
    if (!ctx) return;
    proxy_to_server3(req, res, *ctx, "GET", "/internal/brains/" + ctx->brain_id + "/memories/semantic");
  });

  server_.Post("/api/vault/backup", [this](const httplib::Request& req, httplib::Response& res) {
    auto ctx = authenticate_request(req, res);
    if (!ctx) return;
    proxy_to_server3(req, res, *ctx, "POST", "/internal/brains/" + ctx->brain_id + "/backup");
  });

  server_.Post("/api/brain/backup/encrypted", [this](const httplib::Request& req, httplib::Response& res) {
    auto ctx = authenticate_request(req, res);
    if (!ctx) return;
    proxy_to_server3(req, res, *ctx, "POST", "/internal/brains/" + ctx->brain_id + "/backup/encrypted");
  });

  server_.Post("/api/brain/restore/encrypted", [this](const httplib::Request& req, httplib::Response& res) {
    auto ctx = authenticate_request(req, res);
    if (!ctx) return;
    proxy_to_server3(req, res, *ctx, "POST", "/internal/brains/" + ctx->brain_id + "/restore/encrypted");
  });

  // External AI Provider Settings (Encrypted in Platform DB, NEVER exposed in plaintext)
  server_.Get("/api/settings/ai-provider", [this](const httplib::Request& req, httplib::Response& res) {
    auto ctx = authenticate_request(req, res);
    if (!ctx) return;
    auto q = db_.query(
        "SELECT provider, model, base_url, encrypted_api_key, updated_at FROM ai_provider_configs WHERE user_id = $1 LIMIT 1;",
        {ctx->user_id});
    if (!q.ok || q.rows.empty()) {
      res.status = 200;
      res.set_content(
          make_ok({{"configured", false},
                   {"provider", cfg_.default_ai_provider},
                   {"model", cfg_.default_ai_model},
                   {"base_url", ""}})
              .dump(),
          "application/json");
      return;
    }
    const auto& r = q.rows[0];
    bool has_key = !r.value("encrypted_api_key", "").empty();
    res.status = 200;
    res.set_content(
        make_ok({{"configured", has_key},
                 {"provider", r.value("provider", cfg_.default_ai_provider)},
                 {"model", r.value("model", cfg_.default_ai_model)},
                 {"base_url", r.value("base_url", "")},
                 {"updated_at", r.value("updated_at", "")}})
            .dump(),
        "application/json");
  });

  server_.Put("/api/settings/ai-provider", [this](const httplib::Request& req, httplib::Response& res) {
    auto ctx = authenticate_request(req, res);
    if (!ctx) return;
    auto body = parse_body(req);
    std::string provider = body.value("provider", cfg_.default_ai_provider);
    std::string model = body.value("model", cfg_.default_ai_model);
    std::string base_url = body.value("base_url", "");
    std::string api_key = body.value("api_key", "");

    if (provider != "openai" && provider != "groq" && provider != "gemini" &&
        provider != "anthropic" && provider != "openai_compatible") {
      res.status = 400;
      res.set_content(make_error("INVALID_PROVIDER", "Supported providers: openai, groq, gemini, anthropic, openai_compatible").dump(),
                      "application/json");
      return;
    }

    std::string encrypted;
    if (!api_key.empty()) {
      encrypted = crypto::encrypt_aes256_gcm(api_key, cfg_.master_key);
    } else {
      auto prev = db_.query("SELECT encrypted_api_key FROM ai_provider_configs WHERE user_id = $1 LIMIT 1;",
                            {ctx->user_id});
      if (prev.ok && !prev.rows.empty()) encrypted = prev.rows[0].value("encrypted_api_key", "");
    }

    std::string now = Logger::current_iso_timestamp();
    auto r = db_.execute(
        "INSERT INTO ai_provider_configs(user_id, provider, model, base_url, encrypted_api_key, updated_at) "
        "VALUES ($1, $2, $3, $4, $5, $6) "
        "ON CONFLICT (user_id) DO UPDATE SET provider = excluded.provider, model = excluded.model, "
        "base_url = excluded.base_url, encrypted_api_key = excluded.encrypted_api_key, updated_at = excluded.updated_at;",
        {ctx->user_id, provider, model, base_url, encrypted, now});
    if (!r.ok) {
      res.status = 500;
      res.set_content(make_error("SAVE_FAILED", r.error).dump(), "application/json");
      return;
    }
    res.status = 200;
    res.set_content(make_ok({{"saved", true}, {"provider", provider}, {"model", model}, {"configured", !encrypted.empty()}}).dump(),
                    "application/json");
  });

  // Brain AI Chat -> Server 2
  server_.Post("/api/brain/chat", [this](const httplib::Request& req, httplib::Response& res) {
    auto ctx = authenticate_request(req, res);
    if (!ctx) return;
    auto body = parse_body(req);
    nlohmann::json prov_cfg = nlohmann::json::object();
    auto q = db_.query(
        "SELECT provider, model, base_url, encrypted_api_key FROM ai_provider_configs WHERE user_id = $1 LIMIT 1;",
        {ctx->user_id});
    if (q.ok && !q.rows.empty()) {
      prov_cfg = q.rows[0];
    }
    body["provider_config"] = prov_cfg;
    auto s2 = post_json_with_retry(
        cfg_.server2_url + "/internal/ai/chat", body, internal_headers(*ctx, "ai_runtime"), 120000);
    send_upstream(res, s2);
  });

  server_.Post("/api/brain/chat/stream", [this](const httplib::Request& req, httplib::Response& res) {
    auto ctx = authenticate_request(req, res);
    if (!ctx) return;
    auto body = parse_body(req);
    nlohmann::json prov_cfg = nlohmann::json::object();
    auto q = db_.query(
        "SELECT provider, model, base_url, encrypted_api_key FROM ai_provider_configs WHERE user_id = $1 LIMIT 1;",
        {ctx->user_id});
    if (q.ok && !q.rows.empty()) prov_cfg = q.rows[0];
    body["provider_config"] = prov_cfg;
    auto s2 = post_json_with_retry(
        cfg_.server2_url + "/internal/ai/chat", body, internal_headers(*ctx, "ai_runtime"), 120000);
    if (!s2.error_message.empty() || !s2.ok()) {
      send_upstream(res, s2);
      return;
    }
    auto j = s2.json_or_empty();
    auto data = j.value("data", nlohmann::json::object());
    std::string reply = data.value("reply", "");
    res.status = 200;
    res.set_header("Cache-Control", "no-cache");
    res.set_chunked_content_provider(
        "text/event-stream",
        [reply, data, pos = size_t{0}, sent_done = false](size_t, httplib::DataSink& sink) mutable -> bool {
          if (pos < reply.size()) {
            size_t end = std::min(reply.size(), pos + 24);
            while (end < reply.size() && (static_cast<unsigned char>(reply[end]) & 0xC0) == 0x80) ++end;
            std::string chunk = "data: " + nlohmann::json{{"delta", reply.substr(pos, end - pos)}}.dump() + "\n\n";
            sink.write(chunk.data(), chunk.size());
            pos = end;
            std::this_thread::sleep_for(std::chrono::milliseconds(12));
            return true;
          }
          if (!sent_done) {
            nlohmann::json done_evt = data;
            done_evt["done"] = true;
            std::string tail = "data: " + done_evt.dump() + "\n\n";
            sink.write(tail.data(), tail.size());
            sent_done = true;
            sink.done();
            return false;
          }
          return false;
        });
  });

  server_.Get("/api/brain/briefing", [this](const httplib::Request& req, httplib::Response& res) {
    auto ctx = authenticate_request(req, res);
    if (!ctx) return;
    nlohmann::json prov_cfg = nlohmann::json::object();
    auto q = db_.query(
        "SELECT provider, model, base_url, encrypted_api_key FROM ai_provider_configs WHERE user_id = $1 LIMIT 1;",
        {ctx->user_id});
    if (q.ok && !q.rows.empty()) prov_cfg = q.rows[0];
    nlohmann::json body = {{"provider_config", prov_cfg}};
    auto s2 = post_json_with_retry(
        cfg_.server2_url + "/internal/ai/briefing", body, internal_headers(*ctx, "aura_briefing"), 120000);
    send_upstream(res, s2);
  });

  server_.Post("/api/notebooks/generate-study", [this](const httplib::Request& req, httplib::Response& res) {
    auto ctx = authenticate_request(req, res);
    if (!ctx) return;
    auto body = parse_body(req);
    nlohmann::json prov_cfg = nlohmann::json::object();
    auto q = db_.query(
        "SELECT provider, model, base_url, encrypted_api_key FROM ai_provider_configs WHERE user_id = $1 LIMIT 1;",
        {ctx->user_id});
    if (q.ok && !q.rows.empty()) prov_cfg = q.rows[0];
    body["provider_config"] = prov_cfg;
    auto s2 = post_json_with_retry(
        cfg_.server2_url + "/internal/ai/notebook-study", body, internal_headers(*ctx, "aura_notebooks"), 120000);
    send_upstream(res, s2);
  });

  server_.Post("/api/brain/chat/confirm", [this](const httplib::Request& req, httplib::Response& res) {
    auto ctx = authenticate_request(req, res);
    if (!ctx) return;
    auto body = parse_body(req);
    auto s2 = HttpClient::post_json(
        cfg_.server2_url + "/internal/ai/confirm", body, internal_headers(*ctx, "ai_runtime"), 30000);
    send_upstream(res, s2);
  });

  // Applications Registry & Cross-Application Brain Integration
  server_.Get("/api/apps", [this](const httplib::Request& req, httplib::Response& res) {
    auto ctx = authenticate_request(req, res);
    if (!ctx) return;
    auto q = db_.query(
        "SELECT a.app_id, a.name, a.description, a.category, a.capabilities_json, a.health_status, "
        "COALESCE(p.can_read, 1) AS can_read, COALESCE(p.can_write, 1) AS can_write, "
        "COALESCE(p.can_delete, 0) AS can_delete "
        "FROM applications a LEFT JOIN user_app_permissions p "
        "ON p.app_id = a.app_id AND p.user_id = $1 ORDER BY a.name ASC;",
        {ctx->user_id});
    if (!q.ok) {
      res.status = 500;
      res.set_content(make_error("DB_ERROR", q.error).dump(), "application/json");
      return;
    }
    res.status = 200;
    res.set_content(make_ok({{"applications", q.rows}}).dump(), "application/json");
  });

  server_.Put(R"(/api/apps/([A-Za-z0-9_\-]+)/permissions)",
              [this](const httplib::Request& req, httplib::Response& res) {
                auto ctx = authenticate_request(req, res);
                if (!ctx) return;
                std::string app_id = req.matches[1];
                auto body = parse_body(req);
                std::string cr = body.value("can_read", true) ? "1" : "0";
                std::string cw = body.value("can_write", true) ? "1" : "0";
                std::string cd = body.value("can_delete", false) ? "1" : "0";
                std::string now = Logger::current_iso_timestamp();
                auto r = db_.execute(
                    "INSERT INTO user_app_permissions(user_id, app_id, can_read, can_write, can_delete, updated_at) "
                    "VALUES ($1, $2, $3, $4, $5, $6) "
                    "ON CONFLICT (user_id, app_id) DO UPDATE SET can_read = excluded.can_read, "
                    "can_write = excluded.can_write, can_delete = excluded.can_delete, updated_at = excluded.updated_at;",
                    {ctx->user_id, app_id, cr, cw, cd, now});
                if (!r.ok) {
                  res.status = 400;
                  res.set_content(make_error("PERMISSION_UPDATE_FAILED", r.error).dump(), "application/json");
                  return;
                }
                res.status = 200;
                res.set_content(make_ok({{"updated", true}, {"app_id", app_id}}).dump(), "application/json");
              });

  server_.Get("/api/apps/records", [this](const httplib::Request& req, httplib::Response& res) {
    auto ctx = authenticate_request(req, res);
    if (!ctx) return;
    std::string app_id = req.has_param("app_id") ? req.get_param_value("app_id") : "";
    if (!app_id.empty()) {
      auto perm = db_.query(
          "SELECT can_read FROM user_app_permissions WHERE user_id = $1 AND app_id = $2 LIMIT 1;",
          {ctx->user_id, app_id});
      if (perm.ok && !perm.rows.empty() && perm.rows[0].value("can_read", "1") == "0") {
        res.status = 403;
        res.set_content(make_error("APP_READ_DENIED", "Read permission disabled for " + app_id).dump(),
                        "application/json");
        return;
      }
    }
    proxy_to_server3(req, res, *ctx, "GET", "/internal/brains/" + ctx->brain_id + "/app-records");
  });

  server_.Post("/api/apps/records", [this](const httplib::Request& req, httplib::Response& res) {
    auto ctx = authenticate_request(req, res);
    if (!ctx) return;
    auto body = parse_body(req);
    std::string app_id = body.value("app_id", "");
    auto perm = db_.query(
        "SELECT can_write FROM user_app_permissions WHERE user_id = $1 AND app_id = $2 LIMIT 1;",
        {ctx->user_id, app_id});
    if (perm.ok && !perm.rows.empty() && perm.rows[0].value("can_write", "1") == "0") {
      res.status = 403;
      res.set_content(make_error("APP_WRITE_DENIED", "Write permission disabled for " + app_id).dump(),
                      "application/json");
      return;
    }

    // Record cross-app event in Platform DB and route through Brain
    std::string event_id = "evt_" + crypto::random_hex(6);
    db_.execute(
        "INSERT INTO app_events(event_id, user_id, brain_id, source_app, event_type, payload_json, status, created_at) "
        "VALUES ($1, $2, $3, $4, 'app_record_created', $5, 'routed', $6);",
        {event_id, ctx->user_id, ctx->brain_id, app_id, body.dump(), Logger::current_iso_timestamp()});

    proxy_to_server3(req, res, *ctx, "POST", "/internal/brains/" + ctx->brain_id + "/app-records", app_id);
  });

  server_.Put(R"(/api/apps/records/(\d+))", [this](const httplib::Request& req, httplib::Response& res) {
    auto ctx = authenticate_request(req, res);
    if (!ctx) return;
    proxy_to_server3(req, res, *ctx, "PUT",
                     "/internal/brains/" + ctx->brain_id + "/app-records/" + req.matches[1].str());
  });

  server_.Delete(R"(/api/apps/records/(\d+))", [this](const httplib::Request& req, httplib::Response& res) {
    auto ctx = authenticate_request(req, res);
    if (!ctx) return;
    proxy_to_server3(req, res, *ctx, "DELETE",
                     "/internal/brains/" + ctx->brain_id + "/app-records/" + req.matches[1].str());
  });

  server_.Post("/api/apps/plan-schedule", [this](const httplib::Request& req, httplib::Response& res) {
    auto ctx = authenticate_request(req, res);
    if (!ctx) return;
    auto body = parse_body(req);
    nlohmann::json prov_cfg = nlohmann::json::object();
    auto q = db_.query(
        "SELECT provider, model, base_url, encrypted_api_key FROM ai_provider_configs WHERE user_id = $1 LIMIT 1;",
        {ctx->user_id});
    if (q.ok && !q.rows.empty()) prov_cfg = q.rows[0];
    body["provider_config"] = prov_cfg;
    auto s2 = post_json_with_retry(
        cfg_.server2_url + "/internal/ai/plan-schedule", body, internal_headers(*ctx, "aura_planner"), 120000);
    send_upstream(res, s2);
  });

  // Cross-App Automatic AI Ingestion (e.g. 24/7 Daily Diary -> Calendar, Tasks, Notification Hub)
  server_.Post("/api/apps/ingest", [this](const httplib::Request& req, httplib::Response& res) {
    auto ctx = authenticate_request(req, res);
    if (!ctx) return;
    auto body = parse_body(req);
    std::string source_app = body.value("source_app", "aura_diary");
    auto perm = db_.query(
        "SELECT can_write FROM user_app_permissions WHERE user_id = $1 AND app_id = $2 LIMIT 1;",
        {ctx->user_id, source_app});
    if (perm.ok && !perm.rows.empty() && perm.rows[0].value("can_write", "1") == "0") {
      res.status = 403;
      res.set_content(make_error("APP_WRITE_DENIED", "Write permission disabled for " + source_app).dump(),
                      "application/json");
      return;
    }

    nlohmann::json prov_cfg = nlohmann::json::object();
    auto q = db_.query(
        "SELECT provider, model, base_url, encrypted_api_key FROM ai_provider_configs WHERE user_id = $1 LIMIT 1;",
        {ctx->user_id});
    if (q.ok && !q.rows.empty()) prov_cfg = q.rows[0];
    body["provider_config"] = prov_cfg;

    std::string event_id = "evt_" + crypto::random_hex(6);
    db_.execute(
        "INSERT INTO app_events(event_id, user_id, brain_id, source_app, event_type, payload_json, status, created_at) "
        "VALUES ($1, $2, $3, $4, 'auto_ingest', $5, 'routed', $6);",
        {event_id, ctx->user_id, ctx->brain_id, source_app, body.dump(), Logger::current_iso_timestamp()});

    auto s2 = post_json_with_retry(
        cfg_.server2_url + "/internal/ai/ingest", body, internal_headers(*ctx, source_app), 120000);
    send_upstream(res, s2);
  });

  // Ecosystem Bootstrap & App Discovery for Android/Mobile Clients
  server_.Get("/api/apps/bootstrap", [this](const httplib::Request& req, httplib::Response& res) {
    auto ctx = authenticate_request(req, res);
    if (!ctx) return;
    auto apps = db_.query("SELECT app_id, name, description, category, capabilities_json, health_status FROM applications ORDER BY name ASC;");
    auto ai = db_.query("SELECT provider, model FROM ai_provider_configs WHERE user_id = $1 LIMIT 1;", {ctx->user_id});
    res.status = 200;
    res.set_content(
        make_ok({
                    {"user", {{"user_id", ctx->user_id}, {"email", ctx->email}, {"full_name", ctx->full_name}, {"role", ctx->role}}},
                    {"brain", {{"brain_id", ctx->brain_id}, {"ai_identity", ctx->ai_identity}}},
                    {"ai_configured", ai.ok && !ai.rows.empty()},
                    {"applications", apps.ok ? apps.rows : nlohmann::json::array()},
                    {"endpoints",
                     {{"chat", "/api/brain/chat"},
                      {"ingest", "/api/apps/ingest"},
                      {"plan_schedule", "/api/apps/plan-schedule"},
                      {"app_records", "/api/apps/records"},
                      {"memories", "/api/brain/memories"},
                      {"preferences", "/api/brain/preferences"},
                      {"documents", "/api/vault/documents"},
                      {"timeline", "/api/brain/timeline"}}},
                })
            .dump(),
        "application/json");
  });

  // Unified App Dashboard (fetches app records + unread notifications + permissions in 1 call)
  server_.Get(R"(/api/apps/([A-Za-z0-9_\-]+)/dashboard)",
              [this](const httplib::Request& req, httplib::Response& res) {
                auto ctx = authenticate_request(req, res);
                if (!ctx) return;
                std::string app_id = req.matches[1];
                auto perm = db_.query(
                    "SELECT can_read, can_write, can_delete FROM user_app_permissions WHERE user_id = $1 AND app_id = $2 LIMIT 1;",
                    {ctx->user_id, app_id});
                if (perm.ok && !perm.rows.empty() && perm.rows[0].value("can_read", "1") == "0") {
                  res.status = 403;
                  res.set_content(make_error("APP_READ_DENIED", "Read permission disabled for " + app_id).dump(),
                                  "application/json");
                  return;
                }
                auto f_recs = std::async(std::launch::async, [&] {
                  return request_with_retry(
                      "GET",
                      cfg_.server3_url + "/internal/brains/" + ctx->brain_id + "/app-records?app_id=" + app_id,
                      "",
                      internal_headers(*ctx, app_id),
                      45000);
                });
                auto f_notifs = std::async(std::launch::async, [&] {
                  return request_with_retry(
                      "GET",
                      cfg_.server3_url + "/internal/brains/" + ctx->brain_id + "/app-records?app_id=aura_notifications",
                      "",
                      internal_headers(*ctx, app_id),
                      45000);
                });
                auto f_prefs = std::async(std::launch::async, [&] {
                  return request_with_retry(
                      "GET",
                      cfg_.server3_url + "/internal/brains/" + ctx->brain_id + "/preferences",
                      "",
                      internal_headers(*ctx, app_id),
                      45000);
                });
                auto recs = f_recs.get();
                auto notifs = f_notifs.get();
                auto prefs = f_prefs.get();
                res.status = 200;
                res.set_content(
                    make_ok({
                                {"app_id", app_id},
                                {"permissions", perm.ok && !perm.rows.empty() ? perm.rows[0] : nlohmann::json{{"can_read", "1"}, {"can_write", "1"}, {"can_delete", "0"}}},
                                {"records", recs.ok() ? recs.json_or_empty()["data"].value("records", nlohmann::json::array()) : nlohmann::json::array()},
                                {"notifications", notifs.ok() ? notifs.json_or_empty()["data"].value("records", nlohmann::json::array()) : nlohmann::json::array()},
                                {"preferences", prefs.ok() ? prefs.json_or_empty()["data"].value("preferences", nlohmann::json::array()) : nlohmann::json::array()},
                            })
                        .dump(),
                    "application/json");
              });

  // Database Inspector (DBMS Demonstration Mode)
  server_.Get("/api/inspector/my-brain/tables", [this](const httplib::Request& req, httplib::Response& res) {
    auto ctx = authenticate_request(req, res);
    if (!ctx) return;
    proxy_to_server3(req, res, *ctx, "GET", "/internal/inspector/brains/" + ctx->brain_id + "/tables");
  });

  server_.Get(R"(/api/inspector/my-brain/tables/([A-Za-z0-9_]+))",
              [this](const httplib::Request& req, httplib::Response& res) {
                auto ctx = authenticate_request(req, res);
                if (!ctx) return;
                proxy_to_server3(req, res, *ctx, "GET",
                                 "/internal/inspector/brains/" + ctx->brain_id + "/tables/" +
                                     req.matches[1].str());
              });

  server_.Get("/api/inspector/my-brain/activity", [this](const httplib::Request& req, httplib::Response& res) {
    auto ctx = authenticate_request(req, res);
    if (!ctx) return;
    proxy_to_server3(req, res, *ctx, "GET", "/internal/inspector/brains/" + ctx->brain_id + "/activity");
  });

  // Platform-wide Inspector (Admin ONLY; cross-user blocked for ordinary users)
  server_.Get("/api/inspector/brains", [this](const httplib::Request& req, httplib::Response& res) {
    auto ctx = authenticate_request(req, res);
    if (!ctx) return;
    if (ctx->role != "admin") {
      res.status = 403;
      res.set_content(make_error("ADMIN_REQUIRED", "Platform Brain explorer requires administrator authorization").dump(),
                      "application/json");
      return;
    }
    auto resp = HttpClient::get(cfg_.server3_url + "/internal/inspector/brains", internal_headers(*ctx), 15000);
    send_upstream(res, resp);
  });

  server_.Get(R"(/api/inspector/brains/([A-Za-z0-9_\-]+)/tables)",
              [this](const httplib::Request& req, httplib::Response& res) {
                auto ctx = authenticate_request(req, res);
                if (!ctx) return;
                std::string target_brain = req.matches[1];
                if (ctx->role != "admin" && target_brain != ctx->brain_id) {
                  res.status = 403;
                  res.set_content(make_error("FORBIDDEN_CROSS_USER", "Cannot inspect another user's Brain database").dump(),
                                  "application/json");
                  return;
                }
                auto resp = HttpClient::get(
                    cfg_.server3_url + "/internal/inspector/brains/" + target_brain + "/tables",
                    internal_headers(*ctx),
                    15000);
                send_upstream(res, resp);
              });

  server_.Get(R"(/api/inspector/brains/([A-Za-z0-9_\-]+)/tables/([A-Za-z0-9_]+))",
              [this](const httplib::Request& req, httplib::Response& res) {
                auto ctx = authenticate_request(req, res);
                if (!ctx) return;
                std::string target_brain = req.matches[1];
                if (ctx->role != "admin" && target_brain != ctx->brain_id) {
                  res.status = 403;
                  res.set_content(make_error("FORBIDDEN_CROSS_USER", "Cannot inspect another user's Brain database").dump(),
                                  "application/json");
                  return;
                }
                auto resp = HttpClient::get(
                    cfg_.server3_url + "/internal/inspector/brains/" + target_brain + "/tables/" +
                        req.matches[2].str() + build_query_string(req),
                    internal_headers(*ctx),
                    15000);
                send_upstream(res, resp);
              });

  server_.Get(R"(/api/inspector/brains/([A-Za-z0-9_\-]+)/activity)",
              [this](const httplib::Request& req, httplib::Response& res) {
                auto ctx = authenticate_request(req, res);
                if (!ctx) return;
                std::string target_brain = req.matches[1];
                if (ctx->role != "admin" && target_brain != ctx->brain_id) {
                  res.status = 403;
                  res.set_content(make_error("FORBIDDEN_CROSS_USER", "Cannot inspect another user's Brain activity").dump(),
                                  "application/json");
                  return;
                }
                auto resp = HttpClient::get(
                    cfg_.server3_url + "/internal/inspector/brains/" + target_brain + "/activity" +
                        build_query_string(req),
                    internal_headers(*ctx),
                    15000);
                send_upstream(res, resp);
              });

  // Notebook Document/PPTX/PDF/Text Extractor (converts uploaded PPTX/DOCX/PDF/TXT into text & saves to isolated Notebook)
  server_.Post("/api/notebooks/extract", [this](const httplib::Request& req, httplib::Response& res) {
    auto ctx = authenticate_request(req, res);
    if (!ctx) return;
    if (ctx->brain_id.empty()) {
      res.status = 409;
      res.set_content(make_error("BRAIN_NOT_READY", "User Brain is not provisioned").dump(), "application/json");
      return;
    }

    std::string filename = "document.txt";
    std::string file_bytes;
    std::string notebook_id;
    std::string source_app = "aura_notebooks";

    if (req.is_multipart_form_data() && req.has_file("file")) {
      const auto& f = req.get_file_value("file");
      filename = f.filename.empty() ? "document.txt" : f.filename;
      file_bytes = f.content;
      if (req.has_file("notebook_id")) notebook_id = req.get_file_value("notebook_id").content;
      if (req.has_file("source_app")) source_app = req.get_file_value("source_app").content;
    } else {
      auto body = parse_body(req);
      filename = body.value("filename", "note.txt");
      file_bytes = body.value("text", "");
      notebook_id = body.value("notebook_id", "");
      source_app = body.value("source_app", "aura_notebooks");
    }

    if (file_bytes.empty()) {
      res.status = 400;
      res.set_content(make_error("EMPTY_FILE", "No file content provided").dump(), "application/json");
      return;
    }

    std::string ext = std::filesystem::path(filename).extension().string();
    std::transform(ext.begin(), ext.end(), ext.begin(), ::tolower);
    std::string source_kind = ext.empty() ? "txt" : ext.substr(1);
    std::string extracted;

    if (ext == ".txt" || ext == ".md" || ext == ".csv" || ext == ".json" || ext == ".log" || ext.empty()) {
      extracted = file_bytes;
    } else {
      std::string tmp_path = "/tmp/aura_nb_" + crypto::random_hex(8) + ext;
      {
        std::ofstream ofs(tmp_path, std::ios::binary);
        ofs.write(file_bytes.data(), static_cast<std::streamsize>(file_bytes.size()));
      }

      std::string cmd;
      if (ext == ".pptx" || ext == ".docx") {
        cmd = "python3 -c \"import sys,zipfile,re,xml.etree.ElementTree as ET;"
              "p=sys.argv[1];z=zipfile.ZipFile(p);"
              "names=sorted([n for n in z.namelist() if re.match(r'^ppt/slides/slide\\d+\\.xml$',n)],"
              "key=lambda s:int(re.search(r'(\\d+)',s).group(1)));"
              "out=[];"
              "\nfor i,n in enumerate(names,1):\n"
              " root=ET.fromstring(z.read(n));"
              " txt=' '.join(t.text for t in root.iter() if t.tag.endswith('}t') and t.text);"
              " \n if txt.strip(): out.append(f'--- Slide {i} ---\\n'+txt.strip())\n"
              "if not out and 'word/document.xml' in z.namelist():\n"
              " root=ET.fromstring(z.read('word/document.xml'));"
              " out=[' '.join(t.text for t in root.iter() if t.tag.endswith('}t') and t.text)];\n"
              "print('\\n\\n'.join(out))\" '" + tmp_path + "' 2>/dev/null";
      } else if (ext == ".pdf") {
        cmd = "pdftotext '" + tmp_path + "' - 2>/dev/null";
      } else {
        cmd = "cat '" + tmp_path + "' 2>/dev/null";
      }

      FILE* pipe = popen(cmd.c_str(), "r");
      if (pipe) {
        char buf[4096];
        while (fgets(buf, sizeof(buf), pipe) != nullptr) {
          extracted += buf;
        }
        pclose(pipe);
      }
      std::error_code ec;
      std::filesystem::remove(tmp_path, ec);
    }

    if (extracted.size() > 60000) extracted.resize(60000);
    bool saved_to_notebook = false;
    if (!notebook_id.empty() && !extracted.empty()) {
      std::string preview = extracted.size() > 280 ? extracted.substr(0, 280) + "..." : extracted;
      nlohmann::json rec = {
          {"app_id", "aura_notebooks"},
          {"record_type", "notebook_source"},
          {"category", "Notebooks"},
          {"title", filename},
          {"summary", preview},
          {"payload",
           {{"notebook_id", notebook_id},
            {"source_app", source_app},
            {"source_kind", source_kind},
            {"filename", filename},
            {"extracted_text", extracted},
            {"char_count", extracted.size()}}},
      };
      auto s3_resp = post_json_with_retry(
          cfg_.server3_url + "/internal/brains/" + ctx->brain_id + "/app-records",
          rec,
          internal_headers(*ctx, "aura_notebooks"),
          45000);
      saved_to_notebook = s3_resp.ok();
    }

    res.status = 200;
    res.set_content(
        make_ok({{"filename", filename},
                 {"source_kind", source_kind},
                 {"extracted_text", extracted},
                 {"char_count", extracted.size()},
                 {"saved_to_notebook", saved_to_notebook}})
            .dump(),
        "application/json");
  });

  setup_static_frontend();
}

}  // namespace aura::server1
