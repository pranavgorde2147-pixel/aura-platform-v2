#include <gtest/gtest.h>
#include <httplib.h>

#include <atomic>
#include <chrono>
#include <filesystem>
#include <thread>

#include "aura/config.hpp"
#include "aura/crypto.hpp"
#include "aura/http_client.hpp"
#include "server1/app.hpp"
#include "server2/app.hpp"
#include "server3/app.hpp"

namespace {

struct TestStack {
  std::filesystem::path data_root;
  aura::Config cfg;
  int mock_ai_port = 0;

  std::unique_ptr<httplib::Server> mock_ai_srv;
  std::thread mock_ai_thread;

  std::unique_ptr<aura::server3::Server3App> s3;
  std::thread s3_thread;

  std::unique_ptr<aura::server2::Server2App> s2;
  std::thread s2_thread;

  std::unique_ptr<aura::server1::Server1App> s1;
  std::thread s1_thread;

  std::atomic<bool> fail_mock_ai{false};

  void start() {
    mock_ai_srv = std::make_unique<httplib::Server>();
    mock_ai_srv->Post("/v1/chat/completions", [this](const httplib::Request& req, httplib::Response& res) {
      if (fail_mock_ai.load()) {
        res.status = 503;
        res.set_content(R"({"error":{"message":"Simulated external AI outage"}})", "application/json");
        return;
      }
      auto body = nlohmann::json::parse(req.body);
      const auto& msgs = body["messages"];
      const auto& last = msgs.back();
      std::string role = last.value("role", "");

      // If previous turn was a tool response, summarize completion
      if (role == "tool") {
        auto tool_res = nlohmann::json::parse(last.value("content", "{}"), nullptr, false);
        if (tool_res.value("confirmation_required", false)) {
          std::string msg = tool_res["data"]["pending_confirmation"].value("message", "Confirm delete?");
          nlohmann::json reply = {
              {"choices", {{{"message", {{"role", "assistant"}, {"content", msg}}}}}}};
          res.status = 200;
          res.set_content(reply.dump(), "application/json");
          return;
        }
        nlohmann::json reply = {
            {"choices", {{{"message", {{"role", "assistant"}, {"content", "Verified and completed in your Brain."}}}}}}};
        res.status = 200;
        res.set_content(reply.dump(), "application/json");
        return;
      }

      std::string user_text = last.value("content", "");
      if (user_text.find("Japan") != std::string::npos) {
        nlohmann::json args = {{"preference_key", "favourite_destination"},
                               {"preference_value", "Japan"},
                               {"category", "Travel"}};
        nlohmann::json fn = {{"name", "set_preference"}, {"arguments", args.dump()}};
        nlohmann::json tc = {{"id", "call_pref_1"}, {"type", "function"}, {"function", fn}};
        nlohmann::json reply = {
            {"choices", {{{"message", {{"role", "assistant"}, {"content", ""}, {"tool_calls", {tc}}}}}}}};
        res.status = 200;
        res.set_content(reply.dump(), "application/json");
        return;
      }

      if (user_text.find("Delete memory") != std::string::npos) {
        nlohmann::json args = {{"memory_id", 1}};
        nlohmann::json fn = {{"name", "delete_memory"}, {"arguments", args.dump()}};
        nlohmann::json tc = {{"id", "call_del_1"}, {"type", "function"}, {"function", fn}};
        nlohmann::json reply = {
            {"choices", {{{"message", {{"role", "assistant"}, {"content", ""}, {"tool_calls", {tc}}}}}}}};
        res.status = 200;
        res.set_content(reply.dump(), "application/json");
        return;
      }

      nlohmann::json reply = {
          {"choices", {{{"message", {{"role", "assistant"}, {"content", "Hello from external AI."}}}}}}};
      res.status = 200;
      res.set_content(reply.dump(), "application/json");
    });

    mock_ai_port = mock_ai_srv->bind_to_any_port("127.0.0.1");
    mock_ai_thread = std::thread([this]() { mock_ai_srv->listen_after_bind(); });

    s3 = std::make_unique<aura::server3::Server3App>(cfg);
    s3->setup_routes();
    cfg.server3_port = s3->http_server().bind_to_any_port("127.0.0.1");
    cfg.server3_url = "http://127.0.0.1:" + std::to_string(cfg.server3_port);
    s3_thread = std::thread([this]() { s3->http_server().listen_after_bind(); });

    s2 = std::make_unique<aura::server2::Server2App>(cfg);
    s2->setup_routes();
    cfg.server2_port = s2->http_server().bind_to_any_port("127.0.0.1");
    cfg.server2_url = "http://127.0.0.1:" + std::to_string(cfg.server2_port);
    s2_thread = std::thread([this]() { s2->http_server().listen_after_bind(); });

    s1 = std::make_unique<aura::server1::Server1App>(cfg);
    ASSERT_TRUE(s1->init());
    s1->setup_routes();
    cfg.server1_port = s1->http_server().bind_to_any_port("127.0.0.1");
    s1_thread = std::thread([this]() { s1->http_server().listen_after_bind(); });

    std::this_thread::sleep_for(std::chrono::milliseconds(120));
  }

  void stop() {
    if (s1) { s1->http_server().stop(); if (s1_thread.joinable()) s1_thread.join(); s1.reset(); }
    if (s2) { s2->http_server().stop(); if (s2_thread.joinable()) s2_thread.join(); s2.reset(); }
    if (s3) { s3->http_server().stop(); if (s3_thread.joinable()) s3_thread.join(); s3.reset(); }
    if (mock_ai_srv) { mock_ai_srv->stop(); if (mock_ai_thread.joinable()) mock_ai_thread.join(); mock_ai_srv.reset(); }
  }

  std::string base_url() const {
    return "http://127.0.0.1:" + std::to_string(cfg.server1_port);
  }
};

}  // namespace

TEST(AuraAcceptanceSuite, AllTenMandatoryAcceptanceTests) {
  auto root = std::filesystem::temp_directory_path() / ("aura_e2e_" + aura::crypto::random_hex(4));
  std::filesystem::create_directories(root / "brains");
  std::filesystem::create_directories(root / "platform");

  TestStack stack;
  stack.data_root = root;
  stack.cfg.env = "test";
  stack.cfg.data_root = root.string();
  stack.cfg.database_url = "sqlite://" + (root / "platform" / "platform.db").string();
  stack.cfg.jwt_secret = "test_jwt_secret_for_acceptance_suite_64bytes";
  stack.cfg.internal_service_token = "test_internal_token_for_acceptance_suite";
  stack.cfg.master_key = "test_master_key_32bytes_for_aesgcm!";
  stack.start();

  // TEST 1: Register User A -> Brain A & SQLite brain.db created
  auto reg_a = aura::HttpClient::post_json(
      stack.base_url() + "/api/auth/register",
      {{"email", "pranav@example.com"}, {"password", "pass1234"}, {"full_name", "Pranav"}});
  ASSERT_EQ(reg_a.status_code, 201) << reg_a.body;
  auto j_a = reg_a.json_or_empty()["data"];
  std::string token_a = j_a["token"];
  std::string brain_a = j_a["brain"]["brain_id"];
  EXPECT_TRUE(std::filesystem::exists(root / "brains" / brain_a / "brain.db"));

  // TEST 2: Register User B -> Brain B & SQLite brain.db created separately
  auto reg_b = aura::HttpClient::post_json(
      stack.base_url() + "/api/auth/register",
      {{"email", "rahul@example.com"}, {"password", "pass1234"}, {"full_name", "Rahul"}});
  ASSERT_EQ(reg_b.status_code, 201);
  auto j_b = reg_b.json_or_empty()["data"];
  std::string token_b = j_b["token"];
  std::string brain_b = j_b["brain"]["brain_id"];
  EXPECT_NE(brain_a, brain_b);
  EXPECT_TRUE(std::filesystem::exists(root / "brains" / brain_b / "brain.db"));

  std::map<std::string, std::string> auth_a = {{"Authorization", "Bearer " + token_a}};
  std::map<std::string, std::string> auth_b = {{"Authorization", "Bearer " + token_b}};

  // TEST 3: Insert different memories & preferences into both databases -> isolated
  auto m_a = aura::HttpClient::post_json(
      stack.base_url() + "/api/brain/memories",
      {{"title", "Old Goa Plan"}, {"content", "Visited Goa in 2024"}, {"category", "Travel"}},
      auth_a);
  ASSERT_EQ(m_a.status_code, 201);

  auto pref_init_a = aura::HttpClient::post_json(
      stack.base_url() + "/api/brain/preferences",
      {{"preference_key", "favourite_destination"}, {"preference_value", "Goa"}, {"category", "Travel"}},
      auth_a);
  ASSERT_EQ(pref_init_a.status_code, 200);

  auto m_b = aura::HttpClient::post_json(
      stack.base_url() + "/api/brain/memories",
      {{"title", "Rahul Finance"}, {"content", "Rahul savings goal 2026"}, {"category", "Finance"}},
      auth_b);
  ASSERT_EQ(m_b.status_code, 201);

  auto list_a = aura::HttpClient::get(stack.base_url() + "/api/brain/memories", auth_a);
  auto list_b = aura::HttpClient::get(stack.base_url() + "/api/brain/memories", auth_b);
  ASSERT_EQ(list_a.json_or_empty()["data"]["memories"].size(), 1U);
  ASSERT_EQ(list_b.json_or_empty()["data"]["memories"].size(), 1U);
  EXPECT_EQ(list_a.json_or_empty()["data"]["memories"][0]["title"], "Old Goa Plan");
  EXPECT_EQ(list_b.json_or_empty()["data"]["memories"][0]["title"], "Rahul Finance");

  // TEST 10 (early check): Chat before AI key configured MUST fail properly
  auto no_key_chat = aura::HttpClient::post_json(
      stack.base_url() + "/api/brain/chat", {{"message", "Hello"}}, auth_a);
  EXPECT_EQ(no_key_chat.status_code, 400);
  EXPECT_FALSE(no_key_chat.json_or_empty().value("ok", true));

  // Configure encrypted external AI provider pointing to test external OpenAI mock
  auto save_cfg = aura::HttpClient::request(
      "PUT",
      stack.base_url() + "/api/settings/ai-provider",
      nlohmann::json{{"provider", "openai"},
                     {"model", "gpt-4o-mini"},
                     {"base_url", "http://127.0.0.1:" + std::to_string(stack.mock_ai_port) + "/v1"},
                     {"api_key", "sk-test-external-key"}}
          .dump(),
      {{"Authorization", "Bearer " + token_a}, {"Content-Type", "application/json"}});
  ASSERT_EQ(save_cfg.status_code, 200);

  // TEST 4: Ask AI to modify User A's preference -> real SQLite record changes
  auto ai_mod = aura::HttpClient::post_json(
      stack.base_url() + "/api/brain/chat",
      {{"message", "Change my favourite destination from Goa to Japan"}},
      auth_a);
  ASSERT_EQ(ai_mod.status_code, 200) << ai_mod.body;
  auto prefs_a = aura::HttpClient::get(stack.base_url() + "/api/brain/preferences", auth_a);
  ASSERT_EQ(prefs_a.json_or_empty()["data"]["preferences"].size(), 1U);
  EXPECT_EQ(prefs_a.json_or_empty()["data"]["preferences"][0]["preference_value"], "Japan");

  // TEST 5: Check User B's database -> zero changes
  auto prefs_b = aura::HttpClient::get(stack.base_url() + "/api/brain/preferences", auth_b);
  EXPECT_EQ(prefs_b.json_or_empty()["data"]["preferences"].size(), 0U);

  // TEST 6: Ask AI to delete memory -> verify confirmation required, then confirm & verify deletion + audit
  auto ai_del = aura::HttpClient::post_json(
      stack.base_url() + "/api/brain/chat", {{"message", "Delete memory 1"}}, auth_a);
  ASSERT_EQ(ai_del.status_code, 200) << ai_del.body;
  std::string confirm_tok = ai_del.json_or_empty()["data"]["pending_confirmation"].value("confirmation_token", "");
  ASSERT_FALSE(confirm_tok.empty());

  // Before confirming, memory must still exist!
  auto still_there = aura::HttpClient::get(stack.base_url() + "/api/brain/memories", auth_a);
  EXPECT_EQ(still_there.json_or_empty()["data"]["memories"].size(), 1U);

  auto confirmed = aura::HttpClient::post_json(
      stack.base_url() + "/api/brain/chat/confirm", {{"confirmation_token", confirm_tok}}, auth_a);
  ASSERT_EQ(confirmed.status_code, 200) << confirmed.body;

  auto after_del = aura::HttpClient::get(stack.base_url() + "/api/brain/memories", auth_a);
  EXPECT_EQ(after_del.json_or_empty()["data"]["memories"].size(), 0U);

  // TEST 8: Attempt unauthorized cross-user access -> denied
  auto cross_insp = aura::HttpClient::get(
      stack.base_url() + "/api/inspector/brains/" + brain_b + "/tables", auth_a);
  EXPECT_EQ(cross_insp.status_code, 403);
  auto non_admin_list = aura::HttpClient::get(stack.base_url() + "/api/inspector/brains", auth_a);
  EXPECT_EQ(non_admin_list.status_code, 403);

  // TEST 9: Database Inspector shows real schemas, records & executed SQL operations
  auto my_tables = aura::HttpClient::get(stack.base_url() + "/api/inspector/my-brain/tables", auth_a);
  ASSERT_EQ(my_tables.status_code, 200);
  EXPECT_GE(my_tables.json_or_empty()["data"]["tables"].size(), 14U);

  auto my_act = aura::HttpClient::get(stack.base_url() + "/api/inspector/my-brain/activity", auth_a);
  ASSERT_EQ(my_act.status_code, 200);
  EXPECT_GE(my_act.json_or_empty()["data"]["ai_operations"].size(), 3U);
  EXPECT_GE(my_act.json_or_empty()["data"]["audit_logs"].size(), 3U);

  // TEST 10 (external provider outage): External AI error must NOT report success
  stack.fail_mock_ai.store(true);
  auto fail_chat = aura::HttpClient::post_json(
      stack.base_url() + "/api/brain/chat", {{"message", "Will this fail?"}}, auth_a);
  EXPECT_EQ(fail_chat.status_code, 502);
  EXPECT_FALSE(fail_chat.json_or_empty().value("ok", true));

  // TEST 7: Restart all servers -> Brain databases and records persist
  stack.stop();
  stack.fail_mock_ai.store(false);
  stack.start();

  auto relogin_a = aura::HttpClient::post_json(
      stack.base_url() + "/api/auth/login",
      {{"email", "pranav@example.com"}, {"password", "pass1234"}});
  ASSERT_EQ(relogin_a.status_code, 200);
  std::string new_token_a = relogin_a.json_or_empty()["data"]["token"];
  auto persisted_prefs = aura::HttpClient::get(
      stack.base_url() + "/api/brain/preferences", {{"Authorization", "Bearer " + new_token_a}});
  ASSERT_EQ(persisted_prefs.status_code, 200);
  ASSERT_EQ(persisted_prefs.json_or_empty()["data"]["preferences"].size(), 1U);
  EXPECT_EQ(persisted_prefs.json_or_empty()["data"]["preferences"][0]["preference_value"], "Japan");

  stack.stop();
  std::error_code ec;
  std::filesystem::remove_all(root, ec);
}
