#include "server3/inspector.hpp"

#include <filesystem>

#include "aura/validator.hpp"

namespace aura::server3 {

namespace {
std::uint64_t dir_size_bytes(const std::filesystem::path& p) {
  std::uint64_t total = 0;
  std::error_code ec;
  if (!std::filesystem::exists(p, ec)) return 0;
  for (const auto& entry : std::filesystem::recursive_directory_iterator(p, ec)) {
    if (entry.is_regular_file(ec)) total += entry.file_size(ec);
  }
  return total;
}
}  // namespace

DatabaseInspector::DatabaseInspector(BrainManager& manager) : manager_(manager) {}

OpOutcome DatabaseInspector::authorize_and_open(const std::string& brain_id,
                                                  const std::string& user_id,
                                                  bool is_admin,
                                                  BrainDb& db) {
  OpOutcome out;
  if (!validator::is_valid_brain_id(brain_id)) {
    out.http_status = 400;
    out.error_code = "INVALID_BRAIN_ID";
    out.error_message = "Invalid brain_id";
    return out;
  }
  auto db_path = manager_.brain_db_path(brain_id);
  if (!std::filesystem::exists(db_path)) {
    out.http_status = 404;
    out.error_code = "BRAIN_NOT_FOUND";
    out.error_message = "Brain database does not exist";
    return out;
  }
  if (!db.open(false)) {
    out.http_status = 500;
    out.error_code = "DB_OPEN_FAILED";
    out.error_message = "Failed to open brain database";
    return out;
  }
  if (!is_admin) {
    auto prof = db.query("SELECT owner_user_id FROM brain_profile WHERE brain_id = ? LIMIT 1;", {brain_id});
    if (!prof.ok || prof.rows.empty() || prof.rows[0].value("owner_user_id", "") != user_id) {
      out.http_status = 403;
      out.error_code = "FORBIDDEN_INSPECTOR_ACCESS";
      out.error_message = "Access denied: you can only inspect your own Brain database";
      return out;
    }
  }
  out.ok = true;
  return out;
}

OpOutcome DatabaseInspector::list_all_brains() {
  OpOutcome out;
  nlohmann::json list = nlohmann::json::array();
  std::filesystem::path brains_root = manager_.data_root() / "brains";
  std::error_code ec;
  if (std::filesystem::exists(brains_root, ec)) {
    for (const auto& entry : std::filesystem::directory_iterator(brains_root, ec)) {
      if (!entry.is_directory(ec)) continue;
      std::string brain_id = entry.path().filename().string();
      if (!validator::is_valid_brain_id(brain_id)) continue;

      std::lock_guard<std::mutex> lock(manager_.mutex_for_brain(brain_id));
      auto db_file = entry.path() / "brain.db";
      std::uint64_t db_bytes = std::filesystem::exists(db_file, ec) ? std::filesystem::file_size(db_file, ec) : 0;
      std::uint64_t storage_bytes = dir_size_bytes(entry.path());

      nlohmann::json item = {
          {"brain_id", brain_id},
          {"directory", entry.path().string()},
          {"db_path", db_file.string()},
          {"db_size_bytes", db_bytes},
          {"storage_used_bytes", storage_bytes},
          {"status", std::filesystem::exists(db_file, ec) ? "ready" : "corrupt"},
      };

      BrainDb db(db_file.string());
      if (db.open(false)) {
        auto prof = db.query("SELECT owner_user_id, ai_identity, display_name, created_at FROM brain_profile LIMIT 1;");
        if (prof.ok && !prof.rows.empty()) item["profile"] = prof.rows[0];
        auto mcnt = db.query("SELECT COUNT(*) AS cnt FROM memories WHERE is_deleted = 0;");
        if (mcnt.ok && !mcnt.rows.empty()) item["memory_count"] = mcnt.rows[0]["cnt"];
      }
      list.push_back(std::move(item));
    }
  }
  out.ok = true;
  out.data = {{"brains", list}};
  return out;
}

OpOutcome DatabaseInspector::list_tables(const std::string& brain_id,
                                         const std::string& user_id,
                                         bool is_admin) {
  std::lock_guard<std::mutex> lock(manager_.mutex_for_brain(brain_id));
  BrainDb db(manager_.brain_db_path(brain_id).string());
  auto auth = authorize_and_open(brain_id, user_id, is_admin, db);
  if (!auth.ok) return auth;

  auto tables_res = db.query(
      "SELECT name FROM sqlite_master WHERE type = 'table' AND name NOT LIKE 'sqlite_%' ORDER BY name ASC;");
  if (!tables_res.ok) {
    auth.ok = false;
    auth.http_status = 500;
    auth.error_code = "INSPECTOR_QUERY_FAILED";
    auth.error_message = tables_res.error;
    return auth;
  }

  nlohmann::json tables = nlohmann::json::array();
  for (const auto& t : tables_res.rows) {
    std::string tname = t.value("name", "");
    if (!validator::is_valid_identifier(tname)) continue;

    auto cols_res = db.query("PRAGMA table_info(\"" + tname + "\");");
    auto fk_res = db.query("PRAGMA foreign_key_list(\"" + tname + "\");");
    auto cnt_res = db.query("SELECT COUNT(*) AS cnt FROM \"" + tname + "\";");

    long long row_count = (!cnt_res.rows.empty()) ? cnt_res.rows[0]["cnt"].get<long long>() : 0;
    tables.push_back({
        {"name", tname},
        {"row_count", row_count},
        {"columns", cols_res.rows},
        {"foreign_keys", fk_res.rows},
    });
  }

  OpOutcome out;
  out.ok = true;
  out.data = {{"brain_id", brain_id}, {"tables", tables}};
  return out;
}

OpOutcome DatabaseInspector::get_table_rows(const std::string& brain_id,
                                            const std::string& user_id,
                                            bool is_admin,
                                            const std::string& table_name,
                                            int limit,
                                            int offset) {
  if (!validator::is_valid_identifier(table_name)) {
    OpOutcome out;
    out.http_status = 400;
    out.error_code = "INVALID_TABLE_NAME";
    out.error_message = "Invalid table name";
    return out;
  }

  std::lock_guard<std::mutex> lock(manager_.mutex_for_brain(brain_id));
  BrainDb db(manager_.brain_db_path(brain_id).string());
  auto auth = authorize_and_open(brain_id, user_id, is_admin, db);
  if (!auth.ok) return auth;

  auto exists = db.query(
      "SELECT name FROM sqlite_master WHERE type = 'table' AND name = ? LIMIT 1;", {table_name});
  if (!exists.ok || exists.rows.empty()) {
    OpOutcome out;
    out.http_status = 404;
    out.error_code = "TABLE_NOT_FOUND";
    out.error_message = "Table does not exist in this Brain database";
    return out;
  }

  int safe_limit = std::max(1, std::min(limit, 250));
  int safe_offset = std::max(0, offset);

  auto cols_res = db.query("PRAGMA table_info(\"" + table_name + "\");");
  auto fk_res = db.query("PRAGMA foreign_key_list(\"" + table_name + "\");");
  auto cnt_res = db.query("SELECT COUNT(*) AS cnt FROM \"" + table_name + "\";");
  auto rows_res = db.query("SELECT * FROM \"" + table_name + "\" LIMIT ? OFFSET ?;",
                           {safe_limit, safe_offset});

  OpOutcome out;
  out.ok = true;
  out.data = {
      {"brain_id", brain_id},
      {"table", table_name},
      {"columns", cols_res.rows},
      {"foreign_keys", fk_res.rows},
      {"total_rows", (!cnt_res.rows.empty()) ? cnt_res.rows[0]["cnt"].get<long long>() : 0},
      {"rows", rows_res.rows},
  };
  return out;
}

OpOutcome DatabaseInspector::get_activity(const std::string& brain_id,
                                          const std::string& user_id,
                                          bool is_admin,
                                          int limit) {
  std::lock_guard<std::mutex> lock(manager_.mutex_for_brain(brain_id));
  BrainDb db(manager_.brain_db_path(brain_id).string());
  auto auth = authorize_and_open(brain_id, user_id, is_admin, db);
  if (!auth.ok) return auth;

  int safe_limit = std::max(1, std::min(limit, 200));
  auto ops = db.query("SELECT * FROM ai_operations ORDER BY id DESC LIMIT ?;", {safe_limit});
  auto audits = db.query("SELECT * FROM audit_logs ORDER BY id DESC LIMIT ?;", {safe_limit});

  OpOutcome out;
  out.ok = true;
  out.data = {
      {"brain_id", brain_id},
      {"ai_operations", ops.rows},
      {"audit_logs", audits.rows},
  };
  return out;
}

}  // namespace aura::server3
