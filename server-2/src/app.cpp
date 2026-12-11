#include "server2/app.hpp"

#include "aura/crypto.hpp"
#include "aura/logger.hpp"
#include "aura/models.hpp"
#include "aura/validator.hpp"
#include "server2/ai_provider.hpp"

#include <chrono>
#include <ctime>
#include <future>
#include <thread>

namespace aura::server2 {

namespace {
std::string current_ist_timestamp() {
  std::time_t t = std::time(nullptr) + 19800;  // UTC+05:30 (IST)
  std::tm tm_ist{};
  gmtime_r(&t, &tm_ist);
  char buf[48];
  std::strftime(buf, sizeof(buf), "%Y-%m-%d %I:%M:%S %p IST (+05:30)", &tm_ist);
  return std::string(buf);
}

std::string current_ist_date() {
  std::time_t t = std::time(nullptr) + 19800;
  std::tm tm_ist{};
  gmtime_r(&t, &tm_ist);
  char buf[16];
  std::strftime(buf, sizeof(buf), "%Y-%m-%d", &tm_ist);
  return std::string(buf);
}

std::string current_ist_hhmm() {
  std::time_t t = std::time(nullptr) + 19800;
  std::tm tm_ist{};
  gmtime_r(&t, &tm_ist);
  char buf[8];
  std::strftime(buf, sizeof(buf), "%H:%M", &tm_ist);
  return std::string(buf);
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

Server2App::Server2App(const Config& cfg)
    : cfg_(cfg),
      brain_client_(cfg.server3_url, cfg.internal_service_token),
      tool_executor_(brain_client_) {}

bool Server2App::authenticate_internal(const httplib::Request& req, httplib::Response& res) {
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

void Server2App::setup_routes() {
  server_.Get("/health", [](const httplib::Request&, httplib::Response& res) {
    res.status = 200;
    res.set_content(
        make_ok({{"service", "aura-server-2"},
                 {"status", "healthy"},
                 {"local_llm", false},
                 {"inference_mode", "external_provider_api_only"}})
            .dump(),
        "application/json");
  });

  server_.Get("/ready", [this](const httplib::Request&, httplib::Response& res) {
    auto r = HttpClient::get(cfg_.server3_url + "/health", {}, 3000);
    bool ok = r.ok();
    res.status = ok ? 200 : 503;
    res.set_content(make_ok({{"service", "aura-server-2"}, {"ready", ok}}).dump(), "application/json");
  });

  // Single-tunnel authenticated gateway to Server 3 (for Render -> Laptop single-tunnel mode)
  auto forward_to_server3 = [this](const httplib::Request& req, httplib::Response& res) {
    if (!authenticate_internal(req, res)) return;
    std::string target = cfg_.server3_url + req.path;
    if (!req.params.empty()) {
      target += "?";
      bool first = true;
      for (const auto& [k, v] : req.params) {
        if (!first) target += "&";
        target += k + "=" + v;
        first = false;
      }
    }
    std::map<std::string, std::string> fwd_headers = {
        {"X-Internal-Token", cfg_.internal_service_token},
        {"X-Aura-User-Id", hdr(req, "X-Aura-User-Id")},
        {"X-Aura-Brain-Id", hdr(req, "X-Aura-Brain-Id")},
        {"X-Aura-Role", hdr(req, "X-Aura-Role")},
        {"X-Aura-Actor", hdr(req, "X-Aura-Actor", "user")},
        {"X-Request-Id", hdr(req, "X-Request-Id")},
    };
    if (req.has_header("X-Aura-Exclude-Special")) {
      fwd_headers["X-Aura-Exclude-Special"] = req.get_header_value("X-Aura-Exclude-Special");
    }
    if (req.has_header("Content-Type")) {
      fwd_headers["Content-Type"] = req.get_header_value("Content-Type");
    }
    auto upstream = HttpClient::request(req.method, target, req.body, fwd_headers, 30000);
    if (!upstream.error_message.empty()) {
      res.status = 502;
      res.set_content(
          make_error("SERVER3_UNREACHABLE", "Server 3 connection failed: " + upstream.error_message).dump(),
          "application/json");
      return;
    }
    res.status = static_cast<int>(upstream.status_code);
    auto cd = upstream.headers.find("content-disposition");
    if (cd != upstream.headers.end()) res.set_header("Content-Disposition", cd->second);
    auto ct = upstream.headers.find("content-type");
    res.set_content(upstream.body, ct != upstream.headers.end() ? ct->second : "application/json");
  };

  server_.Get(R"(/internal/(brains|inspector)/.*)", forward_to_server3);
  server_.Post(R"(/internal/(brains|inspector)/.*)", forward_to_server3);
  server_.Put(R"(/internal/(brains|inspector)/.*)", forward_to_server3);
  server_.Delete(R"(/internal/(brains|inspector)/.*)", forward_to_server3);

  // Main Personal Brain Chat + AI Tool Orchestration
  server_.Post("/internal/ai/chat", [this](const httplib::Request& req, httplib::Response& res) {
    if (!authenticate_internal(req, res)) return;
    std::string user_id = hdr(req, "X-Aura-User-Id");
    std::string brain_id = hdr(req, "X-Aura-Brain-Id");
    if (user_id.empty() || !validator::is_valid_brain_id(brain_id)) {
      res.status = 400;
      res.set_content(make_error("MISSING_BRAIN_CONTEXT", "Authenticated user_id and brain_id required").dump(),
                      "application/json");
      return;
    }

    auto body = parse_body(req);
    std::string user_message = body.value("message", "");
    std::string source_app = body.value("source_app", "aura_home");
    long long conversation_id = body.value("conversation_id", 0LL);
    if (user_message.empty()) {
      res.status = 400;
      res.set_content(make_error("EMPTY_MESSAGE", "message is required").dump(), "application/json");
      return;
    }

    // Resolve external AI provider config (never local LLM!)
    nlohmann::json prov_json = body.value("provider_config", nlohmann::json::object());
    ProviderConfig pcfg;
    pcfg.provider = prov_json.value("provider", cfg_.default_ai_provider);
    pcfg.model = prov_json.value("model", cfg_.default_ai_model);
    pcfg.base_url = prov_json.value("base_url", "");
    if (pcfg.base_url.empty()) {
      if (pcfg.provider == "gemini") pcfg.base_url = cfg_.gemini_base_url;
      else if (pcfg.provider == "anthropic") pcfg.base_url = cfg_.anthropic_base_url;
      else if (pcfg.provider == "groq") pcfg.base_url = "https://api.groq.com/openai/v1";
      else pcfg.base_url = cfg_.openai_base_url;
    }
    if (pcfg.provider == "groq" && (pcfg.model.empty() || pcfg.model == cfg_.default_ai_model)) {
      if (prov_json.value("model", "").empty()) pcfg.model = "llama-3.3-70b-versatile";
    }
    if (prov_json.contains("encrypted_api_key") && !prov_json.value("encrypted_api_key", "").empty()) {
      auto dec = crypto::decrypt_aes256_gcm(prov_json.value("encrypted_api_key", ""), cfg_.master_key);
      if (dec) pcfg.api_key = *dec;
    } else if (prov_json.contains("api_key")) {
      pcfg.api_key = prov_json.value("api_key", "");
    }

    if (pcfg.api_key.empty()) {
      res.status = 400;
      res.set_content(
          make_error("AI_PROVIDER_NOT_CONFIGURED",
                     "No external AI provider API key is configured. Please add your OpenAI, Gemini, or Anthropic key in AI Settings. Local LLMs are disabled.")
              .dump(),
          "application/json");
      return;
    }

    // Construct real Personal Brain context & fetch conversation history in parallel
    std::string notebook_id = body.value("notebook_id", "");
    bool include_special = notebook_id.empty() && (source_app == "aura_core" || source_app == "aura_home");
    std::future<HttpResponse> f_prev;
    if (conversation_id > 0) {
      f_prev = std::async(std::launch::async, [&] {
        return brain_client_.get(
            "/internal/brains/" + brain_id + "/conversations/" + std::to_string(conversation_id) + "/messages",
            user_id);
      });
    }

    nlohmann::json brain_ctx = nlohmann::json::object();
    std::string notebook_env_prompt;
    std::string notebook_title;
    if (!notebook_id.empty()) {
      auto nb_res = brain_client_.get("/internal/brains/" + brain_id + "/app-records?app_id=aura_notebooks", user_id);
      nlohmann::json nb_records = nlohmann::json::array();
      if (nb_res.ok()) {
        auto recs = nb_res.json_or_empty()["data"].value("records", nlohmann::json::array());
        for (const auto& rec : recs) {
          auto p = nlohmann::json::parse(rec.value("payload_json", "{}"), nullptr, false);
          if (p.is_discarded() || p.value("notebook_id", "") != notebook_id) continue;
          if (rec.value("record_type", "") == "notebook") {
            notebook_title = rec.value("title", "Notebook");
            notebook_env_prompt = p.value("environment_prompt", "");
          }
          nb_records.push_back(rec);
        }
      }
      brain_ctx = nlohmann::json{
          {"notebook_id", notebook_id},
          {"notebook_title", notebook_title},
          {"notebook_environment", notebook_env_prompt},
          {"notebook_sources", nb_records},
      };
    } else {
      brain_ctx = brain_client_.build_brain_context(brain_id, user_id, user_message, include_special);
    }
    auto starts_with_harness = [](const std::string& s) {
      size_t i = 0;
      while (i < s.size() && std::isspace(static_cast<unsigned char>(s[i]))) ++i;
      if (i < s.size() && s[i] == '/') ++i;
      if (s.size() - i < 7) return false;
      std::string p;
      for (size_t k = 0; k < 8 && i + k < s.size(); ++k) p.push_back(static_cast<char>(std::tolower(static_cast<unsigned char>(s[i + k]))));
      return p == "harness:" || p.rfind("harness ", 0) == 0 || p == "harness";
    };
    const bool harness_mode = starts_with_harness(user_message);
    std::string local_time = body.value("local_time", current_ist_timestamp());
    std::string sys_prompt =
        "You are AURA, the user's Personal AI Identity operating across all connected AURA apps "
        "(Daily Diary, Study, Tasks, Calendar, Notification Hub, Health, Travel, Meetings, Finance, Knowledge) "
        "on their isolated Personal Brain (" +
        brain_id + "). User's current local time (India Standard Time, IST): " + local_time + ".\n" +
        (harness_mode
             ? std::string("AUTONOMOUS HARNESS MODE ACTIVE: The user prefixed this command with 'harness:'. "
                           "Execute ALL requested vault reads, edits, rewrites, and deletions immediately using your backend tools "
                           "(pass confirmed=true on deletes) WITHOUT asking for confirmation. Report the exact completed changes.\n")
             : std::string()) +
        "RULES:\n"
        "1. Never invent or fabricate personal memories, documents, or preferences.\n"
        "2. Distinguish confirmed facts vs inferred observations.\n"
        "3. When the user asks to view, create, update, move, or delete personal information, ALWAYS call the provided backend tools so real SQLite database operations happen.\n"
        "4. Never claim a vault change succeeded unless the tool returned success.\n"
        "5. For delete operations, if the tool returns CONFIRMATION_REQUIRED, explain the exact target record to the user and ask them to confirm.\n"
        "6. CROSS-APP PROACTIVE INTELLIGENCE: Always inspect `recent_memories`, `app_records` (`aura_meetings`, `aura_diary`, `aura_calendar`, `aura_tasks`, `aura_notifications`, `aura_health`), and `timeline` in the Brain Context. "
        "If the user asks to study or work while an urgent exam/meeting/deadline is stored in their Brain (e.g. Maths exam tomorrow from Daily Diary), PROACTIVELY remind them first.\n"
        "7. MEETING ASSISTANT (`aura_meetings`): When the user asks about any meeting (including meetings they did not attend), inspect `aura_meetings` records (`meeting_summary` and `transcript`) as well as `aura_diary` and `recent_memories` in the Brain Context. Answer thoroughly with who said what, key decisions, action items, deadlines, and exact details from the transcript.\n"
        "8. PERSONAL DOCTOR & WELLNESS GUARD (`aura_health`): Check `aura_health` records (sleep hours, water intake, steps, gym workouts, medical reports/conditions, medicine timings). "
        "If it is late at night (after 23:00 or before 05:00) OR their recent sleep is low (< 6 hours), proactively advise them to sleep/rest even when they are in Study AI or another app. "
        "When asked about food, diet, or gym workouts, tailor advice to their stored medical reports, conditions, and medicine timings (clearly noting it is informational wellness guidance, not a substitute for a licensed physician).\n"
        "9. PERSONAL RULES & HABITS ENGINE: Inspect all `personal_preferences` and `aura_rules` records in Brain Context; treat them as standing user rules across ALL apps (e.g. study curfews, daily budget caps, dietary rules). Proactively enforce and warn when a request conflicts with a standing rule.\n"
        "10. WEB SEARCH & LIVE URL READER: When the user asks about live information, current events, or a public URL not stored in their Brain, call `web_search` or `fetch_url`.\n"
        "Active Source App: " +
        source_app +
        (notebook_id.empty()
             ? std::string("")
             : std::string("\nISOLATED NOTEBOOK ENVIRONMENT ACTIVE (Notebook ID: " + notebook_id +
                           ", Title: '" + notebook_title + "'). "
                           "Answer STRICTLY using this Notebook's sources (`notebook_sources`) and custom environment instructions: '" +
                           notebook_env_prompt + "'. Do not mix in data from other notebooks.\n")) +
        "\nCurrent Personal Brain Context (JSON):\n" +
        brain_ctx.dump();

    std::vector<ChatMessage> history;
    history.push_back({"system", sys_prompt, "", "", {}});
    if (conversation_id > 0 && f_prev.valid()) {
      auto prev = f_prev.get();
      if (prev.ok()) {
        auto msgs = prev.json_or_empty()["data"].value("messages", nlohmann::json::array());
        int start = std::max(0, static_cast<int>(msgs.size()) - 20);
        for (size_t i = static_cast<size_t>(start); i < msgs.size(); ++i) {
          std::string role = msgs[i].value("role", "user");
          if (role == "tool") continue;
          history.push_back({role, msgs[i].value("content", ""), "", "", {}});
        }
      }
    }
    history.push_back({"user", user_message, "", "", {}});

    auto provider = create_provider(pcfg.provider);
    auto schemas = build_aura_tool_schemas();
    nlohmann::json executed_tools = nlohmann::json::array();
    nlohmann::json pending_confirmation = nlohmann::json::object();
    std::string final_reply;

    const int max_steps = harness_mode ? 8 : 4;
    for (int step = 0; step < max_steps; ++step) {
      auto p_res = provider->chat(pcfg, history, schemas);
      if (!p_res.ok && (p_res.http_status == 429 || p_res.http_status >= 500)) {
        std::this_thread::sleep_for(std::chrono::milliseconds(1200));
        p_res = provider->chat(pcfg, history, schemas);
      }
      if (!p_res.ok) {
        if (!executed_tools.empty()) {
          final_reply = "Executed " + std::to_string(executed_tools.size()) + " harness tool operation(s), but final summary failed: " + p_res.error_message;
          break;
        }
        res.status = p_res.http_status;
        res.set_content(make_error(p_res.error_code, p_res.error_message).dump(), "application/json");
        return;
      }

      if (p_res.tool_calls.empty()) {
        final_reply = p_res.assistant_text;
        break;
      }

      history.push_back({"assistant", p_res.assistant_text, "", "", p_res.tool_calls});

      for (const auto& tc : p_res.tool_calls) {
        auto t_res = tool_executor_.execute(user_id, brain_id, user_message, tc.name, tc.arguments);
        nlohmann::json tool_payload = {
            {"ok", t_res.ok},
            {"confirmation_required", t_res.confirmation_required},
            {"data", t_res.output},
            {"error_code", t_res.error_code},
            {"error_message", t_res.error_message},
        };
        executed_tools.push_back({
            {"tool", tc.name},
            {"arguments", tc.arguments},
            {"ok", t_res.ok},
            {"confirmation_required", t_res.confirmation_required},
            {"error", t_res.error_message},
        });
        if (t_res.confirmation_required && pending_confirmation.empty()) {
          pending_confirmation = t_res.pending_confirmation;
        }
        history.push_back({"tool", tool_payload.dump(), tc.id, tc.name, {}});
      }
    }

    if (final_reply.empty() && !executed_tools.empty()) {
      auto sum_res = provider->chat(pcfg, history, {});
      if (sum_res.ok && !sum_res.assistant_text.empty()) {
        final_reply = sum_res.assistant_text;
      } else {
        int ok_cnt = 0;
        for (const auto& ex : executed_tools) if (ex.value("ok", false)) ok_cnt++;
        final_reply = "Harness completed " + std::to_string(ok_cnt) + "/" + std::to_string(executed_tools.size()) + " tool operations.";
      }
    }

    if (final_reply.empty() && !pending_confirmation.empty()) {
      final_reply = pending_confirmation.value("message", "Confirmation required before deleting.");
    }

    auto saved = brain_client_.post_json(
        "/internal/brains/" + brain_id + "/conversations/append",
        user_id,
        {
            {"conversation_id", conversation_id},
            {"source_app", source_app},
            {"user_message", user_message},
            {"assistant_message", final_reply},
            {"tool_calls", executed_tools},
        });
    long long out_conv_id = conversation_id;
    if (saved.ok()) {
      out_conv_id = saved.json_or_empty()["data"].value("conversation_id", conversation_id);
    }

    nlohmann::json audit_trail = nlohmann::json::array();
    if (brain_ctx.contains("recent_memories") && brain_ctx["recent_memories"].is_array()) {
      audit_trail.push_back({{"table", "memories"}, {"count", brain_ctx["recent_memories"].size()}});
    }
    if (brain_ctx.contains("documents") && brain_ctx["documents"].is_array()) {
      audit_trail.push_back({{"table", "documents"}, {"count", brain_ctx["documents"].size()}});
    }
    if (brain_ctx.contains("preferences") && brain_ctx["preferences"].is_array()) {
      audit_trail.push_back({{"table", "personal_preferences"}, {"count", brain_ctx["preferences"].size()}});
    }
    if (brain_ctx.contains("timeline") && brain_ctx["timeline"].is_array()) {
      audit_trail.push_back({{"table", "timeline_events"}, {"count", brain_ctx["timeline"].size()}});
    }
    if (brain_ctx.contains("app_records") && brain_ctx["app_records"].is_array()) {
      std::map<std::string, int> app_counts;
      for (const auto& rec : brain_ctx["app_records"]) {
        app_counts[rec.value("app_id", "unknown")]++;
      }
      for (const auto& [aid, cnt] : app_counts) {
        audit_trail.push_back({{"table", "app_records:" + aid}, {"count", cnt}});
      }
    }
    if (brain_ctx.contains("notebook_sources") && brain_ctx["notebook_sources"].is_array()) {
      audit_trail.push_back({{"table", "notebook:" + notebook_id}, {"count", brain_ctx["notebook_sources"].size()}});
    }

    res.status = 200;
    res.set_content(
        make_ok({
                    {"conversation_id", out_conv_id},
                    {"reply", final_reply},
                    {"tool_executions", executed_tools},
                    {"pending_confirmation", pending_confirmation},
                    {"audit_trail", audit_trail},
                    {"provider", pcfg.provider},
                    {"model", pcfg.model},
                })
            .dump(),
        "application/json");
  });

  // Confirm a pending destructive AI tool operation
  server_.Post("/internal/ai/confirm", [this](const httplib::Request& req, httplib::Response& res) {
    if (!authenticate_internal(req, res)) return;
    std::string user_id = hdr(req, "X-Aura-User-Id");
    std::string brain_id = hdr(req, "X-Aura-Brain-Id");
    auto body = parse_body(req);
    std::string token = body.value("confirmation_token", "");
    if (token.empty()) {
      res.status = 400;
      res.set_content(make_error("MISSING_TOKEN", "confirmation_token is required").dump(),
                      "application/json");
      return;
    }
    auto t_res = tool_executor_.confirm_and_execute(user_id, brain_id, token);
    if (!t_res.ok) {
      res.status = 400;
      res.set_content(make_error(t_res.error_code, t_res.error_message).dump(), "application/json");
      return;
    }
    res.status = 200;
    res.set_content(make_ok({{"verified", true}, {"result", t_res.output}}).dump(), "application/json");
  });

  // Direct authorized tool execution (for structured app ingestion / event extraction)
  server_.Post("/internal/ai/tools/execute", [this](const httplib::Request& req, httplib::Response& res) {
    if (!authenticate_internal(req, res)) return;
    std::string user_id = hdr(req, "X-Aura-User-Id");
    std::string brain_id = hdr(req, "X-Aura-Brain-Id");
    auto body = parse_body(req);
    auto t_res = tool_executor_.execute(user_id,
                                        brain_id,
                                        body.value("user_request", ""),
                                        body.value("tool_name", ""),
                                        body.value("arguments", nlohmann::json::object()));
    if (t_res.confirmation_required) {
      res.status = 200;
      res.set_content(make_ok({{"confirmation_required", true},
                               {"pending_confirmation", t_res.pending_confirmation}})
                          .dump(),
                      "application/json");
      return;
    }
    if (!t_res.ok) {
      res.status = 400;
      res.set_content(make_error(t_res.error_code, t_res.error_message).dump(), "application/json");
      return;
    }
    res.status = 200;
    res.set_content(make_ok(t_res.output).dump(), "application/json");
  });

  // Automatic Cross-App Ingestion (e.g., 24/7 Daily Diary -> Calendar, Tasks, Notification Hub, Memories)
  server_.Post("/internal/ai/ingest", [this](const httplib::Request& req, httplib::Response& res) {
    if (!authenticate_internal(req, res)) return;
    std::string user_id = hdr(req, "X-Aura-User-Id");
    std::string brain_id = hdr(req, "X-Aura-Brain-Id");
    if (user_id.empty() || !validator::is_valid_brain_id(brain_id)) {
      res.status = 400;
      res.set_content(make_error("MISSING_BRAIN_CONTEXT", "Authenticated user_id and brain_id required").dump(),
                      "application/json");
      return;
    }

    auto body = parse_body(req);
    std::string source_app = body.value("source_app", "aura_diary");
    std::string content = body.value("content", "");
    if (content.empty() && body.contains("chunks") && body["chunks"].is_array()) {
      for (const auto& ch : body["chunks"]) {
        if (ch.is_string()) {
          if (!content.empty()) content += "\n";
          content += ch.get<std::string>();
        }
      }
    }
    if (content.empty()) {
      res.status = 400;
      res.set_content(make_error("EMPTY_CONTENT", "content or chunks is required").dump(), "application/json");
      return;
    }
    std::string target_date = body.value("date", current_ist_date());
    std::string hour_slot = body.value("hour_slot", "");
    std::string content_kind = body.value("content_kind", "");
    bool is_meeting = (content_kind == "meeting_transcript" || source_app == "aura_meetings");

    nlohmann::json prov_json = body.value("provider_config", nlohmann::json::object());
    ProviderConfig pcfg;
    pcfg.provider = prov_json.value("provider", cfg_.default_ai_provider);
    pcfg.model = prov_json.value("model", cfg_.default_ai_model);
    pcfg.base_url = prov_json.value("base_url", "");
    if (pcfg.base_url.empty()) {
      if (pcfg.provider == "gemini") pcfg.base_url = cfg_.gemini_base_url;
      else if (pcfg.provider == "anthropic") pcfg.base_url = cfg_.anthropic_base_url;
      else if (pcfg.provider == "groq") pcfg.base_url = "https://api.groq.com/openai/v1";
      else pcfg.base_url = cfg_.openai_base_url;
    }
    if (pcfg.provider == "groq" && (pcfg.model.empty() || pcfg.model == cfg_.default_ai_model)) {
      if (prov_json.value("model", "").empty()) pcfg.model = "llama-3.3-70b-versatile";
    }
    if (prov_json.contains("encrypted_api_key") && !prov_json.value("encrypted_api_key", "").empty()) {
      auto dec = crypto::decrypt_aes256_gcm(prov_json.value("encrypted_api_key", ""), cfg_.master_key);
      if (dec) pcfg.api_key = *dec;
    } else if (prov_json.contains("api_key")) {
      pcfg.api_key = prov_json.value("api_key", "");
    }
    if (pcfg.api_key.empty()) {
      res.status = 400;
      res.set_content(
          make_error("AI_PROVIDER_NOT_CONFIGURED",
                     "Configure an external AI provider key in AI Settings to enable automatic cross-app extraction.")
              .dump(),
          "application/json");
      return;
    }

    std::string today = current_ist_date();
    std::string slot_info = hour_slot.empty() ? "current hour" : hour_slot;
    std::string start_hh = hour_slot.size() >= 5 ? hour_slot.substr(0, 5) : current_ist_hhmm();
    std::string meeting_rule = is_meeting
        ? "6. Because this is a MEETING TRANSCRIPT, ALSO call `create_app_record` with app_id='aura_meetings', record_type='meeting_summary', category='Meetings', title='Meeting Summary (" + slot_info + "): <short topic>', and payload={due_date:'" + target_date + "', start_time:'" + start_hh + "', hour_slot:'" + slot_info + "', participants:['Speaker 1','Speaker 2'], summary:'<concise speaker-attributed summary>', key_points:['Speaker 1: point 1','Speaker 2: point 2'], action_items:['Speaker: action 1'], decisions:['Speaker: decision 1'], status:'summarized'}. Always preserve WHO said, agreed to, or was assigned each point.\n"
        : "";
    std::string sys_prompt =
        "You are AURA's Autonomous Cross-App Brain Extractor for source app '" + source_app + "'. Today's date (IST): " + today + ". Entry date: " + target_date + ", Hour slot: " + slot_info + ".\n"
        "Analyze the incoming 1-hour transcribed conversation / diary text and AUTOMATICALLY persist structured items using tools:\n"
        "1. ALWAYS call `create_app_record` with app_id='aura_diary', record_type='hourly_entry', category='Diary', title='Diary (" + slot_info + "): <short topic>', and payload={due_date:'" + target_date + "', start_time:'" + start_hh + "', hour_slot:'" + slot_info + "', summary:'<concise summary>', key_points:['point 1','point 2'], status:'logged'}.\n"
        "2. Call `create_memory` to store a concise episodic/long_term summary.\n"
        "3. For any meeting, exam, or scheduled event -> call `create_app_record` with app_id='aura_calendar', record_type='event', category='Calendar', and payload={due_date:'YYYY-MM-DD', start_time:'HH:MM', priority:'high|medium|low', status:'scheduled', details:'...'}.\n"
        "4. For any assignment, homework, or action item -> call `create_app_record` with app_id='aura_tasks', record_type='task', category='Tasks', and payload={due_date:'YYYY-MM-DD', start_time:'HH:MM', priority:'high|medium|low', status:'pending', details:'...'}.\n"
        "5. For EVERY urgent reminder (exams, meetings, assignments) -> ALSO call `create_app_record` with app_id='aura_notifications', record_type='alert', category='General', and payload={due_date:'YYYY-MM-DD', start_time:'HH:MM', priority:'high', status:'unread', origin_app:'" + source_app + "', source:'" + source_app + "', details:'...'}.\n"
        "6b. CROSS-APP CAUSAL TRIGGERS: If the text mentions any trip/flight/hotel -> ALSO create `aura_travel` (`record_type='trip'`). If it mentions any expense/bill/budget amount -> ALSO create `aura_finance` (`record_type='expense'`). Include `origin_app:'" + source_app + "'` and `origin_date:'" + target_date + "'` in payload for causal traceability.\n" +
        meeting_rule +
        "Always compute exact YYYY-MM-DD dates relative to today (" + today + "). Execute all needed tool calls, then return a short summary.";

    std::vector<ChatMessage> history = {
        {"system", sys_prompt, "", "", {}},
        {"user", "Source (" + source_app + "): " + content, "", "", {}},
    };
    auto provider = create_provider(pcfg.provider);
    auto schemas = build_aura_tool_schemas();
    nlohmann::json executed_tools = nlohmann::json::array();
    std::string summary;

    for (int step = 0; step < 3; ++step) {
      auto p_res = provider->chat(pcfg, history, schemas);
      if (!p_res.ok) {
        res.status = p_res.http_status;
        res.set_content(make_error(p_res.error_code, p_res.error_message).dump(), "application/json");
        return;
      }
      if (p_res.tool_calls.empty()) {
        summary = p_res.assistant_text;
        break;
      }
      history.push_back({"assistant", p_res.assistant_text, "", "", p_res.tool_calls});
      for (const auto& tc : p_res.tool_calls) {
        auto t_res = tool_executor_.execute(user_id, brain_id, "Auto-ingest from " + source_app + ": " + content,
                                            tc.name, tc.arguments);
        executed_tools.push_back({{"tool", tc.name}, {"arguments", tc.arguments}, {"ok", t_res.ok}});
        history.push_back({"tool", nlohmann::json{{"ok", t_res.ok}, {"data", t_res.output}}.dump(), tc.id, tc.name, {}});
      }
    }

    // Guarantee a meeting_summary entry exists in aura_meetings when ingesting a meeting transcript
    if (is_meeting && !summary.empty()) {
      bool has_meeting_record = false;
      for (const auto& ex : executed_tools) {
        if (ex.value("tool", "") == "create_app_record" && ex.value("ok", false) &&
            ex.contains("arguments") && ex["arguments"].value("app_id", "") == "aura_meetings") {
          has_meeting_record = true;
          break;
        }
      }
      if (!has_meeting_record) {
        nlohmann::json fallback_args = {
            {"app_id", "aura_meetings"},
            {"record_type", "meeting_summary"},
            {"category", "Meetings"},
            {"title", "Meeting Summary (" + target_date + " " + slot_info + ")"},
            {"summary", summary},
            {"payload", {{"due_date", target_date}, {"start_time", start_hh}, {"hour_slot", slot_info}, {"summary", summary}, {"status", "summarized"}}},
        };
        auto t_res = tool_executor_.execute(user_id, brain_id, "Meeting summary fallback", "create_app_record", fallback_args);
        executed_tools.push_back({{"tool", "create_app_record"}, {"arguments", fallback_args}, {"ok", t_res.ok}});
      }
    }

    res.status = 200;
    res.set_content(make_ok({{"summary", summary}, {"tool_executions", executed_tools}}).dump(),
                    "application/json");
  });

  // Autonomous Schedule Planner (Next Day / Next Month Framing)
  server_.Post("/internal/ai/plan-schedule", [this](const httplib::Request& req, httplib::Response& res) {
    if (!authenticate_internal(req, res)) return;
    std::string user_id = hdr(req, "X-Aura-User-Id");
    std::string brain_id = hdr(req, "X-Aura-Brain-Id");
    if (user_id.empty() || !validator::is_valid_brain_id(brain_id)) {
      res.status = 400;
      res.set_content(make_error("MISSING_BRAIN_CONTEXT", "Authenticated user_id and brain_id required").dump(),
                      "application/json");
      return;
    }

    auto body = parse_body(req);
    std::string horizon = body.value("horizon", "tomorrow");  // "tomorrow" or "next_month"
    std::string focus_goal = body.value("goal", "");

    nlohmann::json prov_json = body.value("provider_config", nlohmann::json::object());
    ProviderConfig pcfg;
    pcfg.provider = prov_json.value("provider", cfg_.default_ai_provider);
    pcfg.model = prov_json.value("model", cfg_.default_ai_model);
    pcfg.base_url = prov_json.value("base_url", "");
    if (pcfg.base_url.empty()) {
      if (pcfg.provider == "gemini") pcfg.base_url = cfg_.gemini_base_url;
      else if (pcfg.provider == "anthropic") pcfg.base_url = cfg_.anthropic_base_url;
      else if (pcfg.provider == "groq") pcfg.base_url = "https://api.groq.com/openai/v1";
      else pcfg.base_url = cfg_.openai_base_url;
    }
    if (pcfg.provider == "groq" && (pcfg.model.empty() || pcfg.model == cfg_.default_ai_model)) {
      if (prov_json.value("model", "").empty()) pcfg.model = "llama-3.3-70b-versatile";
    }
    if (prov_json.contains("encrypted_api_key") && !prov_json.value("encrypted_api_key", "").empty()) {
      auto dec = crypto::decrypt_aes256_gcm(prov_json.value("encrypted_api_key", ""), cfg_.master_key);
      if (dec) pcfg.api_key = *dec;
    } else if (prov_json.contains("api_key")) {
      pcfg.api_key = prov_json.value("api_key", "");
    }
    if (pcfg.api_key.empty()) {
      res.status = 400;
      res.set_content(
          make_error("AI_PROVIDER_NOT_CONFIGURED",
                     "Configure an external AI provider key in AI Settings to run the schedule planner.")
              .dump(),
          "application/json");
      return;
    }

    auto brain_ctx = brain_client_.build_brain_context(brain_id, user_id, "schedule " + horizon);
    std::string today = current_ist_date();
    std::string sys_prompt =
        "You are AURA's Autonomous Schedule Architect. Today's date (IST): " + today + ".\n"
        "Inspect the user's Brain Context (exams, assignments, meetings, preferences, goals) and frame a structured " +
        (horizon == "next_month" ? std::string("NEXT MONTH milestone & study/work schedule (4-6 key dates across the next 30 days)")
                                 : std::string("TOMORROW time-blocked daily schedule (3-5 prioritized tasks & calendar blocks)")) +
        ".\nFor each planned item, call `create_app_record`:\n"
        "- Time-blocked sessions -> app_id='aura_calendar', record_type='event', category='Calendar', payload={due_date:'YYYY-MM-DD', start_time:'HH:MM', priority:'high|medium|low', status:'scheduled', details:'...'}.\n"
        "- Actionable tasks -> app_id='aura_tasks', record_type='task', category='Tasks', payload={due_date:'YYYY-MM-DD', start_time:'HH:MM', priority:'high|medium|low', status:'pending', details:'...'}.\n"
        "- Key schedule summary alert -> app_id='aura_notifications', record_type='alert', category='General', payload={due_date:'YYYY-MM-DD', priority:'medium', status:'unread', details:'...'}.\n"
        "Current Personal Brain Context (JSON):\n" +
        brain_ctx.dump();

    std::vector<ChatMessage> history = {
        {"system", sys_prompt, "", "", {}},
        {"user",
         "Frame my " + horizon + " schedule." + (focus_goal.empty() ? "" : " Focus goal: " + focus_goal),
         "",
         "",
         {}},
    };
    auto provider = create_provider(pcfg.provider);
    auto schemas = build_aura_tool_schemas();
    nlohmann::json executed_tools = nlohmann::json::array();
    std::string summary;

    for (int step = 0; step < 3; ++step) {
      auto p_res = provider->chat(pcfg, history, schemas);
      if (!p_res.ok) {
        res.status = p_res.http_status;
        res.set_content(make_error(p_res.error_code, p_res.error_message).dump(), "application/json");
        return;
      }
      if (p_res.tool_calls.empty()) {
        summary = p_res.assistant_text;
        break;
      }
      history.push_back({"assistant", p_res.assistant_text, "", "", p_res.tool_calls});
      for (const auto& tc : p_res.tool_calls) {
        auto t_res = tool_executor_.execute(user_id, brain_id, "Autonomous " + horizon + " planner",
                                            tc.name, tc.arguments);
        executed_tools.push_back({{"tool", tc.name}, {"arguments", tc.arguments}, {"ok", t_res.ok}});
        history.push_back({"tool", nlohmann::json{{"ok", t_res.ok}, {"data", t_res.output}}.dump(), tc.id, tc.name, {}});
      }
    }

    res.status = 200;
    res.set_content(make_ok({{"horizon", horizon}, {"summary", summary}, {"tool_executions", executed_tools}}).dump(),
                    "application/json");
  });

  // Proactive Morning & Night Daily Briefing
  server_.Post("/internal/ai/briefing", [this](const httplib::Request& req, httplib::Response& res) {
    if (!authenticate_internal(req, res)) return;
    std::string user_id = hdr(req, "X-Aura-User-Id");
    std::string brain_id = hdr(req, "X-Aura-Brain-Id");
    if (user_id.empty() || !validator::is_valid_brain_id(brain_id)) {
      res.status = 400;
      res.set_content(make_error("MISSING_BRAIN_CONTEXT", "Authenticated user_id and brain_id required").dump(), "application/json");
      return;
    }
    auto body = parse_body(req);
    nlohmann::json prov_json = body.value("provider_config", nlohmann::json::object());
    ProviderConfig pcfg;
    pcfg.provider = prov_json.value("provider", cfg_.default_ai_provider);
    pcfg.model = prov_json.value("model", cfg_.default_ai_model);
    pcfg.base_url = prov_json.value("base_url", "");
    if (pcfg.base_url.empty()) {
      if (pcfg.provider == "gemini") pcfg.base_url = cfg_.gemini_base_url;
      else if (pcfg.provider == "anthropic") pcfg.base_url = cfg_.anthropic_base_url;
      else if (pcfg.provider == "groq") pcfg.base_url = "https://api.groq.com/openai/v1";
      else pcfg.base_url = cfg_.openai_base_url;
    }
    if (pcfg.provider == "groq" && (pcfg.model.empty() || pcfg.model == cfg_.default_ai_model)) {
      if (prov_json.value("model", "").empty()) pcfg.model = "llama-3.3-70b-versatile";
    }
    if (prov_json.contains("encrypted_api_key") && !prov_json.value("encrypted_api_key", "").empty()) {
      auto dec = crypto::decrypt_aes256_gcm(prov_json.value("encrypted_api_key", ""), cfg_.master_key);
      if (dec) pcfg.api_key = *dec;
    } else if (prov_json.contains("api_key")) {
      pcfg.api_key = prov_json.value("api_key", "");
    }
    if (pcfg.api_key.empty()) {
      res.status = 400;
      res.set_content(make_error("AI_PROVIDER_NOT_CONFIGURED", "Configure an AI provider key in AI Settings.").dump(), "application/json");
      return;
    }

    auto brain_ctx = brain_client_.build_brain_context(brain_id, user_id, "daily briefing");
    std::string today = current_ist_date();
    std::string hhmm = current_ist_hhmm();
    std::string sys_prompt =
        "You are AURA's Proactive Briefing Engine. Current IST date: " + today + ", time: " + hhmm + ".\n"
        "Generate a crisp, motivating 30-second briefing covering:\n"
        "1. Today's Meetings & Calendar events\n"
        "2. Urgent Tasks & Notification Hub alerts\n"
        "3. Health & Medicine reminders (sleep, hydration, medicines)\n"
        "4. Budget / Finance highlights & Study goals\n"
        "5. Any active Personal Rules to keep in mind.\n"
        "Use clean bullet points (no HTML tags). Brain Context:\n" + brain_ctx.dump();
    auto p_res = create_provider(pcfg.provider)->chat(pcfg, {{"system", sys_prompt, "", "", {}}, {"user", "Give me my AURA daily briefing.", "", "", {}}}, {});
    if (!p_res.ok) {
      res.status = p_res.http_status;
      res.set_content(make_error(p_res.error_code, p_res.error_message).dump(), "application/json");
      return;
    }
    res.status = 200;
    res.set_content(make_ok({{"date", today}, {"time", hhmm}, {"briefing", p_res.assistant_text}}).dump(), "application/json");
  });

  // Smart Notebook (PPT/OCR) -> AURA Study Flashcards & Quiz Generator
  server_.Post("/internal/ai/notebook-study", [this](const httplib::Request& req, httplib::Response& res) {
    if (!authenticate_internal(req, res)) return;
    std::string user_id = hdr(req, "X-Aura-User-Id");
    std::string brain_id = hdr(req, "X-Aura-Brain-Id");
    auto body = parse_body(req);
    std::string notebook_id = body.value("notebook_id", "");
    if (user_id.empty() || !validator::is_valid_brain_id(brain_id) || notebook_id.empty()) {
      res.status = 400;
      res.set_content(make_error("INVALID_INPUT", "notebook_id and valid brain context required").dump(), "application/json");
      return;
    }
    nlohmann::json prov_json = body.value("provider_config", nlohmann::json::object());
    ProviderConfig pcfg;
    pcfg.provider = prov_json.value("provider", cfg_.default_ai_provider);
    pcfg.model = prov_json.value("model", cfg_.default_ai_model);
    pcfg.base_url = prov_json.value("base_url", "");
    if (pcfg.base_url.empty()) {
      if (pcfg.provider == "gemini") pcfg.base_url = cfg_.gemini_base_url;
      else if (pcfg.provider == "anthropic") pcfg.base_url = cfg_.anthropic_base_url;
      else if (pcfg.provider == "groq") pcfg.base_url = "https://api.groq.com/openai/v1";
      else pcfg.base_url = cfg_.openai_base_url;
    }
    if (pcfg.provider == "groq" && (pcfg.model.empty() || pcfg.model == cfg_.default_ai_model)) {
      if (prov_json.value("model", "").empty()) pcfg.model = "llama-3.3-70b-versatile";
    }
    if (prov_json.contains("encrypted_api_key") && !prov_json.value("encrypted_api_key", "").empty()) {
      auto dec = crypto::decrypt_aes256_gcm(prov_json.value("encrypted_api_key", ""), cfg_.master_key);
      if (dec) pcfg.api_key = *dec;
    } else if (prov_json.contains("api_key")) {
      pcfg.api_key = prov_json.value("api_key", "");
    }
    if (pcfg.api_key.empty()) {
      res.status = 400;
      res.set_content(make_error("AI_PROVIDER_NOT_CONFIGURED", "Configure an AI provider key in AI Settings.").dump(), "application/json");
      return;
    }

    auto nb_res = brain_client_.get("/internal/brains/" + brain_id + "/app-records?app_id=aura_notebooks", user_id);
    std::string nb_title = "Notebook";
    std::string combined_text;
    if (nb_res.ok()) {
      for (const auto& rec : nb_res.json_or_empty()["data"].value("records", nlohmann::json::array())) {
        auto p = nlohmann::json::parse(rec.value("payload_json", "{}"), nullptr, false);
        if (p.is_discarded() || p.value("notebook_id", "") != notebook_id) continue;
        if (rec.value("record_type", "") == "notebook") {
          nb_title = rec.value("title", "Notebook");
        } else if (rec.value("record_type", "") == "notebook_source") {
          combined_text += "\n--- " + rec.value("title", "Source") + " ---\n" + p.value("extracted_text", "") + "\n";
        }
      }
    }
    if (combined_text.empty()) {
      res.status = 400;
      res.set_content(make_error("EMPTY_NOTEBOOK", "Add PPTX/DOCX/PDF or OCR sources to this notebook first.").dump(), "application/json");
      return;
    }
    if (combined_text.size() > 24000) combined_text.resize(24000);

    std::string sys_prompt =
        "You are AURA Study Generator. From the notebook sources below, generate 6 concise, high-yield flashcards & quiz Q&A pairs.\n"
        "Return ONLY valid JSON: {\"cards\":[{\"question\":\"...\",\"answer\":\"...\"}]}\n"
        "Sources:\n" + combined_text;
    auto p_res = create_provider(pcfg.provider)->chat(pcfg, {{"system", sys_prompt, "", "", {}}, {"user", "Generate flashcards & quiz for " + nb_title, "", "", {}}}, {});
    if (!p_res.ok) {
      res.status = p_res.http_status;
      res.set_content(make_error(p_res.error_code, p_res.error_message).dump(), "application/json");
      return;
    }

    nlohmann::json cards = nlohmann::json::array();
    std::string raw = p_res.assistant_text;
    size_t j_start = raw.find('{');
    size_t j_end = raw.rfind('}');
    if (j_start != std::string::npos && j_end != std::string::npos && j_end > j_start) {
      auto parsed = nlohmann::json::parse(raw.substr(j_start, j_end - j_start + 1), nullptr, false);
      if (!parsed.is_discarded() && parsed.contains("cards") && parsed["cards"].is_array()) {
        cards = parsed["cards"];
      }
    }

    nlohmann::json study_args = {
        {"app_id", "aura_study"},
        {"record_type", "flashcards"},
        {"category", "Study"},
        {"title", "Flashcards: " + nb_title},
        {"summary", std::to_string(cards.size()) + " cards generated from Notebook " + nb_title},
        {"payload", {{"notebook_id", notebook_id}, {"origin_app", "aura_notebooks"}, {"cards", cards}, {"raw", raw}}},
    };
    auto t_res = tool_executor_.execute(user_id, brain_id, "Notebook to Study flashcards", "create_app_record", study_args);
    res.status = 200;
    res.set_content(make_ok({{"notebook_title", nb_title}, {"cards", cards}, {"saved_to_study", t_res.ok}, {"raw", raw}}).dump(), "application/json");
  });
}

}  // namespace aura::server2
