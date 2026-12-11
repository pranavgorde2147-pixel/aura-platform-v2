#include "server2/ai_provider.hpp"

#include "aura/crypto.hpp"
#include "aura/http_client.hpp"
#include "aura/logger.hpp"

namespace aura::server2 {

namespace {

class OpenAIProvider final : public IAIProvider {
 public:
  ProviderResult chat(const ProviderConfig& cfg,
                      const std::vector<ChatMessage>& messages,
                      const nlohmann::json& tool_schemas) override {
    ProviderResult result;
    if (cfg.api_key.empty()) {
      result.http_status = 400;
      result.error_code = "AI_PROVIDER_NOT_CONFIGURED";
      result.error_message = "External OpenAI API key is not configured for this user";
      return result;
    }

    std::string base = cfg.base_url.empty() ? "https://api.openai.com/v1" : cfg.base_url;
    while (!base.empty() && base.back() == '/') base.pop_back();
    std::string url = base + "/chat/completions";

    nlohmann::json msg_arr = nlohmann::json::array();
    for (const auto& m : messages) {
      if (m.role != "tool" && m.content.empty() && m.tool_calls.empty()) continue;
      nlohmann::json jm = {{"role", m.role}, {"content", m.content}};
      if (m.role == "tool") {
        jm["tool_call_id"] = m.tool_call_id.empty() ? "call_0" : m.tool_call_id;
        if (!m.name.empty()) jm["name"] = m.name;
      } else if (m.role == "assistant" && !m.tool_calls.empty()) {
        nlohmann::json tcs = nlohmann::json::array();
        for (const auto& tc : m.tool_calls) {
          tcs.push_back({
              {"id", tc.id},
              {"type", "function"},
              {"function", {{"name", tc.name}, {"arguments", tc.arguments.dump()}}},
          });
        }
        jm["tool_calls"] = tcs;
        if (m.content.empty()) jm["content"] = nullptr;
      }
      msg_arr.push_back(std::move(jm));
    }

    nlohmann::json tools_arr = nlohmann::json::array();
    for (const auto& t : tool_schemas) {
      tools_arr.push_back({{"type", "function"}, {"function", t}});
    }

    nlohmann::json payload = {
        {"model", cfg.model.empty() ? "gpt-4o-mini" : cfg.model},
        {"messages", msg_arr},
        {"temperature", 0.2},
    };
    if (!tools_arr.empty()) {
      payload["tools"] = tools_arr;
      payload["tool_choice"] = "auto";
    }

    auto http_resp = HttpClient::post_json(
        url, payload, {{"Authorization", "Bearer " + cfg.api_key}}, 90000);
    // Fallback: Groq / OpenAI-compatible providers can return HTTP 400 (e.g. tool_use_failed)
    // on complex delete/edit prompts; retry once without tools so chat still succeeds cleanly.
    if (http_resp.error_message.empty() && http_resp.status_code == 400 && payload.contains("tools")) {
      payload.erase("tools");
      payload.erase("tool_choice");
      http_resp = HttpClient::post_json(
          url, payload, {{"Authorization", "Bearer " + cfg.api_key}}, 90000);
    }
    if (!http_resp.error_message.empty()) {
      result.http_status = 502;
      result.error_code = "EXTERNAL_AI_UNREACHABLE";
      result.error_message = "External OpenAI provider connection failed: " + http_resp.error_message;
      return result;
    }
    auto body = http_resp.json_or_empty();
    if (!http_resp.ok()) {
      result.http_status = 502;
      result.error_code = "EXTERNAL_AI_ERROR";
      result.error_message =
          body.contains("error") && body["error"].is_object()
              ? body["error"].value("message", "External AI provider returned HTTP " + std::to_string(http_resp.status_code))
              : ("External AI provider returned HTTP " + std::to_string(http_resp.status_code));
      return result;
    }

    if (!body.contains("choices") || !body["choices"].is_array() || body["choices"].empty()) {
      result.http_status = 502;
      result.error_code = "INVALID_AI_RESPONSE";
      result.error_message = "External AI provider returned empty choices";
      return result;
    }

    const auto& msg = body["choices"][0]["message"];
    if (msg.contains("content") && msg["content"].is_string()) {
      result.assistant_text = msg["content"].get<std::string>();
    }
    if (msg.contains("tool_calls") && msg["tool_calls"].is_array()) {
      for (const auto& tc : msg["tool_calls"]) {
        ToolCall call;
        call.id = tc.value("id", "call_" + crypto::random_hex(4));
        const auto& fn = tc.value("function", nlohmann::json::object());
        call.name = fn.value("name", "");
        if (fn.contains("arguments") && fn["arguments"].is_string()) {
          auto parsed = nlohmann::json::parse(fn["arguments"].get<std::string>(), nullptr, false);
          call.arguments = parsed.is_discarded() ? nlohmann::json::object() : parsed;
        } else if (fn.contains("arguments") && fn["arguments"].is_object()) {
          call.arguments = fn["arguments"];
        }
        if (!call.name.empty()) result.tool_calls.push_back(std::move(call));
      }
    }
    result.ok = true;
    return result;
  }
};

class GeminiProvider final : public IAIProvider {
 public:
  ProviderResult chat(const ProviderConfig& cfg,
                      const std::vector<ChatMessage>& messages,
                      const nlohmann::json& tool_schemas) override {
    ProviderResult result;
    if (cfg.api_key.empty()) {
      result.http_status = 400;
      result.error_code = "AI_PROVIDER_NOT_CONFIGURED";
      result.error_message = "External Gemini API key is not configured for this user";
      return result;
    }

    std::string base = cfg.base_url.empty() ? "https://generativelanguage.googleapis.com/v1beta" : cfg.base_url;
    while (!base.empty() && base.back() == '/') base.pop_back();
    std::string model = cfg.model.empty() ? "gemini-2.0-flash" : cfg.model;
    std::string url = base + "/models/" + model + ":generateContent?key=" + cfg.api_key;

    std::string system_text;
    nlohmann::json contents = nlohmann::json::array();
    auto push_gemini_msg = [&](const std::string& role, const nlohmann::json& parts) {
      if (parts.empty()) return;
      if (!contents.empty() && contents.back().value("role", "") == role) {
        for (const auto& p : parts) {
          contents.back()["parts"].push_back(p);
        }
      } else {
        contents.push_back({{"role", role}, {"parts", parts}});
      }
    };
    for (const auto& m : messages) {
      if (m.role == "system") {
        system_text += m.content + "\n";
      } else if (m.role == "user") {
        if (!m.content.empty()) {
          push_gemini_msg("user", nlohmann::json::array({{{"text", m.content}}}));
        }
      } else if (m.role == "assistant") {
        nlohmann::json parts = nlohmann::json::array();
        if (!m.content.empty()) parts.push_back({{"text", m.content}});
        for (const auto& tc : m.tool_calls) {
          parts.push_back({{"functionCall", {{"name", tc.name}, {"args", tc.arguments}}}});
        }
        push_gemini_msg("model", parts);
      } else if (m.role == "tool") {
        nlohmann::json resp_obj = nlohmann::json::parse(m.content, nullptr, false);
        if (resp_obj.is_discarded()) resp_obj = {{"result", m.content}};
        push_gemini_msg("user", nlohmann::json::array({{{"functionResponse",
                                                         {{"name", m.name}, {"response", resp_obj}}}}}));
      }
    }

    nlohmann::json payload = {
        {"contents", contents},
        {"tools", {{{"functionDeclarations", tool_schemas}}}},
        {"generationConfig", {{"temperature", 0.2}}},
    };
    if (!system_text.empty()) {
      payload["systemInstruction"] = {{"parts", {{{"text", system_text}}}}};
    }

    auto http_resp = HttpClient::post_json(url, payload, {}, 90000);
    if (!http_resp.error_message.empty()) {
      result.http_status = 502;
      result.error_code = "EXTERNAL_AI_UNREACHABLE";
      result.error_message = "External Gemini provider connection failed: " + http_resp.error_message;
      return result;
    }
    auto body = http_resp.json_or_empty();
    if (!http_resp.ok()) {
      result.http_status = 502;
      result.error_code = "EXTERNAL_AI_ERROR";
      result.error_message =
          body.contains("error") && body["error"].is_object()
              ? body["error"].value("message", "Gemini API returned HTTP " + std::to_string(http_resp.status_code))
              : ("Gemini API returned HTTP " + std::to_string(http_resp.status_code));
      return result;
    }

    if (!body.contains("candidates") || !body["candidates"].is_array() || body["candidates"].empty()) {
      result.http_status = 502;
      result.error_code = "INVALID_AI_RESPONSE";
      result.error_message = "Gemini returned empty candidates";
      return result;
    }

    const auto& parts = body["candidates"][0]["content"]["parts"];
    if (parts.is_array()) {
      for (const auto& p : parts) {
        if (p.contains("text") && p["text"].is_string()) {
          if (!result.assistant_text.empty()) result.assistant_text += "\n";
          result.assistant_text += p["text"].get<std::string>();
        } else if (p.contains("functionCall") && p["functionCall"].is_object()) {
          ToolCall call;
          call.id = "gemini_" + crypto::random_hex(4);
          call.name = p["functionCall"].value("name", "");
          call.arguments = p["functionCall"].value("args", nlohmann::json::object());
          if (!call.name.empty()) result.tool_calls.push_back(std::move(call));
        }
      }
    }
    result.ok = true;
    return result;
  }
};

class AnthropicProvider final : public IAIProvider {
 public:
  ProviderResult chat(const ProviderConfig& cfg,
                      const std::vector<ChatMessage>& messages,
                      const nlohmann::json& tool_schemas) override {
    ProviderResult result;
    if (cfg.api_key.empty()) {
      result.http_status = 400;
      result.error_code = "AI_PROVIDER_NOT_CONFIGURED";
      result.error_message = "External Anthropic API key is not configured for this user";
      return result;
    }

    std::string base = cfg.base_url.empty() ? "https://api.anthropic.com/v1" : cfg.base_url;
    while (!base.empty() && base.back() == '/') base.pop_back();
    std::string url = base + "/messages";

    std::string system_text;
    nlohmann::json msg_arr = nlohmann::json::array();
    for (const auto& m : messages) {
      if (m.role == "system") {
        system_text += m.content + "\n";
      } else if (m.role == "user") {
        msg_arr.push_back({{"role", "user"}, {"content", m.content}});
      } else if (m.role == "assistant") {
        nlohmann::json blocks = nlohmann::json::array();
        if (!m.content.empty()) blocks.push_back({{"type", "text"}, {"text", m.content}});
        for (const auto& tc : m.tool_calls) {
          blocks.push_back({{"type", "tool_use"}, {"id", tc.id}, {"name", tc.name}, {"input", tc.arguments}});
        }
        msg_arr.push_back({{"role", "assistant"}, {"content", blocks}});
      } else if (m.role == "tool") {
        msg_arr.push_back({{"role", "user"},
                           {"content",
                            {{{"type", "tool_result"},
                              {"tool_use_id", m.tool_call_id},
                              {"content", m.content}}}}});
      }
    }

    nlohmann::json tools = nlohmann::json::array();
    for (const auto& t : tool_schemas) {
      tools.push_back({{"name", t["name"]},
                       {"description", t["description"]},
                       {"input_schema", t["parameters"]}});
    }

    nlohmann::json payload = {
        {"model", cfg.model.empty() ? "claude-3-5-sonnet-latest" : cfg.model},
        {"max_tokens", 1500},
        {"system", system_text},
        {"messages", msg_arr},
        {"tools", tools},
    };

    auto http_resp = HttpClient::post_json(
        url,
        payload,
        {{"x-api-key", cfg.api_key}, {"anthropic-version", "2023-06-01"}},
        90000);
    if (!http_resp.error_message.empty()) {
      result.http_status = 502;
      result.error_code = "EXTERNAL_AI_UNREACHABLE";
      result.error_message = "External Anthropic provider connection failed: " + http_resp.error_message;
      return result;
    }
    auto body = http_resp.json_or_empty();
    if (!http_resp.ok()) {
      result.http_status = 502;
      result.error_code = "EXTERNAL_AI_ERROR";
      result.error_message =
          body.contains("error") && body["error"].is_object()
              ? body["error"].value("message", "Anthropic API returned HTTP " + std::to_string(http_resp.status_code))
              : ("Anthropic API returned HTTP " + std::to_string(http_resp.status_code));
      return result;
    }

    if (body.contains("content") && body["content"].is_array()) {
      for (const auto& b : body["content"]) {
        std::string btype = b.value("type", "");
        if (btype == "text") {
          if (!result.assistant_text.empty()) result.assistant_text += "\n";
          result.assistant_text += b.value("text", "");
        } else if (btype == "tool_use") {
          ToolCall call;
          call.id = b.value("id", "claude_" + crypto::random_hex(4));
          call.name = b.value("name", "");
          call.arguments = b.value("input", nlohmann::json::object());
          if (!call.name.empty()) result.tool_calls.push_back(std::move(call));
        }
      }
    }
    result.ok = true;
    return result;
  }
};

}  // namespace

std::unique_ptr<IAIProvider> create_provider(const std::string& provider_name) {
  if (provider_name == "gemini") return std::make_unique<GeminiProvider>();
  if (provider_name == "anthropic") return std::make_unique<AnthropicProvider>();
  return std::make_unique<OpenAIProvider>();
}

nlohmann::json build_aura_tool_schemas() {
  return nlohmann::json::array({
      {{"name", "search_memories"},
       {"description", "Search memories stored in the user's private Brain SQLite vault."},
       {"parameters",
        {{"type", "object"},
         {"properties",
          {{"query", {{"type", "string"}, {"description", "Search text"}}},
           {"category", {{"type", "string"}, {"description", "Optional category filter"}}},
           {"memory_type", {{"type", "string"}, {"description", "short_term|long_term|episodic|semantic|structured"}}}}},
         {"required", nlohmann::json::array()}}}},
      {{"name", "create_memory"},
       {"description", "Insert a new verified memory record into the user's Brain database."},
       {"parameters",
        {{"type", "object"},
         {"properties",
          {{"title", {{"type", "string"}}},
           {"content", {{"type", "string"}}},
           {"category", {{"type", "string"}}},
           {"memory_type", {{"type", "string"}}},
           {"source_app", {{"type", "string"}}},
           {"importance", {{"type", "integer"}}}}},
         {"required", {"title", "content"}}}}},
      {{"name", "update_memory"},
       {"description", "Update an existing memory record by ID in the user's Brain database."},
       {"parameters",
        {{"type", "object"},
         {"properties",
          {{"memory_id", {{"type", "integer"}}},
           {"title", {{"type", "string"}}},
           {"content", {{"type", "string"}}},
           {"category", {{"type", "string"}}},
           {"importance", {{"type", "integer"}}}}},
         {"required", {"memory_id"}}}}},
      {{"name", "delete_memory"},
       {"description",
        "Delete a memory record by ID. Requires explicit user confirmation unless confirmed=true."},
       {"parameters",
        {{"type", "object"},
         {"properties",
          {{"memory_id", {{"type", "integer"}}},
           {"confirmed", {{"type", "boolean"}}}}},
         {"required", {"memory_id"}}}}},
      {{"name", "get_preferences"},
       {"description", "Read all personal preferences stored in personal_preferences table."},
       {"parameters", {{"type", "object"}, {"properties", nlohmann::json::object()}, {"required", nlohmann::json::array()}}}},
      {{"name", "set_preference"},
       {"description", "Insert or update a personal preference key/value in personal_preferences."},
       {"parameters",
        {{"type", "object"},
         {"properties",
          {{"preference_key", {{"type", "string"}}},
           {"preference_value", {{"type", "string"}}},
           {"category", {{"type", "string"}}}}},
         {"required", {"preference_key", "preference_value"}}}}},
      {{"name", "delete_preference"},
       {"description", "Delete a personal preference by key. Requires explicit user confirmation."},
       {"parameters",
        {{"type", "object"},
         {"properties",
          {{"preference_key", {{"type", "string"}}},
           {"confirmed", {{"type", "boolean"}}}}},
         {"required", {"preference_key"}}}}},
      {{"name", "search_documents"},
       {"description", "List or search documents stored in the user's private Brain vault."},
       {"parameters",
        {{"type", "object"},
         {"properties", {{"category", {{"type", "string"}}}}}}}},
      {{"name", "move_document_category"},
       {"description", "Move a document into a different category folder in the Brain vault."},
       {"parameters",
        {{"type", "object"},
         {"properties",
          {{"document_id", {{"type", "integer"}}},
           {"category", {{"type", "string"}}}}},
         {"required", {"document_id", "category"}}}}},
      {{"name", "rename_document"},
       {"description", "Rename a document in the user's Brain vault."},
       {"parameters",
        {{"type", "object"},
         {"properties",
          {{"document_id", {{"type", "integer"}}},
           {"filename", {{"type", "string"}}}}},
         {"required", {"document_id", "filename"}}}}},
      {{"name", "delete_document"},
       {"description", "Delete a document by ID. Requires explicit user confirmation."},
       {"parameters",
        {{"type", "object"},
         {"properties",
          {{"document_id", {{"type", "integer"}}},
           {"confirmed", {{"type", "boolean"}}}}},
         {"required", {"document_id"}}}}},
      {{"name", "create_app_record"},
       {"description",
        "Create a structured AURA application record (aura_health, aura_diary, aura_travel, aura_meetings, aura_tasks, aura_finance, aura_knowledge, aura_calendar, aura_study, aura_notifications)."},
       {"parameters",
        {{"type", "object"},
         {"properties",
          {{"app_id", {{"type", "string"}}},
           {"record_type", {{"type", "string"}, {"description", "entry|task|event|alert"}}},
           {"title", {{"type", "string"}}},
           {"category", {{"type", "string"}}},
           {"summary", {{"type", "string"}}},
           {"payload",
            {{"type", "object"},
             {"description",
              "Structured fields: due_date (YYYY-MM-DD), start_time (HH:MM), priority (high|medium|low), status (pending|scheduled|completed|unread), details (string)"}}}}},
         {"required", {"app_id", "title"}}}}},
      {{"name", "search_app_records"},
       {"description", "Retrieve structured application records from the Brain."},
       {"parameters",
        {{"type", "object"},
         {"properties", {{"app_id", {{"type", "string"}}}}},
         {"required", nlohmann::json::array()}}}},
      {{"name", "update_app_record"},
       {"description", "Update/rewrite an existing application record by ID in the Brain."},
       {"parameters",
        {{"type", "object"},
         {"properties",
          {{"record_id", {{"type", "integer"}}},
           {"title", {{"type", "string"}}},
           {"content", {{"type", "string"}}},
           {"payload", {{"type", "object"}}}}},
         {"required", {"record_id"}}}}},
      {{"name", "delete_app_record"},
       {"description", "Delete an application record by ID. Requires explicit user confirmation unless confirmed=true."},
       {"parameters",
        {{"type", "object"},
         {"properties",
          {{"record_id", {{"type", "integer"}}},
           {"confirmed", {{"type", "boolean"}}}}},
         {"required", {"record_id"}}}}},
      {{"name", "get_timeline"},
       {"description", "Retrieve chronological timeline events from the user's Brain."},
       {"parameters",
        {{"type", "object"},
         {"properties", {{"limit", {{"type", "integer"}}}}}}}},
      {{"name", "link_memories"},
       {"description", "Create a knowledge relationship link between two memory IDs."},
       {"parameters",
        {{"type", "object"},
         {"properties",
          {{"source_memory_id", {{"type", "integer"}}},
           {"target_memory_id", {{"type", "integer"}}},
           {"relation_type", {{"type", "string"}}}}},
         {"required", {"source_memory_id", "target_memory_id", "relation_type"}}}}},
      {{"name", "get_ecosystem_overview"},
       {"description", "Get a complete cross-app overview of the user's Brain summary, recent memories, app records, and timeline."},
       {"parameters", {{"type", "object"}, {"properties", nlohmann::json::object()}, {"required", nlohmann::json::array()}}}},
      {{"name", "create_cross_app_reminder"},
       {"description", "Atomically create a scheduled Calendar event, Task, and Notification Hub alert for a date and time."},
       {"parameters",
        {{"type", "object"},
         {"properties",
          {{"title", {{"type", "string"}}},
           {"due_date", {{"type", "string"}, {"description", "YYYY-MM-DD in IST"}}},
           {"start_time", {{"type", "string"}, {"description", "HH:MM in IST"}}},
           {"priority", {{"type", "string"}, {"description", "high|medium|low"}}},
           {"details", {{"type", "string"}}}}},
         {"required", {"title", "due_date"}}}}},
      {{"name", "bulk_delete_vault"},
       {"description", "Delete multiple or all records in a vault scope (memories|preferences|documents|app_records|all). Requires confirmation unless confirmed=true or harness: mode."},
       {"parameters",
        {{"type", "object"},
         {"properties",
          {{"scope", {{"type", "string"}, {"description", "memories|preferences|documents|app_records|all"}}},
           {"app_id", {{"type", "string"}, {"description", "Optional app_id filter when scope is app_records"}}},
           {"confirmed", {{"type", "boolean"}}}}},
         {"required", {"scope"}}}}},
      {{"name", "web_search"},
       {"description", "Search the public web for live facts, documentation, news, or general knowledge not stored in the user's Brain."},
       {"parameters",
        {{"type", "object"},
         {"properties",
          {{"query", {{"type", "string"}, {"description", "Search query"}}}}},
         {"required", {"query"}}}}},
      {{"name", "fetch_url"},
       {"description", "Read and extract readable text from a public http/https URL."},
       {"parameters",
        {{"type", "object"},
         {"properties",
          {{"url", {{"type", "string"}, {"description", "Public http or https URL"}}}}},
         {"required", {"url"}}}}},
  });
}

}  // namespace aura::server2
