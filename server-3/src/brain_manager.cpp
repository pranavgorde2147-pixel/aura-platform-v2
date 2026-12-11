#include "server3/brain_manager.hpp"

#include <algorithm>
#include <chrono>
#include <cmath>
#include <fstream>
#include <sstream>

#include "aura/crypto.hpp"
#include "aura/logger.hpp"
#include "aura/validator.hpp"

namespace aura::server3 {

namespace {
const char* kBrainInitSql = R"SQL(
PRAGMA foreign_keys = ON;

CREATE TABLE IF NOT EXISTS brain_profile (
  brain_id TEXT PRIMARY KEY,
  owner_user_id TEXT NOT NULL,
  ai_identity TEXT NOT NULL,
  display_name TEXT NOT NULL,
  schema_version INTEGER NOT NULL DEFAULT 1,
  created_at TEXT NOT NULL DEFAULT (strftime('%Y-%m-%dT%H:%M:%SZ', 'now')),
  updated_at TEXT NOT NULL DEFAULT (strftime('%Y-%m-%dT%H:%M:%SZ', 'now'))
);

CREATE TABLE IF NOT EXISTS memory_categories (
  id INTEGER PRIMARY KEY AUTOINCREMENT,
  name TEXT NOT NULL UNIQUE,
  description TEXT NOT NULL DEFAULT '',
  parent_id INTEGER NULL REFERENCES memory_categories(id) ON DELETE SET NULL,
  created_at TEXT NOT NULL DEFAULT (strftime('%Y-%m-%dT%H:%M:%SZ', 'now'))
);

CREATE TABLE IF NOT EXISTS memories (
  id INTEGER PRIMARY KEY AUTOINCREMENT,
  category_id INTEGER NOT NULL REFERENCES memory_categories(id) ON DELETE RESTRICT,
  memory_type TEXT NOT NULL CHECK (memory_type IN ('short_term', 'long_term', 'episodic', 'semantic', 'structured')),
  title TEXT NOT NULL,
  content TEXT NOT NULL,
  source_app TEXT NOT NULL DEFAULT 'aura_home',
  confidence_status TEXT NOT NULL DEFAULT 'confirmed' CHECK (confidence_status IN ('confirmed', 'inferred')),
  importance INTEGER NOT NULL DEFAULT 5 CHECK (importance BETWEEN 1 AND 10),
  tags_json TEXT NOT NULL DEFAULT '[]',
  version INTEGER NOT NULL DEFAULT 1,
  is_deleted INTEGER NOT NULL DEFAULT 0,
  created_at TEXT NOT NULL DEFAULT (strftime('%Y-%m-%dT%H:%M:%SZ', 'now')),
  updated_at TEXT NOT NULL DEFAULT (strftime('%Y-%m-%dT%H:%M:%SZ', 'now'))
);

CREATE INDEX IF NOT EXISTS idx_memories_category ON memories(category_id);
CREATE INDEX IF NOT EXISTS idx_memories_type ON memories(memory_type);
CREATE INDEX IF NOT EXISTS idx_memories_app ON memories(source_app);
CREATE INDEX IF NOT EXISTS idx_memories_active ON memories(is_deleted, updated_at);

CREATE TABLE IF NOT EXISTS memory_relationships (
  id INTEGER PRIMARY KEY AUTOINCREMENT,
  source_memory_id INTEGER NOT NULL REFERENCES memories(id) ON DELETE CASCADE,
  target_memory_id INTEGER NOT NULL REFERENCES memories(id) ON DELETE CASCADE,
  relation_type TEXT NOT NULL,
  source_app TEXT NOT NULL DEFAULT 'aura_brain',
  created_at TEXT NOT NULL DEFAULT (strftime('%Y-%m-%dT%H:%M:%SZ', 'now')),
  UNIQUE(source_memory_id, target_memory_id, relation_type)
);

CREATE TABLE IF NOT EXISTS personal_preferences (
  id INTEGER PRIMARY KEY AUTOINCREMENT,
  preference_key TEXT NOT NULL UNIQUE,
  preference_value TEXT NOT NULL,
  category TEXT NOT NULL DEFAULT 'General',
  confidence_status TEXT NOT NULL DEFAULT 'confirmed' CHECK (confidence_status IN ('confirmed', 'inferred')),
  source_app TEXT NOT NULL DEFAULT 'aura_brain',
  version INTEGER NOT NULL DEFAULT 1,
  created_at TEXT NOT NULL DEFAULT (strftime('%Y-%m-%dT%H:%M:%SZ', 'now')),
  updated_at TEXT NOT NULL DEFAULT (strftime('%Y-%m-%dT%H:%M:%SZ', 'now'))
);

CREATE INDEX IF NOT EXISTS idx_preferences_key ON personal_preferences(preference_key);

CREATE TABLE IF NOT EXISTS documents (
  id INTEGER PRIMARY KEY AUTOINCREMENT,
  category_id INTEGER NOT NULL REFERENCES memory_categories(id) ON DELETE RESTRICT,
  filename TEXT NOT NULL,
  original_name TEXT NOT NULL,
  media_type TEXT NOT NULL CHECK (media_type IN ('documents', 'images', 'audio', 'video', 'uploads')),
  mime_type TEXT NOT NULL DEFAULT 'application/octet-stream',
  size_bytes INTEGER NOT NULL DEFAULT 0,
  sha256 TEXT NOT NULL,
  storage_rel_path TEXT NOT NULL UNIQUE,
  source_app TEXT NOT NULL DEFAULT 'aura_vault',
  version INTEGER NOT NULL DEFAULT 1,
  is_deleted INTEGER NOT NULL DEFAULT 0,
  created_at TEXT NOT NULL DEFAULT (strftime('%Y-%m-%dT%H:%M:%SZ', 'now')),
  updated_at TEXT NOT NULL DEFAULT (strftime('%Y-%m-%dT%H:%M:%SZ', 'now'))
);

CREATE INDEX IF NOT EXISTS idx_documents_category ON documents(category_id);
CREATE INDEX IF NOT EXISTS idx_documents_media ON documents(media_type);

CREATE TABLE IF NOT EXISTS document_metadata (
  id INTEGER PRIMARY KEY AUTOINCREMENT,
  document_id INTEGER NOT NULL REFERENCES documents(id) ON DELETE CASCADE,
  meta_key TEXT NOT NULL,
  meta_value TEXT NOT NULL,
  UNIQUE(document_id, meta_key)
);

CREATE TABLE IF NOT EXISTS timeline_events (
  id INTEGER PRIMARY KEY AUTOINCREMENT,
  event_time TEXT NOT NULL DEFAULT (strftime('%Y-%m-%dT%H:%M:%SZ', 'now')),
  title TEXT NOT NULL,
  description TEXT NOT NULL DEFAULT '',
  source_app TEXT NOT NULL DEFAULT 'aura_brain',
  related_memory_id INTEGER NULL REFERENCES memories(id) ON DELETE SET NULL,
  related_document_id INTEGER NULL REFERENCES documents(id) ON DELETE SET NULL,
  created_at TEXT NOT NULL DEFAULT (strftime('%Y-%m-%dT%H:%M:%SZ', 'now'))
);

CREATE INDEX IF NOT EXISTS idx_timeline_time ON timeline_events(event_time DESC);

CREATE TABLE IF NOT EXISTS conversations (
  id INTEGER PRIMARY KEY AUTOINCREMENT,
  title TEXT NOT NULL DEFAULT 'New Conversation',
  source_app TEXT NOT NULL DEFAULT 'aura_home',
  created_at TEXT NOT NULL DEFAULT (strftime('%Y-%m-%dT%H:%M:%SZ', 'now')),
  updated_at TEXT NOT NULL DEFAULT (strftime('%Y-%m-%dT%H:%M:%SZ', 'now'))
);

CREATE TABLE IF NOT EXISTS conversation_messages (
  id INTEGER PRIMARY KEY AUTOINCREMENT,
  conversation_id INTEGER NOT NULL REFERENCES conversations(id) ON DELETE CASCADE,
  role TEXT NOT NULL CHECK (role IN ('user', 'assistant', 'tool')),
  content TEXT NOT NULL,
  tool_calls_json TEXT NOT NULL DEFAULT '[]',
  created_at TEXT NOT NULL DEFAULT (strftime('%Y-%m-%dT%H:%M:%SZ', 'now'))
);

CREATE INDEX IF NOT EXISTS idx_conv_messages ON conversation_messages(conversation_id, id);

CREATE TABLE IF NOT EXISTS application_records (
  id INTEGER PRIMARY KEY AUTOINCREMENT,
  app_id TEXT NOT NULL,
  record_type TEXT NOT NULL,
  title TEXT NOT NULL,
  payload_json TEXT NOT NULL DEFAULT '{}',
  linked_memory_id INTEGER NULL REFERENCES memories(id) ON DELETE SET NULL,
  is_deleted INTEGER NOT NULL DEFAULT 0,
  created_at TEXT NOT NULL DEFAULT (strftime('%Y-%m-%dT%H:%M:%SZ', 'now')),
  updated_at TEXT NOT NULL DEFAULT (strftime('%Y-%m-%dT%H:%M:%SZ', 'now'))
);

CREATE INDEX IF NOT EXISTS idx_app_records_app ON application_records(app_id, is_deleted);

CREATE TABLE IF NOT EXISTS ai_operations (
  id INTEGER PRIMARY KEY AUTOINCREMENT,
  conversation_id INTEGER NULL REFERENCES conversations(id) ON DELETE SET NULL,
  user_request TEXT NOT NULL,
  tool_name TEXT NOT NULL,
  operation_type TEXT NOT NULL CHECK (operation_type IN ('INSERT', 'SELECT', 'UPDATE', 'DELETE')),
  target_table TEXT NOT NULL,
  target_record_id TEXT NOT NULL DEFAULT '',
  executed_sql TEXT NOT NULL,
  affected_rows INTEGER NOT NULL DEFAULT 0,
  before_snapshot_json TEXT NOT NULL DEFAULT '{}',
  after_snapshot_json TEXT NOT NULL DEFAULT '{}',
  verification_status TEXT NOT NULL DEFAULT 'pending' CHECK (verification_status IN ('verified', 'failed', 'pending')),
  verification_detail TEXT NOT NULL DEFAULT '',
  status TEXT NOT NULL CHECK (status IN ('success', 'failed', 'confirmation_required')),
  created_at TEXT NOT NULL DEFAULT (strftime('%Y-%m-%dT%H:%M:%SZ', 'now'))
);

CREATE TABLE IF NOT EXISTS vault_versions (
  id INTEGER PRIMARY KEY AUTOINCREMENT,
  target_table TEXT NOT NULL,
  target_record_id INTEGER NOT NULL,
  version_number INTEGER NOT NULL,
  snapshot_json TEXT NOT NULL,
  changed_by TEXT NOT NULL,
  created_at TEXT NOT NULL DEFAULT (strftime('%Y-%m-%dT%H:%M:%SZ', 'now'))
);

CREATE INDEX IF NOT EXISTS idx_vault_versions_target ON vault_versions(target_table, target_record_id, version_number DESC);

CREATE TABLE IF NOT EXISTS audit_logs (
  id INTEGER PRIMARY KEY AUTOINCREMENT,
  user_id TEXT NOT NULL,
  brain_id TEXT NOT NULL,
  ai_operation_id INTEGER NULL REFERENCES ai_operations(id) ON DELETE SET NULL,
  operation_type TEXT NOT NULL,
  target_table TEXT NOT NULL,
  target_record_id TEXT NOT NULL DEFAULT '',
  before_snapshot_json TEXT NOT NULL DEFAULT '{}',
  after_snapshot_json TEXT NOT NULL DEFAULT '{}',
  actor TEXT NOT NULL,
  status TEXT NOT NULL,
  created_at TEXT NOT NULL DEFAULT (strftime('%Y-%m-%dT%H:%M:%SZ', 'now'))
);

CREATE INDEX IF NOT EXISTS idx_audit_logs_created ON audit_logs(id DESC);
)SQL";

OpOutcome make_fail(int status, const std::string& code, const std::string& msg) {
  OpOutcome out;
  out.ok = false;
  out.http_status = status;
  out.error_code = code;
  out.error_message = msg;
  return out;
}

OpOutcome make_success(const nlohmann::json& data = nlohmann::json::object(), int status = 200) {
  OpOutcome out;
  out.ok = true;
  out.http_status = status;
  out.data = data;
  return out;
}
}  // namespace

BrainManager::BrainManager(std::filesystem::path data_root, std::uint64_t max_brain_storage_bytes)
    : data_root_(std::move(data_root)), max_brain_storage_bytes_(max_brain_storage_bytes) {
  std::error_code ec;
  std::filesystem::create_directories(data_root_ / "brains", ec);
}

std::filesystem::path BrainManager::brain_dir(const std::string& brain_id) const {
  return data_root_ / "brains" / brain_id;
}

std::filesystem::path BrainManager::brain_db_path(const std::string& brain_id) const {
  return brain_dir(brain_id) / "brain.db";
}

std::mutex& BrainManager::mutex_for_brain(const std::string& brain_id) {
  std::lock_guard<std::mutex> lock(map_mutex_);
  auto it = brain_mutexes_.find(brain_id);
  if (it == brain_mutexes_.end()) {
    auto inserted = brain_mutexes_.emplace(brain_id, std::make_unique<std::mutex>());
    return *inserted.first->second;
  }
  return *it->second;
}

std::uint64_t BrainManager::calculate_storage_bytes(const std::filesystem::path& dir) const {
  std::uint64_t total = 0;
  std::error_code ec;
  if (!std::filesystem::exists(dir, ec)) return 0;
  for (const auto& entry : std::filesystem::recursive_directory_iterator(dir, ec)) {
    if (entry.is_regular_file(ec)) {
      total += entry.file_size(ec);
    }
  }
  return total;
}

OpOutcome BrainManager::open_verified_brain(const std::string& brain_id,
                                            const std::string& user_id,
                                            BrainDb& db,
                                            bool require_owner_match) {
  if (!validator::is_valid_brain_id(brain_id)) {
    return make_fail(400, "INVALID_BRAIN_ID", "Invalid brain_id format");
  }
  auto db_file = brain_db_path(brain_id);
  if (!std::filesystem::exists(db_file)) {
    return make_fail(404, "BRAIN_NOT_FOUND", "Brain database not found");
  }
  if (!db.open(false)) {
    return make_fail(500, "BRAIN_DB_OPEN_FAILED", "Failed to open brain database");
  }
  if (require_owner_match) {
    auto res = db.query("SELECT owner_user_id FROM brain_profile WHERE brain_id = ? LIMIT 1;",
                        {brain_id});
    if (!res.ok || res.rows.empty()) {
      return make_fail(403, "BRAIN_OWNERSHIP_INVALID", "Brain profile missing or invalid");
    }
    std::string owner = res.rows[0].value("owner_user_id", "");
    if (owner != user_id) {
      Logger::warn("Cross-user brain access blocked",
                   {{"brain_id", brain_id}, {"caller_user_id", user_id}, {"owner_user_id", owner}});
      return make_fail(403, "FORBIDDEN_BRAIN_ACCESS", "You do not own this Brain");
    }
  }
  return make_success();
}

long long BrainManager::resolve_or_create_category(BrainDb& db, const std::string& category_name) {
  std::string cat = category_name.empty() ? "General" : category_name;
  auto q = db.query("SELECT id FROM memory_categories WHERE lower(name) = lower(?) LIMIT 1;", {cat});
  if (q.ok && !q.rows.empty()) {
    return q.rows[0]["id"].get<long long>();
  }
  auto ins = db.execute("INSERT INTO memory_categories(name, description) VALUES (?, ?);",
                        {cat, "Category " + cat});
  if (ins.ok) return ins.last_insert_rowid;
  auto fallback = db.query("SELECT id FROM memory_categories ORDER BY id ASC LIMIT 1;");
  return (fallback.ok && !fallback.rows.empty()) ? fallback.rows[0]["id"].get<long long>() : 1;
}

long long BrainManager::insert_ai_op_and_audit(BrainDb& db,
                                               const std::string& user_id,
                                               const std::string& brain_id,
                                               const std::string& user_request,
                                               const std::string& tool_name,
                                               const std::string& op_type,
                                               const std::string& target_table,
                                               const std::string& target_record_id,
                                               const std::string& executed_sql,
                                               int affected_rows,
                                               const nlohmann::json& before_snap,
                                               const nlohmann::json& after_snap,
                                               const std::string& verification_status,
                                               const std::string& verification_detail,
                                               const std::string& status,
                                               const std::string& actor) {
  long long ai_op_id = 0;
  if (!user_request.empty() || actor == "ai_runtime") {
    auto r = db.execute(
        "INSERT INTO ai_operations(user_request, tool_name, operation_type, target_table, "
        "target_record_id, executed_sql, affected_rows, before_snapshot_json, after_snapshot_json, "
        "verification_status, verification_detail, status) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?);",
        {user_request.empty() ? tool_name : user_request,
         tool_name,
         op_type,
         target_table,
         target_record_id,
         executed_sql,
         affected_rows,
         before_snap.dump(),
         after_snap.dump(),
         verification_status,
         verification_detail,
         status});
    if (r.ok) ai_op_id = r.last_insert_rowid;
  }

  nlohmann::json ai_op_param = ai_op_id > 0 ? nlohmann::json(ai_op_id) : nlohmann::json(nullptr);
  db.execute(
      "INSERT INTO audit_logs(user_id, brain_id, ai_operation_id, operation_type, target_table, "
      "target_record_id, before_snapshot_json, after_snapshot_json, actor, status) "
      "VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?);",
      {user_id,
       brain_id,
       ai_op_param,
       op_type,
       target_table,
       target_record_id,
       before_snap.dump(),
       after_snap.dump(),
       actor,
       status});

  return ai_op_id;
}

void BrainManager::insert_version_snapshot(BrainDb& db,
                                           const std::string& target_table,
                                           long long record_id,
                                           int version_num,
                                           const nlohmann::json& snapshot,
                                           const std::string& changed_by) {
  db.execute(
      "INSERT INTO vault_versions(target_table, target_record_id, version_number, snapshot_json, changed_by) "
      "VALUES (?, ?, ?, ?, ?);",
      {target_table, record_id, version_num, snapshot.dump(), changed_by});
}

OpOutcome BrainManager::provision_brain(const std::string& brain_id,
                                        const std::string& user_id,
                                        const std::string& ai_identity,
                                        const std::string& display_name) {
  if (!validator::is_valid_brain_id(brain_id)) {
    return make_fail(400, "INVALID_BRAIN_ID", "Invalid brain_id format");
  }
  if (user_id.empty() || ai_identity.empty()) {
    return make_fail(400, "INVALID_PROVISION_ARGS", "user_id and ai_identity are required");
  }

  std::lock_guard<std::mutex> lock(mutex_for_brain(brain_id));
  auto dir = brain_dir(brain_id);
  if (std::filesystem::exists(dir)) {
    return make_fail(409, "BRAIN_ALREADY_EXISTS", "Brain directory already exists");
  }

  auto cleanup_partial = [&]() {
    std::error_code ec;
    std::filesystem::remove_all(dir, ec);
  };

  try {
    std::filesystem::create_directories(dir / "storage" / "documents");
    std::filesystem::create_directories(dir / "storage" / "images");
    std::filesystem::create_directories(dir / "storage" / "audio");
    std::filesystem::create_directories(dir / "storage" / "video");
    std::filesystem::create_directories(dir / "storage" / "uploads");
    std::filesystem::create_directories(dir / "memories");
    std::filesystem::create_directories(dir / "exports");
    std::filesystem::create_directories(dir / "backups");
    std::filesystem::create_directories(dir / "audit_logs");
  } catch (const std::exception& ex) {
    cleanup_partial();
    return make_fail(500, "DIRECTORY_PROVISION_FAILED", ex.what());
  }

  BrainDb db(brain_db_path(brain_id).string());
  if (!db.open(true)) {
    cleanup_partial();
    return make_fail(500, "SQLITE_OPEN_FAILED", "Could not create brain.db");
  }

  std::string err;
  if (!db.exec_script(kBrainInitSql, &err)) {
    db.close();
    cleanup_partial();
    return make_fail(500, "SCHEMA_INIT_FAILED", err);
  }

  bool tx_ok = db.with_transaction([&](std::string& tx_err) {
    auto r1 = db.execute(
        "INSERT INTO brain_profile(brain_id, owner_user_id, ai_identity, display_name) VALUES (?, ?, ?, ?);",
        {brain_id, user_id, ai_identity, display_name});
    if (!r1.ok) {
      tx_err = r1.error;
      return false;
    }

    const std::vector<std::pair<std::string, std::string>> default_cats = {
        {"General", "Default personal memories"},
        {"Health", "Health records, fitness, nutrition, medical notes"},
        {"Diary", "Daily reflections, experiences and voice transcripts"},
        {"Travel", "Travel plans, itineraries and destinations"},
        {"Meetings", "Meeting summaries, decisions and action items"},
        {"Tasks", "Tasks, reminders and schedules"},
        {"Finance", "Financial records, budgets and expenses"},
        {"Knowledge", "Notes, documents and research"},
        {"Calendar", "Events and appointments"},
    };
    for (const auto& [name, desc] : default_cats) {
      auto rc = db.execute("INSERT INTO memory_categories(name, description) VALUES (?, ?);", {name, desc});
      if (!rc.ok) {
        tx_err = rc.error;
        return false;
      }
    }

    auto rt = db.execute(
        "INSERT INTO timeline_events(title, description, source_app) VALUES (?, ?, ?);",
        {"Personal Brain Provisioned",
         "Initialized isolated SQLite vault and private storage namespace for " + display_name,
         "aura_core"});
    if (!rt.ok) {
      tx_err = rt.error;
      return false;
    }

    insert_ai_op_and_audit(db,
                           user_id,
                           brain_id,
                           "Automatic Brain Provisioning",
                           "provision_brain",
                           "INSERT",
                           "brain_profile",
                           brain_id,
                           "INSERT INTO brain_profile(brain_id, owner_user_id, ai_identity, display_name) VALUES (?, ?, ?, ?)",
                           1,
                           nlohmann::json::object(),
                           {{"brain_id", brain_id}, {"owner_user_id", user_id}, {"display_name", display_name}},
                           "verified",
                           "Brain schema initialized and profile verified",
                           "success",
                           "system");
    return true;
  }, &err);

  if (!tx_ok) {
    db.close();
    cleanup_partial();
    return make_fail(500, "PROVISION_TX_FAILED", err);
  }

  Logger::info("Provisioned isolated Brain", {{"brain_id", brain_id}, {"user_id", user_id}});
  return make_success({{"brain_id", brain_id},
                       {"db_path", brain_db_path(brain_id).string()},
                       {"directory", dir.string()},
                       {"status", "ready"}},
                      201);
}

OpOutcome BrainManager::delete_brain(const std::string& brain_id, const std::string& user_id) {
  std::lock_guard<std::mutex> lock(mutex_for_brain(brain_id));
  {
    BrainDb db(brain_db_path(brain_id).string());
    auto auth = open_verified_brain(brain_id, user_id, db);
    if (!auth.ok) return auth;
    db.close();
  }
  std::error_code ec;
  std::filesystem::remove_all(brain_dir(brain_id), ec);
  if (ec) {
    return make_fail(500, "BRAIN_DELETE_FAILED", ec.message());
  }
  return make_success({{"brain_id", brain_id}, {"deleted", true}});
}

OpOutcome BrainManager::verify_owner(const std::string& brain_id, const std::string& user_id) {
  std::lock_guard<std::mutex> lock(mutex_for_brain(brain_id));
  BrainDb db(brain_db_path(brain_id).string());
  auto auth = open_verified_brain(brain_id, user_id, db);
  if (!auth.ok) return auth;
  return make_success({{"verified", true}, {"brain_id", brain_id}, {"user_id", user_id}});
}

OpOutcome BrainManager::get_brain_summary(const std::string& brain_id, const std::string& user_id) {
  std::lock_guard<std::mutex> lock(mutex_for_brain(brain_id));
  BrainDb db(brain_db_path(brain_id).string());
  auto auth = open_verified_brain(brain_id, user_id, db);
  if (!auth.ok) return auth;

  auto profile = db.query("SELECT * FROM brain_profile LIMIT 1;");
  auto mem_count = db.query("SELECT COUNT(*) AS cnt FROM memories WHERE is_deleted = 0;");
  auto pref_count = db.query("SELECT COUNT(*) AS cnt FROM personal_preferences;");
  auto doc_count = db.query("SELECT COUNT(*) AS cnt FROM documents WHERE is_deleted = 0;");
  auto timeline_count = db.query("SELECT COUNT(*) AS cnt FROM timeline_events;");
  auto app_count = db.query("SELECT COUNT(*) AS cnt FROM application_records WHERE is_deleted = 0;");

  std::error_code ec;
  std::uint64_t db_bytes = std::filesystem::file_size(brain_db_path(brain_id), ec);
  std::uint64_t total_bytes = calculate_storage_bytes(brain_dir(brain_id));

  return make_success({
      {"profile", profile.rows.empty() ? nlohmann::json::object() : profile.rows[0]},
      {"directory", brain_dir(brain_id).string()},
      {"db_size_bytes", db_bytes},
      {"storage_used_bytes", total_bytes},
      {"storage_quota_bytes", max_brain_storage_bytes_},
      {"counts",
       {{"memories", mem_count.rows.empty() ? 0 : mem_count.rows[0]["cnt"].get<long long>()},
        {"preferences", pref_count.rows.empty() ? 0 : pref_count.rows[0]["cnt"].get<long long>()},
        {"documents", doc_count.rows.empty() ? 0 : doc_count.rows[0]["cnt"].get<long long>()},
        {"timeline_events",
         timeline_count.rows.empty() ? 0 : timeline_count.rows[0]["cnt"].get<long long>()},
        {"application_records",
         app_count.rows.empty() ? 0 : app_count.rows[0]["cnt"].get<long long>()}}},
  });
}

OpOutcome BrainManager::list_categories(const std::string& brain_id, const std::string& user_id) {
  std::lock_guard<std::mutex> lock(mutex_for_brain(brain_id));
  BrainDb db(brain_db_path(brain_id).string());
  auto auth = open_verified_brain(brain_id, user_id, db);
  if (!auth.ok) return auth;

  auto res = db.query("SELECT id, name, description, parent_id, created_at FROM memory_categories ORDER BY id ASC;");
  if (!res.ok) return make_fail(500, "DB_QUERY_FAILED", res.error);
  return make_success({{"categories", res.rows}});
}

OpOutcome BrainManager::create_category(const std::string& brain_id,
                                        const std::string& user_id,
                                        const std::string& name,
                                        const std::string& description,
                                        const std::string& actor,
                                        const std::string& user_request) {
  if (name.empty()) return make_fail(400, "INVALID_INPUT", "Category name is required");
  std::lock_guard<std::mutex> lock(mutex_for_brain(brain_id));
  BrainDb db(brain_db_path(brain_id).string());
  auto auth = open_verified_brain(brain_id, user_id, db);
  if (!auth.ok) return auth;

  long long new_id = 0;
  std::string err;
  bool ok = db.with_transaction([&](std::string& tx_err) {
    auto r = db.execute("INSERT INTO memory_categories(name, description) VALUES (?, ?);",
                        {name, description});
    if (!r.ok) {
      tx_err = r.error;
      return false;
    }
    new_id = r.last_insert_rowid;
    insert_ai_op_and_audit(db,
                           user_id,
                           brain_id,
                           user_request,
                           "create_category",
                           "INSERT",
                           "memory_categories",
                           std::to_string(new_id),
                           "INSERT INTO memory_categories(name, description) VALUES (?, ?)",
                           r.changes,
                           nlohmann::json::object(),
                           {{"id", new_id}, {"name", name}, {"description", description}},
                           "verified",
                           "Category inserted and verified",
                           "success",
                           actor);
    return true;
  }, &err);

  if (!ok) return make_fail(409, "CREATE_CATEGORY_FAILED", err);
  return make_success({{"id", new_id}, {"name", name}, {"description", description}}, 201);
}

OpOutcome BrainManager::list_memories(const std::string& brain_id,
                                      const std::string& user_id,
                                      const std::string& query_text,
                                      const std::string& category,
                                      const std::string& memory_type,
                                      const std::string& source_app,
                                      int limit,
                                      bool exclude_special) {
  std::lock_guard<std::mutex> lock(mutex_for_brain(brain_id));
  BrainDb db(brain_db_path(brain_id).string());
  auto auth = open_verified_brain(brain_id, user_id, db);
  if (!auth.ok) return auth;

  std::string sql =
      "SELECT m.id, m.category_id, c.name AS category, m.memory_type, m.title, m.content, "
      "m.source_app, m.confidence_status, m.importance, m.tags_json, m.version, m.created_at, m.updated_at "
      "FROM memories m JOIN memory_categories c ON c.id = m.category_id "
      "WHERE m.is_deleted = 0 ";
  std::vector<nlohmann::json> params;

  if (!query_text.empty()) {
    sql += "AND (lower(m.title) LIKE lower(?) OR lower(m.content) LIKE lower(?) OR lower(m.tags_json) LIKE lower(?)) ";
    std::string pattern = "%" + query_text + "%";
    params.push_back(pattern);
    params.push_back(pattern);
    params.push_back(pattern);
  }
  if (!category.empty()) {
    sql += "AND lower(c.name) = lower(?) ";
    params.push_back(category);
  }
  if (!memory_type.empty()) {
    sql += "AND m.memory_type = ? ";
    params.push_back(memory_type);
  }
  if (!source_app.empty()) {
    sql += "AND m.source_app = ? ";
    params.push_back(source_app);
  }
  if (exclude_special) {
    sql += "AND lower(c.name) != 'specialvault' ";
  }
  sql += "ORDER BY m.updated_at DESC, m.id DESC LIMIT ?;";
  params.push_back(std::max(1, std::min(limit, 500)));

  auto res = db.query(sql, params);
  if (!res.ok) return make_fail(500, "DB_QUERY_FAILED", res.error);
  return make_success({{"memories", res.rows}, {"count", res.rows.size()}});
}

OpOutcome BrainManager::create_memory(const std::string& brain_id,
                                      const std::string& user_id,
                                      const nlohmann::json& body,
                                      const std::string& actor,
                                      const std::string& user_request) {
  std::string title = body.value("title", "");
  std::string content = body.value("content", "");
  std::string category = body.value("category", "General");
  std::string memory_type = body.value("memory_type", "long_term");
  std::string source_app = body.value("source_app", "aura_home");
  std::string confidence = body.value("confidence_status", "confirmed");
  int importance = body.value("importance", 5);
  std::string tags_json = body.contains("tags") ? body["tags"].dump() : "[]";

  if (title.empty() || content.empty()) {
    return make_fail(400, "INVALID_INPUT", "title and content are required");
  }
  if (!validator::is_valid_memory_type(memory_type)) {
    return make_fail(400, "INVALID_MEMORY_TYPE", "Unsupported memory_type");
  }
  if (confidence != "confirmed" && confidence != "inferred") confidence = "confirmed";
  importance = std::max(1, std::min(10, importance));

  std::lock_guard<std::mutex> lock(mutex_for_brain(brain_id));
  BrainDb db(brain_db_path(brain_id).string());
  auto auth = open_verified_brain(brain_id, user_id, db);
  if (!auth.ok) return auth;

  nlohmann::json created_row;
  std::string err;
  bool ok = db.with_transaction([&](std::string& tx_err) {
    long long cat_id = resolve_or_create_category(db, category);
    const std::string sql =
        "INSERT INTO memories(category_id, memory_type, title, content, source_app, "
        "confidence_status, importance, tags_json) VALUES (?, ?, ?, ?, ?, ?, ?, ?);";
    auto ins = db.execute(sql,
                          {cat_id, memory_type, title, content, source_app, confidence, importance, tags_json});
    if (!ins.ok) {
      tx_err = ins.error;
      return false;
    }
    long long mem_id = ins.last_insert_rowid;
    auto ver_q = db.query(
        "SELECT m.*, c.name AS category FROM memories m JOIN memory_categories c ON c.id = m.category_id "
        "WHERE m.id = ? LIMIT 1;",
        {mem_id});
    if (!ver_q.ok || ver_q.rows.empty()) {
      tx_err = "Post-insert verification failed";
      return false;
    }
    created_row = ver_q.rows[0];

    insert_version_snapshot(db, "memories", mem_id, 1, created_row, actor);
    db.execute(
        "INSERT INTO timeline_events(title, description, source_app, related_memory_id) VALUES (?, ?, ?, ?);",
        {title, content.substr(0, 220), source_app, mem_id});

    insert_ai_op_and_audit(db,
                           user_id,
                           brain_id,
                           user_request,
                           "create_memory",
                           "INSERT",
                           "memories",
                           std::to_string(mem_id),
                           sql,
                           ins.changes,
                           nlohmann::json::object(),
                           created_row,
                           "verified",
                           "Verified new memory id=" + std::to_string(mem_id),
                           "success",
                           actor);
    return true;
  }, &err);

  if (!ok) return make_fail(500, "CREATE_MEMORY_FAILED", err);
  return make_success({{"memory", created_row}}, 201);
}

OpOutcome BrainManager::update_memory(const std::string& brain_id,
                                      const std::string& user_id,
                                      long long memory_id,
                                      const nlohmann::json& body,
                                      const std::string& actor,
                                      const std::string& user_request) {
  std::lock_guard<std::mutex> lock(mutex_for_brain(brain_id));
  BrainDb db(brain_db_path(brain_id).string());
  auto auth = open_verified_brain(brain_id, user_id, db);
  if (!auth.ok) return auth;

  nlohmann::json before_row;
  nlohmann::json after_row;
  std::string err;
  int status_on_err = 500;

  bool ok = db.with_transaction([&](std::string& tx_err) {
    auto existing = db.query(
        "SELECT m.*, c.name AS category FROM memories m JOIN memory_categories c ON c.id = m.category_id "
        "WHERE m.id = ? AND m.is_deleted = 0 LIMIT 1;",
        {memory_id});
    if (!existing.ok || existing.rows.empty()) {
      status_on_err = 404;
      tx_err = "Memory not found";
      return false;
    }
    before_row = existing.rows[0];

    std::string new_title = body.value("title", before_row.value("title", ""));
    std::string new_content = body.value("content", before_row.value("content", ""));
    std::string new_type = body.value("memory_type", before_row.value("memory_type", "long_term"));
    if (!validator::is_valid_memory_type(new_type)) {
      status_on_err = 400;
      tx_err = "Invalid memory_type";
      return false;
    }
    std::string new_cat = body.value("category", before_row.value("category", "General"));
    long long new_cat_id = resolve_or_create_category(db, new_cat);
    int new_importance = body.value("importance", before_row.value("importance", 5));
    std::string new_conf = body.value("confidence_status", before_row.value("confidence_status", "confirmed"));
    int next_version = before_row.value("version", 1) + 1;

    const std::string sql =
        "UPDATE memories SET category_id = ?, memory_type = ?, title = ?, content = ?, "
        "confidence_status = ?, importance = ?, version = ?, "
        "updated_at = strftime('%Y-%m-%dT%H:%M:%SZ', 'now') WHERE id = ? AND is_deleted = 0;";
    auto upd = db.execute(
        sql, {new_cat_id, new_type, new_title, new_content, new_conf, new_importance, next_version, memory_id});
    if (!upd.ok || upd.changes == 0) {
      tx_err = upd.error.empty() ? "No rows updated" : upd.error;
      return false;
    }

    auto verify = db.query(
        "SELECT m.*, c.name AS category FROM memories m JOIN memory_categories c ON c.id = m.category_id "
        "WHERE m.id = ? LIMIT 1;",
        {memory_id});
    if (!verify.ok || verify.rows.empty()) {
      tx_err = "Post-update verification failed";
      return false;
    }
    after_row = verify.rows[0];

    insert_version_snapshot(db, "memories", memory_id, next_version, after_row, actor);
    insert_ai_op_and_audit(db,
                           user_id,
                           brain_id,
                           user_request,
                           "update_memory",
                           "UPDATE",
                           "memories",
                           std::to_string(memory_id),
                           sql,
                           upd.changes,
                           before_row,
                           after_row,
                           "verified",
                           "Verified version=" + std::to_string(next_version) + " in memories",
                           "success",
                           actor);
    return true;
  }, &err);

  if (!ok) return make_fail(status_on_err, "UPDATE_MEMORY_FAILED", err);
  return make_success({{"memory", after_row}});
}

OpOutcome BrainManager::delete_memory(const std::string& brain_id,
                                      const std::string& user_id,
                                      long long memory_id,
                                      const std::string& actor,
                                      const std::string& user_request) {
  std::lock_guard<std::mutex> lock(mutex_for_brain(brain_id));
  BrainDb db(brain_db_path(brain_id).string());
  auto auth = open_verified_brain(brain_id, user_id, db);
  if (!auth.ok) return auth;

  nlohmann::json before_row;
  std::string err;
  int status_on_err = 500;
  bool ok = db.with_transaction([&](std::string& tx_err) {
    auto existing = db.query(
        "SELECT m.*, c.name AS category FROM memories m JOIN memory_categories c ON c.id = m.category_id "
        "WHERE m.id = ? AND m.is_deleted = 0 LIMIT 1;",
        {memory_id});
    if (!existing.ok || existing.rows.empty()) {
      status_on_err = 404;
      tx_err = "Memory not found";
      return false;
    }
    before_row = existing.rows[0];

    const std::string sql =
        "UPDATE memories SET is_deleted = 1, updated_at = strftime('%Y-%m-%dT%H:%M:%SZ', 'now') "
        "WHERE id = ? AND is_deleted = 0;";
    auto del = db.execute(sql, {memory_id});
    if (!del.ok || del.changes == 0) {
      tx_err = del.error.empty() ? "Delete failed" : del.error;
      return false;
    }

    auto verify = db.query("SELECT is_deleted FROM memories WHERE id = ? LIMIT 1;", {memory_id});
    if (!verify.ok || verify.rows.empty() || verify.rows[0].value("is_deleted", 0) != 1) {
      tx_err = "Post-delete verification failed";
      return false;
    }

    insert_ai_op_and_audit(db,
                           user_id,
                           brain_id,
                           user_request,
                           "delete_memory",
                           "DELETE",
                           "memories",
                           std::to_string(memory_id),
                           sql,
                           del.changes,
                           before_row,
                           {{"id", memory_id}, {"is_deleted", 1}},
                           "verified",
                           "Verified memory id=" + std::to_string(memory_id) + " marked deleted",
                           "success",
                           actor);
    return true;
  }, &err);

  if (!ok) return make_fail(status_on_err, "DELETE_MEMORY_FAILED", err);
  return make_success({{"deleted_id", memory_id}, {"verified", true}});
}

OpOutcome BrainManager::link_memories(const std::string& brain_id,
                                      const std::string& user_id,
                                      long long source_id,
                                      long long target_id,
                                      const std::string& relation_type,
                                      const std::string& source_app,
                                      const std::string& actor) {
  if (relation_type.empty()) return make_fail(400, "INVALID_INPUT", "relation_type required");
  std::lock_guard<std::mutex> lock(mutex_for_brain(brain_id));
  BrainDb db(brain_db_path(brain_id).string());
  auto auth = open_verified_brain(brain_id, user_id, db);
  if (!auth.ok) return auth;

  auto r = db.execute(
      "INSERT OR IGNORE INTO memory_relationships(source_memory_id, target_memory_id, relation_type, source_app) "
      "VALUES (?, ?, ?, ?);",
      {source_id, target_id, relation_type, source_app.empty() ? "aura_brain" : source_app});
  if (!r.ok) return make_fail(400, "LINK_MEMORIES_FAILED", r.error);
  return make_success({{"linked", true}, {"id", r.last_insert_rowid}});
}

OpOutcome BrainManager::list_relationships(const std::string& brain_id, const std::string& user_id) {
  std::lock_guard<std::mutex> lock(mutex_for_brain(brain_id));
  BrainDb db(brain_db_path(brain_id).string());
  auto auth = open_verified_brain(brain_id, user_id, db);
  if (!auth.ok) return auth;

  auto r = db.query(
      "SELECT mr.id, mr.source_memory_id, m1.title AS source_title, mr.relation_type, "
      "mr.target_memory_id, m2.title AS target_title, mr.source_app, mr.created_at "
      "FROM memory_relationships mr "
      "JOIN memories m1 ON m1.id = mr.source_memory_id "
      "JOIN memories m2 ON m2.id = mr.target_memory_id "
      "ORDER BY mr.id DESC;");
  if (!r.ok) return make_fail(500, "DB_QUERY_FAILED", r.error);
  return make_success({{"relationships", r.rows}});
}

OpOutcome BrainManager::list_preferences(const std::string& brain_id, const std::string& user_id) {
  std::lock_guard<std::mutex> lock(mutex_for_brain(brain_id));
  BrainDb db(brain_db_path(brain_id).string());
  auto auth = open_verified_brain(brain_id, user_id, db);
  if (!auth.ok) return auth;

  auto r = db.query("SELECT * FROM personal_preferences ORDER BY updated_at DESC, id DESC;");
  if (!r.ok) return make_fail(500, "DB_QUERY_FAILED", r.error);
  return make_success({{"preferences", r.rows}});
}

OpOutcome BrainManager::upsert_preference(const std::string& brain_id,
                                          const std::string& user_id,
                                          const nlohmann::json& body,
                                          const std::string& actor,
                                          const std::string& user_request) {
  std::string key = body.value("preference_key", "");
  std::string val = body.value("preference_value", "");
  std::string cat = body.value("category", "General");
  std::string source_app = body.value("source_app", "aura_brain");
  if (key.empty() || val.empty()) {
    return make_fail(400, "INVALID_INPUT", "preference_key and preference_value are required");
  }

  std::lock_guard<std::mutex> lock(mutex_for_brain(brain_id));
  BrainDb db(brain_db_path(brain_id).string());
  auto auth = open_verified_brain(brain_id, user_id, db);
  if (!auth.ok) return auth;

  nlohmann::json before_snap = nlohmann::json::object();
  nlohmann::json after_snap = nlohmann::json::object();
  std::string err;
  bool ok = db.with_transaction([&](std::string& tx_err) {
    auto existing = db.query("SELECT * FROM personal_preferences WHERE preference_key = ? LIMIT 1;", {key});
    bool is_update = existing.ok && !existing.rows.empty();
    int affected = 0;
    std::string executed_sql;
    long long rec_id = 0;
    int next_ver = 1;

    if (is_update) {
      before_snap = existing.rows[0];
      rec_id = before_snap["id"].get<long long>();
      next_ver = before_snap.value("version", 1) + 1;
      executed_sql =
          "UPDATE personal_preferences SET preference_value = ?, category = ?, source_app = ?, "
          "version = ?, updated_at = strftime('%Y-%m-%dT%H:%M:%SZ', 'now') WHERE preference_key = ?;";
      auto upd = db.execute(executed_sql, {val, cat, source_app, next_ver, key});
      if (!upd.ok) {
        tx_err = upd.error;
        return false;
      }
      affected = upd.changes;
    } else {
      executed_sql =
          "INSERT INTO personal_preferences(preference_key, preference_value, category, source_app) "
          "VALUES (?, ?, ?, ?);";
      auto ins = db.execute(executed_sql, {key, val, cat, source_app});
      if (!ins.ok) {
        tx_err = ins.error;
        return false;
      }
      rec_id = ins.last_insert_rowid;
      affected = ins.changes;
    }

    auto verify = db.query("SELECT * FROM personal_preferences WHERE id = ? LIMIT 1;", {rec_id});
    if (!verify.ok || verify.rows.empty() || verify.rows[0].value("preference_value", "") != val) {
      tx_err = "Post-write preference verification failed";
      return false;
    }
    after_snap = verify.rows[0];

    insert_version_snapshot(db, "personal_preferences", rec_id, next_ver, after_snap, actor);
    insert_ai_op_and_audit(db,
                           user_id,
                           brain_id,
                           user_request,
                           "upsert_preference",
                           is_update ? "UPDATE" : "INSERT",
                           "personal_preferences",
                           std::to_string(rec_id),
                           executed_sql,
                           affected,
                           before_snap,
                           after_snap,
                           "verified",
                           "Verified preference_key='" + key + "' value='" + val + "'",
                           "success",
                           actor);
    return true;
  }, &err);

  if (!ok) return make_fail(500, "UPSERT_PREFERENCE_FAILED", err);
  return make_success({{"preference", after_snap}});
}

OpOutcome BrainManager::delete_preference(const std::string& brain_id,
                                          const std::string& user_id,
                                          const std::string& key,
                                          const std::string& actor,
                                          const std::string& user_request) {
  std::lock_guard<std::mutex> lock(mutex_for_brain(brain_id));
  BrainDb db(brain_db_path(brain_id).string());
  auto auth = open_verified_brain(brain_id, user_id, db);
  if (!auth.ok) return auth;

  nlohmann::json before_snap;
  std::string err;
  int status_on_err = 500;
  bool ok = db.with_transaction([&](std::string& tx_err) {
    auto existing = db.query("SELECT * FROM personal_preferences WHERE preference_key = ? LIMIT 1;", {key});
    if (!existing.ok || existing.rows.empty()) {
      status_on_err = 404;
      tx_err = "Preference not found";
      return false;
    }
    before_snap = existing.rows[0];
    long long rec_id = before_snap["id"].get<long long>();

    const std::string sql = "DELETE FROM personal_preferences WHERE preference_key = ?;";
    auto del = db.execute(sql, {key});
    if (!del.ok || del.changes == 0) {
      tx_err = del.error.empty() ? "Delete failed" : del.error;
      return false;
    }
    auto verify = db.query("SELECT id FROM personal_preferences WHERE preference_key = ? LIMIT 1;", {key});
    if (!verify.ok || !verify.rows.empty()) {
      tx_err = "Post-delete preference verification failed";
      return false;
    }

    insert_ai_op_and_audit(db,
                           user_id,
                           brain_id,
                           user_request,
                           "delete_preference",
                           "DELETE",
                           "personal_preferences",
                           std::to_string(rec_id),
                           sql,
                           del.changes,
                           before_snap,
                           nlohmann::json::object(),
                           "verified",
                           "Verified preference_key='" + key + "' removed",
                           "success",
                           actor);
    return true;
  }, &err);

  if (!ok) return make_fail(status_on_err, "DELETE_PREFERENCE_FAILED", err);
  return make_success({{"deleted_key", key}, {"verified", true}});
}

OpOutcome BrainManager::list_app_records(const std::string& brain_id,
                                         const std::string& user_id,
                                         const std::string& app_id) {
  std::lock_guard<std::mutex> lock(mutex_for_brain(brain_id));
  BrainDb db(brain_db_path(brain_id).string());
  auto auth = open_verified_brain(brain_id, user_id, db);
  if (!auth.ok) return auth;

  SqliteResult res;
  if (app_id.empty()) {
    res = db.query("SELECT * FROM application_records WHERE is_deleted = 0 ORDER BY updated_at DESC;");
  } else {
    res = db.query(
        "SELECT * FROM application_records WHERE is_deleted = 0 AND app_id = ? ORDER BY updated_at DESC;",
        {app_id});
  }
  if (!res.ok) return make_fail(500, "DB_QUERY_FAILED", res.error);
  return make_success({{"records", res.rows}});
}

OpOutcome BrainManager::create_app_record(const std::string& brain_id,
                                          const std::string& user_id,
                                          const nlohmann::json& body,
                                          const std::string& actor,
                                          const std::string& user_request) {
  std::string app_id = body.value("app_id", "");
  std::string record_type = body.value("record_type", "entry");
  std::string title = body.value("title", "");
  std::string category = body.value("category", "General");
  nlohmann::json payload = body.value("payload", nlohmann::json::object());
  if (app_id.empty() || title.empty()) {
    return make_fail(400, "INVALID_INPUT", "app_id and title are required");
  }

  std::lock_guard<std::mutex> lock(mutex_for_brain(brain_id));
  BrainDb db(brain_db_path(brain_id).string());
  auto auth = open_verified_brain(brain_id, user_id, db);
  if (!auth.ok) return auth;

  nlohmann::json created_rec;
  std::string err;
  bool ok = db.with_transaction([&](std::string& tx_err) {
    long long cat_id = resolve_or_create_category(db, category);
    std::string summary = body.value("summary", payload.dump());
    auto mem_ins = db.execute(
        "INSERT INTO memories(category_id, memory_type, title, content, source_app, confidence_status, importance) "
        "VALUES (?, 'structured', ?, ?, ?, 'confirmed', 7);",
        {cat_id, title, summary, app_id});
    if (!mem_ins.ok) {
      tx_err = mem_ins.error;
      return false;
    }
    long long linked_mem_id = mem_ins.last_insert_rowid;

    const std::string sql =
        "INSERT INTO application_records(app_id, record_type, title, payload_json, linked_memory_id) "
        "VALUES (?, ?, ?, ?, ?);";
    auto rec_ins = db.execute(sql, {app_id, record_type, title, payload.dump(), linked_mem_id});
    if (!rec_ins.ok) {
      tx_err = rec_ins.error;
      return false;
    }
    long long rec_id = rec_ins.last_insert_rowid;
    auto verify = db.query("SELECT * FROM application_records WHERE id = ? LIMIT 1;", {rec_id});
    if (!verify.ok || verify.rows.empty()) {
      tx_err = "Verification failed";
      return false;
    }
    created_rec = verify.rows[0];

    db.execute(
        "INSERT INTO timeline_events(title, description, source_app, related_memory_id) VALUES (?, ?, ?, ?);",
        {title, summary.substr(0, 220), app_id, linked_mem_id});

    insert_ai_op_and_audit(db,
                           user_id,
                           brain_id,
                           user_request,
                           "create_app_record",
                           "INSERT",
                           "application_records",
                           std::to_string(rec_id),
                           sql,
                           rec_ins.changes,
                           nlohmann::json::object(),
                           created_rec,
                           "verified",
                           "App record and linked structured memory created",
                           "success",
                           actor);
    return true;
  }, &err);

  if (!ok) return make_fail(500, "CREATE_APP_RECORD_FAILED", err);
  return make_success({{"record", created_rec}}, 201);
}

OpOutcome BrainManager::update_app_record(const std::string& brain_id,
                                          const std::string& user_id,
                                          long long record_id,
                                          const nlohmann::json& body,
                                          const std::string& actor,
                                          const std::string& user_request) {
  std::lock_guard<std::mutex> lock(mutex_for_brain(brain_id));
  BrainDb db(brain_db_path(brain_id).string());
  auto auth = open_verified_brain(brain_id, user_id, db);
  if (!auth.ok) return auth;

  nlohmann::json before_row;
  nlohmann::json after_row;
  std::string err;
  int status_on_err = 500;
  bool ok = db.with_transaction([&](std::string& tx_err) {
    auto existing = db.query("SELECT * FROM application_records WHERE id = ? AND is_deleted = 0 LIMIT 1;",
                             {record_id});
    if (!existing.ok || existing.rows.empty()) {
      status_on_err = 404;
      tx_err = "Application record not found";
      return false;
    }
    before_row = existing.rows[0];
    std::string new_title = body.value("title", before_row.value("title", ""));
    nlohmann::json cur_payload = nlohmann::json::parse(before_row.value("payload_json", "{}"), nullptr, false);
    if (cur_payload.is_discarded() || !cur_payload.is_object()) cur_payload = nlohmann::json::object();
    if (body.contains("payload") && body["payload"].is_object()) {
      for (auto it = body["payload"].begin(); it != body["payload"].end(); ++it) {
        cur_payload[it.key()] = it.value();
      }
    }
    if (body.contains("status")) cur_payload["status"] = body["status"];
    if (body.contains("due_date")) cur_payload["due_date"] = body["due_date"];
    if (body.contains("start_time")) cur_payload["start_time"] = body["start_time"];
    if (body.contains("priority")) cur_payload["priority"] = body["priority"];

    const std::string sql =
        "UPDATE application_records SET title = ?, payload_json = ?, "
        "updated_at = strftime('%Y-%m-%dT%H:%M:%SZ', 'now') WHERE id = ? AND is_deleted = 0;";
    auto upd = db.execute(sql, {new_title, cur_payload.dump(), record_id});
    if (!upd.ok || upd.changes == 0) {
      tx_err = upd.error.empty() ? "Update failed" : upd.error;
      return false;
    }
    auto verify = db.query("SELECT * FROM application_records WHERE id = ? LIMIT 1;", {record_id});
    if (!verify.ok || verify.rows.empty()) {
      tx_err = "Post-update verification failed";
      return false;
    }
    after_row = verify.rows[0];
    insert_ai_op_and_audit(db,
                           user_id,
                           brain_id,
                           user_request,
                           "update_app_record",
                           "UPDATE",
                           "application_records",
                           std::to_string(record_id),
                           sql,
                           upd.changes,
                           before_row,
                           after_row,
                           "verified",
                           "Updated application record id=" + std::to_string(record_id),
                           "success",
                           actor);
    return true;
  }, &err);

  if (!ok) return make_fail(status_on_err, "UPDATE_APP_RECORD_FAILED", err);
  return make_success({{"record", after_row}});
}

OpOutcome BrainManager::delete_app_record(const std::string& brain_id,
                                          const std::string& user_id,
                                          long long record_id,
                                          const std::string& actor,
                                          const std::string& user_request) {
  std::lock_guard<std::mutex> lock(mutex_for_brain(brain_id));
  BrainDb db(brain_db_path(brain_id).string());
  auto auth = open_verified_brain(brain_id, user_id, db);
  if (!auth.ok) return auth;

  nlohmann::json before_row;
  std::string err;
  int status_on_err = 500;
  bool ok = db.with_transaction([&](std::string& tx_err) {
    auto existing = db.query("SELECT * FROM application_records WHERE id = ? AND is_deleted = 0 LIMIT 1;",
                             {record_id});
    if (!existing.ok || existing.rows.empty()) {
      status_on_err = 404;
      tx_err = "Application record not found";
      return false;
    }
    before_row = existing.rows[0];
    const std::string sql =
        "UPDATE application_records SET is_deleted = 1, updated_at = strftime('%Y-%m-%dT%H:%M:%SZ', 'now') "
        "WHERE id = ? AND is_deleted = 0;";
    auto del = db.execute(sql, {record_id});
    if (!del.ok || del.changes == 0) {
      tx_err = del.error;
      return false;
    }
    insert_ai_op_and_audit(db,
                           user_id,
                           brain_id,
                           user_request,
                           "delete_app_record",
                           "DELETE",
                           "application_records",
                           std::to_string(record_id),
                           sql,
                           del.changes,
                           before_row,
                           {{"id", record_id}, {"is_deleted", 1}},
                           "verified",
                           "Deleted application record id=" + std::to_string(record_id),
                           "success",
                           actor);
    return true;
  }, &err);

  if (!ok) return make_fail(status_on_err, "DELETE_APP_RECORD_FAILED", err);
  return make_success({{"deleted_id", record_id}, {"verified", true}});
}

OpOutcome BrainManager::get_timeline(const std::string& brain_id, const std::string& user_id, int limit) {
  std::lock_guard<std::mutex> lock(mutex_for_brain(brain_id));
  BrainDb db(brain_db_path(brain_id).string());
  auto auth = open_verified_brain(brain_id, user_id, db);
  if (!auth.ok) return auth;

  auto r = db.query("SELECT * FROM timeline_events ORDER BY event_time DESC, id DESC LIMIT ?;",
                    {std::max(1, std::min(limit, 500))});
  if (!r.ok) return make_fail(500, "DB_QUERY_FAILED", r.error);
  return make_success({{"timeline", r.rows}});
}

OpOutcome BrainManager::append_conversation_turn(const std::string& brain_id,
                                                 const std::string& user_id,
                                                 long long conversation_id,
                                                 const std::string& title,
                                                 const std::string& source_app,
                                                 const std::string& user_msg,
                                                 const std::string& assistant_msg,
                                                 const nlohmann::json& tool_calls) {
  std::lock_guard<std::mutex> lock(mutex_for_brain(brain_id));
  BrainDb db(brain_db_path(brain_id).string());
  auto auth = open_verified_brain(brain_id, user_id, db);
  if (!auth.ok) return auth;

  long long conv_id = conversation_id;
  std::string err;
  bool ok = db.with_transaction([&](std::string& tx_err) {
    if (conv_id <= 0) {
      auto c = db.execute("INSERT INTO conversations(title, source_app) VALUES (?, ?);",
                          {title.empty() ? user_msg.substr(0, 60) : title,
                           source_app.empty() ? "aura_home" : source_app});
      if (!c.ok) {
        tx_err = c.error;
        return false;
      }
      conv_id = c.last_insert_rowid;
    } else {
      db.execute("UPDATE conversations SET updated_at = strftime('%Y-%m-%dT%H:%M:%SZ', 'now') WHERE id = ?;",
                 {conv_id});
    }

    auto m1 = db.execute("INSERT INTO conversation_messages(conversation_id, role, content) VALUES (?, 'user', ?);",
                         {conv_id, user_msg});
    if (!m1.ok) {
      tx_err = m1.error;
      return false;
    }
    auto m2 = db.execute(
        "INSERT INTO conversation_messages(conversation_id, role, content, tool_calls_json) VALUES (?, 'assistant', ?, ?);",
        {conv_id, assistant_msg, tool_calls.dump()});
    if (!m2.ok) {
      tx_err = m2.error;
      return false;
    }
    return true;
  }, &err);

  if (!ok) return make_fail(500, "CONVERSATION_SAVE_FAILED", err);
  return make_success({{"conversation_id", conv_id}});
}

OpOutcome BrainManager::get_conversations(const std::string& brain_id, const std::string& user_id) {
  std::lock_guard<std::mutex> lock(mutex_for_brain(brain_id));
  BrainDb db(brain_db_path(brain_id).string());
  auto auth = open_verified_brain(brain_id, user_id, db);
  if (!auth.ok) return auth;

  auto r = db.query("SELECT * FROM conversations ORDER BY updated_at DESC, id DESC LIMIT 50;");
  if (!r.ok) return make_fail(500, "DB_QUERY_FAILED", r.error);
  return make_success({{"conversations", r.rows}});
}

OpOutcome BrainManager::get_conversation_messages(const std::string& brain_id,
                                                  const std::string& user_id,
                                                  long long conversation_id) {
  std::lock_guard<std::mutex> lock(mutex_for_brain(brain_id));
  BrainDb db(brain_db_path(brain_id).string());
  auto auth = open_verified_brain(brain_id, user_id, db);
  if (!auth.ok) return auth;

  auto r = db.query("SELECT * FROM conversation_messages WHERE conversation_id = ? ORDER BY id ASC;",
                    {conversation_id});
  if (!r.ok) return make_fail(500, "DB_QUERY_FAILED", r.error);
  return make_success({{"messages", r.rows}});
}

OpOutcome BrainManager::list_documents(const std::string& brain_id,
                                       const std::string& user_id,
                                       const std::string& category,
                                       bool exclude_special) {
  std::lock_guard<std::mutex> lock(mutex_for_brain(brain_id));
  BrainDb db(brain_db_path(brain_id).string());
  auto auth = open_verified_brain(brain_id, user_id, db);
  if (!auth.ok) return auth;

  std::string sql =
      "SELECT d.id, d.category_id, c.name AS category, d.filename, d.original_name, d.media_type, "
      "d.mime_type, d.size_bytes, d.sha256, d.storage_rel_path, d.source_app, d.version, d.created_at, d.updated_at "
      "FROM documents d JOIN memory_categories c ON c.id = d.category_id "
      "WHERE d.is_deleted = 0 ";
  std::vector<nlohmann::json> params;
  if (!category.empty()) {
    sql += "AND lower(c.name) = lower(?) ";
    params.push_back(category);
  }
  if (exclude_special) {
    sql += "AND lower(c.name) != 'specialvault' ";
  }
  sql += "ORDER BY d.updated_at DESC, d.id DESC;";
  auto r = db.query(sql, params);
  if (!r.ok) return make_fail(500, "DB_QUERY_FAILED", r.error);
  return make_success({{"documents", r.rows}});
}

OpOutcome BrainManager::upload_document(const std::string& brain_id,
                                        const std::string& user_id,
                                        const std::string& filename,
                                        const std::string& media_type,
                                        const std::string& mime_type,
                                        const std::string& category_name,
                                        const std::string& source_app,
                                        const std::string& content_bytes,
                                        const std::string& actor,
                                        const std::string& user_request) {
  std::string safe_media = validator::is_valid_media_type(media_type) ? media_type : "documents";
  std::string safe_name = validator::sanitize_filename(filename);

  std::lock_guard<std::mutex> lock(mutex_for_brain(brain_id));
  BrainDb db(brain_db_path(brain_id).string());
  auto auth = open_verified_brain(brain_id, user_id, db);
  if (!auth.ok) return auth;

  std::uint64_t used = calculate_storage_bytes(brain_dir(brain_id));
  if (used + content_bytes.size() > max_brain_storage_bytes_) {
    return make_fail(413, "STORAGE_QUOTA_EXCEEDED", "Brain storage quota exceeded");
  }

  std::string unique_name = crypto::random_hex(6) + "_" + safe_name;
  std::string rel_path = "storage/" + safe_media + "/" + unique_name;
  auto dest_path = validator::safe_join_under_root(brain_dir(brain_id), rel_path);
  if (!dest_path) {
    return make_fail(400, "INVALID_STORAGE_PATH", "Path traversal rejected");
  }

  {
    std::ofstream out(*dest_path, std::ios::binary);
    if (!out.is_open()) {
      return make_fail(500, "FILE_WRITE_FAILED", "Could not write uploaded file");
    }
    out.write(content_bytes.data(), static_cast<std::streamsize>(content_bytes.size()));
    if (!out.good()) {
      return make_fail(500, "FILE_WRITE_FAILED", "Failed flushing uploaded file");
    }
  }

  std::string sha256 = crypto::sha256_hex(content_bytes);
  nlohmann::json created_doc;
  std::string err;

  bool ok = db.with_transaction([&](std::string& tx_err) {
    long long cat_id = resolve_or_create_category(db, category_name);
    const std::string sql =
        "INSERT INTO documents(category_id, filename, original_name, media_type, mime_type, size_bytes, "
        "sha256, storage_rel_path, source_app) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?);";
    auto ins = db.execute(sql,
                          {cat_id,
                           safe_name,
                           filename,
                           safe_media,
                           mime_type.empty() ? "application/octet-stream" : mime_type,
                           static_cast<long long>(content_bytes.size()),
                           sha256,
                           rel_path,
                           source_app.empty() ? "aura_vault" : source_app});
    if (!ins.ok) {
      tx_err = ins.error;
      return false;
    }
    long long doc_id = ins.last_insert_rowid;
    auto verify = db.query(
        "SELECT d.*, c.name AS category FROM documents d JOIN memory_categories c ON c.id = d.category_id "
        "WHERE d.id = ? LIMIT 1;",
        {doc_id});
    if (!verify.ok || verify.rows.empty()) {
      tx_err = "Document verification failed";
      return false;
    }
    created_doc = verify.rows[0];
    insert_version_snapshot(db, "documents", doc_id, 1, created_doc, actor);
    db.execute(
        "INSERT INTO timeline_events(title, description, source_app, related_document_id) VALUES (?, ?, ?, ?);",
        {"Uploaded document: " + safe_name,
         "Stored in category " + category_name + " (" + std::to_string(content_bytes.size()) + " bytes)",
         source_app.empty() ? "aura_vault" : source_app,
         doc_id});

    insert_ai_op_and_audit(db,
                           user_id,
                           brain_id,
                           user_request,
                           "upload_document",
                           "INSERT",
                           "documents",
                           std::to_string(doc_id),
                           sql,
                           ins.changes,
                           nlohmann::json::object(),
                           created_doc,
                           "verified",
                           "File written and verified sha256=" + sha256.substr(0, 12),
                           "success",
                           actor);
    return true;
  }, &err);

  if (!ok) {
    std::error_code ec;
    std::filesystem::remove(*dest_path, ec);
    return make_fail(500, "UPLOAD_DB_FAILED", err);
  }
  return make_success({{"document", created_doc}}, 201);
}

OpOutcome BrainManager::download_document(const std::string& brain_id,
                                          const std::string& user_id,
                                          long long doc_id,
                                          std::string& out_bytes,
                                          std::string& out_mime,
                                          std::string& out_filename,
                                          bool exclude_special) {
  std::lock_guard<std::mutex> lock(mutex_for_brain(brain_id));
  BrainDb db(brain_db_path(brain_id).string());
  auto auth = open_verified_brain(brain_id, user_id, db);
  if (!auth.ok) return auth;

  auto q = db.query(
      "SELECT d.filename, d.mime_type, d.storage_rel_path, c.name AS category "
      "FROM documents d JOIN memory_categories c ON c.id = d.category_id "
      "WHERE d.id = ? AND d.is_deleted = 0 LIMIT 1;",
      {doc_id});
  if (!q.ok || q.rows.empty()) return make_fail(404, "DOCUMENT_NOT_FOUND", "Document not found");
  if (exclude_special && q.rows[0].value("category", "") == "SpecialVault") {
    return make_fail(403, "SPECIAL_VAULT_CORE_ONLY", "Special Document Vault is accessible only from AURA Core");
  }

  std::string rel = q.rows[0].value("storage_rel_path", "");
  auto full = validator::safe_join_under_root(brain_dir(brain_id), rel);
  if (!full || !std::filesystem::exists(*full)) {
    return make_fail(404, "FILE_MISSING", "Document file missing from storage");
  }

  std::ifstream in(*full, std::ios::binary);
  if (!in.is_open()) return make_fail(500, "FILE_READ_FAILED", "Could not read file");
  std::ostringstream ss;
  ss << in.rdbuf();
  out_bytes = ss.str();
  out_mime = q.rows[0].value("mime_type", "application/octet-stream");
  out_filename = q.rows[0].value("filename", "download.bin");
  return make_success();
}

OpOutcome BrainManager::update_document(const std::string& brain_id,
                                        const std::string& user_id,
                                        long long doc_id,
                                        const nlohmann::json& body,
                                        const std::string& actor,
                                        const std::string& user_request) {
  std::lock_guard<std::mutex> lock(mutex_for_brain(brain_id));
  BrainDb db(brain_db_path(brain_id).string());
  auto auth = open_verified_brain(brain_id, user_id, db);
  if (!auth.ok) return auth;

  nlohmann::json before_row;
  nlohmann::json after_row;
  std::string err;
  int status_on_err = 500;
  bool ok = db.with_transaction([&](std::string& tx_err) {
    auto existing = db.query(
        "SELECT d.*, c.name AS category FROM documents d JOIN memory_categories c ON c.id = d.category_id "
        "WHERE d.id = ? AND d.is_deleted = 0 LIMIT 1;",
        {doc_id});
    if (!existing.ok || existing.rows.empty()) {
      status_on_err = 404;
      tx_err = "Document not found";
      return false;
    }
    before_row = existing.rows[0];
    std::string new_name = body.contains("filename")
                               ? validator::sanitize_filename(body.value("filename", ""))
                               : before_row.value("filename", "");
    std::string new_cat = body.value("category", before_row.value("category", "General"));
    long long cat_id = resolve_or_create_category(db, new_cat);
    int next_ver = before_row.value("version", 1) + 1;

    const std::string sql =
        "UPDATE documents SET filename = ?, category_id = ?, version = ?, "
        "updated_at = strftime('%Y-%m-%dT%H:%M:%SZ', 'now') WHERE id = ? AND is_deleted = 0;";
    auto upd = db.execute(sql, {new_name, cat_id, next_ver, doc_id});
    if (!upd.ok || upd.changes == 0) {
      tx_err = upd.error.empty() ? "Update failed" : upd.error;
      return false;
    }
    auto verify = db.query(
        "SELECT d.*, c.name AS category FROM documents d JOIN memory_categories c ON c.id = d.category_id "
        "WHERE d.id = ? LIMIT 1;",
        {doc_id});
    if (!verify.ok || verify.rows.empty()) {
      tx_err = "Document verification failed";
      return false;
    }
    after_row = verify.rows[0];
    insert_version_snapshot(db, "documents", doc_id, next_ver, after_row, actor);
    insert_ai_op_and_audit(db,
                           user_id,
                           brain_id,
                           user_request,
                           "update_document",
                           "UPDATE",
                           "documents",
                           std::to_string(doc_id),
                           sql,
                           upd.changes,
                           before_row,
                           after_row,
                           "verified",
                           "Updated document id=" + std::to_string(doc_id),
                           "success",
                           actor);
    return true;
  }, &err);

  if (!ok) return make_fail(status_on_err, "UPDATE_DOCUMENT_FAILED", err);
  return make_success({{"document", after_row}});
}

OpOutcome BrainManager::delete_document(const std::string& brain_id,
                                        const std::string& user_id,
                                        long long doc_id,
                                        const std::string& actor,
                                        const std::string& user_request) {
  std::lock_guard<std::mutex> lock(mutex_for_brain(brain_id));
  BrainDb db(brain_db_path(brain_id).string());
  auto auth = open_verified_brain(brain_id, user_id, db);
  if (!auth.ok) return auth;

  nlohmann::json before_row;
  std::string rel_path;
  std::string err;
  int status_on_err = 500;
  bool ok = db.with_transaction([&](std::string& tx_err) {
    auto existing = db.query("SELECT * FROM documents WHERE id = ? AND is_deleted = 0 LIMIT 1;", {doc_id});
    if (!existing.ok || existing.rows.empty()) {
      status_on_err = 404;
      tx_err = "Document not found";
      return false;
    }
    before_row = existing.rows[0];
    rel_path = before_row.value("storage_rel_path", "");

    const std::string sql =
        "UPDATE documents SET is_deleted = 1, updated_at = strftime('%Y-%m-%dT%H:%M:%SZ', 'now') "
        "WHERE id = ? AND is_deleted = 0;";
    auto del = db.execute(sql, {doc_id});
    if (!del.ok || del.changes == 0) {
      tx_err = del.error;
      return false;
    }
    insert_ai_op_and_audit(db,
                           user_id,
                           brain_id,
                           user_request,
                           "delete_document",
                           "DELETE",
                           "documents",
                           std::to_string(doc_id),
                           sql,
                           del.changes,
                           before_row,
                           {{"id", doc_id}, {"is_deleted", 1}},
                           "verified",
                           "Deleted document id=" + std::to_string(doc_id),
                           "success",
                           actor);
    return true;
  }, &err);

  if (!ok) return make_fail(status_on_err, "DELETE_DOCUMENT_FAILED", err);
  if (!rel_path.empty()) {
    auto full = validator::safe_join_under_root(brain_dir(brain_id), rel_path);
    if (full) {
      std::error_code ec;
      std::filesystem::remove(*full, ec);
    }
  }
  return make_success({{"deleted_id", doc_id}, {"verified", true}});
}

OpOutcome BrainManager::list_versions(const std::string& brain_id,
                                      const std::string& user_id,
                                      const std::string& target_table,
                                      long long record_id) {
  std::lock_guard<std::mutex> lock(mutex_for_brain(brain_id));
  BrainDb db(brain_db_path(brain_id).string());
  auto auth = open_verified_brain(brain_id, user_id, db);
  if (!auth.ok) return auth;

  SqliteResult res;
  if (!target_table.empty() && record_id > 0) {
    res = db.query(
        "SELECT * FROM vault_versions WHERE target_table = ? AND target_record_id = ? ORDER BY version_number DESC;",
        {target_table, record_id});
  } else {
    res = db.query("SELECT * FROM vault_versions ORDER BY id DESC LIMIT 100;");
  }
  if (!res.ok) return make_fail(500, "DB_QUERY_FAILED", res.error);
  return make_success({{"versions", res.rows}});
}

OpOutcome BrainManager::restore_version(const std::string& brain_id,
                                        const std::string& user_id,
                                        long long version_id,
                                        const std::string& actor) {
  std::lock_guard<std::mutex> lock(mutex_for_brain(brain_id));
  BrainDb db(brain_db_path(brain_id).string());
  auto auth = open_verified_brain(brain_id, user_id, db);
  if (!auth.ok) return auth;

  auto vq = db.query("SELECT * FROM vault_versions WHERE id = ? LIMIT 1;", {version_id});
  if (!vq.ok || vq.rows.empty()) return make_fail(404, "VERSION_NOT_FOUND", "Version snapshot not found");

  auto row = vq.rows[0];
  std::string table = row.value("target_table", "");
  long long rec_id = row["target_record_id"].get<long long>();
  nlohmann::json snap = nlohmann::json::parse(row.value("snapshot_json", "{}"), nullptr, false);
  if (snap.is_discarded()) return make_fail(500, "INVALID_SNAPSHOT", "Corrupt snapshot JSON");

  std::string err;
  bool ok = db.with_transaction([&](std::string& tx_err) {
    if (table == "memories") {
      long long cat_id = resolve_or_create_category(db, snap.value("category", "General"));
      int next_ver = snap.value("version", 1) + 1;
      auto r = db.execute(
          "UPDATE memories SET category_id = ?, memory_type = ?, title = ?, content = ?, "
          "importance = ?, is_deleted = 0, version = ?, updated_at = strftime('%Y-%m-%dT%H:%M:%SZ', 'now') "
          "WHERE id = ?;",
          {cat_id,
           snap.value("memory_type", "long_term"),
           snap.value("title", ""),
           snap.value("content", ""),
           snap.value("importance", 5),
           next_ver,
           rec_id});
      if (!r.ok || r.changes == 0) {
        tx_err = r.error.empty() ? "Restore failed" : r.error;
        return false;
      }
      insert_ai_op_and_audit(db,
                             user_id,
                             brain_id,
                             "Restore memory version",
                             "restore_version",
                             "UPDATE",
                             "memories",
                             std::to_string(rec_id),
                             "UPDATE memories SET ... WHERE id = ?",
                             r.changes,
                             nlohmann::json::object(),
                             snap,
                             "verified",
                             "Restored version_id=" + std::to_string(version_id),
                             "success",
                             actor);
      return true;
    }
    if (table == "personal_preferences") {
      auto r = db.execute(
          "UPDATE personal_preferences SET preference_value = ?, category = ?, "
          "updated_at = strftime('%Y-%m-%dT%H:%M:%SZ', 'now') WHERE id = ?;",
          {snap.value("preference_value", ""), snap.value("category", "General"), rec_id});
      if (!r.ok || r.changes == 0) {
        tx_err = r.error.empty() ? "Restore failed" : r.error;
        return false;
      }
      insert_ai_op_and_audit(db,
                             user_id,
                             brain_id,
                             "Restore preference version",
                             "restore_version",
                             "UPDATE",
                             "personal_preferences",
                             std::to_string(rec_id),
                             "UPDATE personal_preferences SET ... WHERE id = ?",
                             r.changes,
                             nlohmann::json::object(),
                             snap,
                             "verified",
                             "Restored preference version_id=" + std::to_string(version_id),
                             "success",
                             actor);
      return true;
    }
    tx_err = "Restore unsupported for table " + table;
    return false;
  }, &err);

  if (!ok) return make_fail(400, "RESTORE_FAILED", err);
  return make_success({{"restored", true}, {"table", table}, {"record_id", rec_id}});
}

OpOutcome BrainManager::export_vault(const std::string& brain_id, const std::string& user_id) {
  std::lock_guard<std::mutex> lock(mutex_for_brain(brain_id));
  BrainDb db(brain_db_path(brain_id).string());
  auto auth = open_verified_brain(brain_id, user_id, db);
  if (!auth.ok) return auth;

  nlohmann::json bundle = {
      {"exported_at", Logger::current_iso_timestamp()},
      {"brain_id", brain_id},
      {"profile", db.query("SELECT * FROM brain_profile;").rows},
      {"categories", db.query("SELECT * FROM memory_categories;").rows},
      {"memories", db.query("SELECT * FROM memories WHERE is_deleted = 0;").rows},
      {"relationships", db.query("SELECT * FROM memory_relationships;").rows},
      {"preferences", db.query("SELECT * FROM personal_preferences;").rows},
      {"documents", db.query("SELECT * FROM documents WHERE is_deleted = 0;").rows},
      {"timeline_events", db.query("SELECT * FROM timeline_events;").rows},
      {"application_records", db.query("SELECT * FROM application_records WHERE is_deleted = 0;").rows},
  };

  std::string filename = "export_" + crypto::random_hex(4) + ".json";
  auto export_path = validator::safe_join_under_root(brain_dir(brain_id), "exports/" + filename);
  if (export_path) {
    std::ofstream out(*export_path);
    out << bundle.dump(2);
  }
  return make_success({{"export_file", filename}, {"bundle", bundle}});
}

OpOutcome BrainManager::import_vault(const std::string& brain_id,
                                     const std::string& user_id,
                                     const nlohmann::json& bundle,
                                     const std::string& actor) {
  std::lock_guard<std::mutex> lock(mutex_for_brain(brain_id));
  BrainDb db(brain_db_path(brain_id).string());
  auto auth = open_verified_brain(brain_id, user_id, db);
  if (!auth.ok) return auth;

  int imported_memories = 0;
  int imported_prefs = 0;
  std::string err;
  bool ok = db.with_transaction([&](std::string& tx_err) {
    if (bundle.contains("memories") && bundle["memories"].is_array()) {
      for (const auto& m : bundle["memories"]) {
        std::string title = m.value("title", "");
        std::string content = m.value("content", "");
        if (title.empty() || content.empty()) continue;
        long long cat_id = resolve_or_create_category(db, m.value("category", "General"));
        std::string mtype = m.value("memory_type", "long_term");
        if (!validator::is_valid_memory_type(mtype)) mtype = "long_term";
        auto r = db.execute(
            "INSERT INTO memories(category_id, memory_type, title, content, source_app, importance) "
            "VALUES (?, ?, ?, ?, ?, ?);",
            {cat_id, mtype, title, content, m.value("source_app", "vault_import"), m.value("importance", 5)});
        if (!r.ok) {
          tx_err = r.error;
          return false;
        }
        imported_memories++;
      }
    }
    if (bundle.contains("preferences") && bundle["preferences"].is_array()) {
      for (const auto& p : bundle["preferences"]) {
        std::string k = p.value("preference_key", "");
        std::string v = p.value("preference_value", "");
        if (k.empty() || v.empty()) continue;
        auto r = db.execute(
            "INSERT INTO personal_preferences(preference_key, preference_value, category) VALUES (?, ?, ?) "
            "ON CONFLICT(preference_key) DO UPDATE SET preference_value = excluded.preference_value, "
            "updated_at = strftime('%Y-%m-%dT%H:%M:%SZ', 'now');",
            {k, v, p.value("category", "General")});
        if (!r.ok) {
          tx_err = r.error;
          return false;
        }
        imported_prefs++;
      }
    }
    return true;
  }, &err);

  if (!ok) return make_fail(400, "IMPORT_FAILED", err);
  return make_success({{"imported_memories", imported_memories}, {"imported_preferences", imported_prefs}});
}

OpOutcome BrainManager::create_backup(const std::string& brain_id, const std::string& user_id) {
  std::lock_guard<std::mutex> lock(mutex_for_brain(brain_id));
  BrainDb db(brain_db_path(brain_id).string());
  auto auth = open_verified_brain(brain_id, user_id, db);
  if (!auth.ok) return auth;

  std::string filename = "brain_backup_" + crypto::random_hex(4) + ".db";
  auto dest = validator::safe_join_under_root(brain_dir(brain_id), "backups/" + filename);
  if (!dest) return make_fail(500, "BACKUP_PATH_INVALID", "Invalid backup path");

  std::string err;
  if (!db.backup_to(dest->string(), &err)) {
    return make_fail(500, "BACKUP_FAILED", err);
  }
  return make_success({{"backup_file", filename}, {"path", dest->string()}}, 201);
}

OpOutcome BrainManager::record_ai_operation(const std::string& brain_id,
                                            const std::string& user_id,
                                            const nlohmann::json& op_record) {
  std::lock_guard<std::mutex> lock(mutex_for_brain(brain_id));
  BrainDb db(brain_db_path(brain_id).string());
  auto auth = open_verified_brain(brain_id, user_id, db);
  if (!auth.ok) return auth;

  long long id = insert_ai_op_and_audit(
      db,
      user_id,
      brain_id,
      op_record.value("user_request", ""),
      op_record.value("tool_name", "unknown"),
      op_record.value("operation_type", "SELECT"),
      op_record.value("target_table", "memories"),
      op_record.value("target_record_id", ""),
      op_record.value("executed_sql", ""),
      op_record.value("affected_rows", 0),
      op_record.value("before_snapshot", nlohmann::json::object()),
      op_record.value("after_snapshot", nlohmann::json::object()),
      op_record.value("verification_status", "verified"),
      op_record.value("verification_detail", ""),
      op_record.value("status", "success"),
      "ai_runtime");
  return make_success({{"ai_operation_id", id}});
}

namespace {
constexpr int kEmbDims = 128;

std::vector<float> compute_embedding_vec(const std::string& text) {
  std::vector<float> vec(kEmbDims, 0.0f);
  std::string lower;
  lower.reserve(text.size());
  for (unsigned char c : text) {
    lower.push_back(std::isalnum(c) ? static_cast<char>(std::tolower(c)) : ' ');
  }
  auto add_feature = [&](const std::string& tok, float weight) {
    uint32_t h = 2166136261u;
    for (unsigned char c : tok) {
      h ^= c;
      h *= 16777619u;
    }
    vec[h % kEmbDims] += weight;
  };
  std::istringstream iss(lower);
  std::string word;
  while (iss >> word) {
    if (word.size() < 2) continue;
    add_feature("w:" + word, 2.0f);
    for (size_t i = 0; i + 3 <= word.size(); ++i) {
      add_feature("g:" + word.substr(i, 3), 0.7f);
    }
  }
  float norm = 0.0f;
  for (float v : vec) norm += v * v;
  norm = std::sqrt(norm);
  if (norm > 1e-6f) {
    for (float& v : vec) v /= norm;
  }
  return vec;
}

std::string vec_to_hex(const std::vector<float>& vec) {
  static const char* kHex = "0123456789abcdef";
  const auto* bytes = reinterpret_cast<const unsigned char*>(vec.data());
  size_t len = vec.size() * sizeof(float);
  std::string out;
  out.reserve(len * 2);
  for (size_t i = 0; i < len; ++i) {
    out.push_back(kHex[(bytes[i] >> 4) & 0xF]);
    out.push_back(kHex[bytes[i] & 0xF]);
  }
  return out;
}

std::vector<float> hex_to_vec(const std::string& hex) {
  std::vector<float> vec(kEmbDims, 0.0f);
  size_t expected = kEmbDims * sizeof(float) * 2;
  if (hex.size() != expected) return vec;
  auto* bytes = reinterpret_cast<unsigned char*>(vec.data());
  auto nib = [](char c) -> unsigned char {
    if (c >= '0' && c <= '9') return static_cast<unsigned char>(c - '0');
    if (c >= 'a' && c <= 'f') return static_cast<unsigned char>(c - 'a' + 10);
    if (c >= 'A' && c <= 'F') return static_cast<unsigned char>(c - 'A' + 10);
    return 0;
  };
  for (size_t i = 0; i < kEmbDims * sizeof(float); ++i) {
    bytes[i] = static_cast<unsigned char>((nib(hex[2 * i]) << 4) | nib(hex[2 * i + 1]));
  }
  return vec;
}

void ensure_embeddings_table(BrainDb& db) {
  db.execute(
      "CREATE TABLE IF NOT EXISTS memory_embeddings ("
      "memory_id INTEGER PRIMARY KEY REFERENCES memories(id) ON DELETE CASCADE,"
      "dims INTEGER NOT NULL DEFAULT 128,"
      "embedding_hex TEXT NOT NULL,"
      "model TEXT NOT NULL DEFAULT 'aura-vec-128d',"
      "updated_at TEXT NOT NULL DEFAULT (strftime('%Y-%m-%dT%H:%M:%SZ', 'now')));");
}
}  // namespace

OpOutcome BrainManager::semantic_search_memories(const std::string& brain_id,
                                                  const std::string& user_id,
                                                  const std::string& query_text,
                                                  int limit,
                                                  bool exclude_special) {
  std::lock_guard<std::mutex> lock(mutex_for_brain(brain_id));
  BrainDb db(brain_db_path(brain_id).string());
  auto auth = open_verified_brain(brain_id, user_id, db);
  if (!auth.ok) return auth;

  ensure_embeddings_table(db);

  // Backfill any unindexed active memories
  auto missing = db.query(
      "SELECT id, title, content FROM memories WHERE is_deleted = 0 AND id NOT IN (SELECT memory_id FROM memory_embeddings);");
  if (missing.ok) {
    for (const auto& r : missing.rows) {
      long long mid = r.value("id", 0LL);
      if (mid <= 0) continue;
      auto vec = compute_embedding_vec(r.value("title", "") + " " + r.value("content", ""));
      db.execute(
          "INSERT OR REPLACE INTO memory_embeddings(memory_id, dims, embedding_hex, model) VALUES (?, ?, ?, 'aura-vec-128d');",
          {mid, kEmbDims, vec_to_hex(vec)});
    }
  }

  auto q_vec = compute_embedding_vec(query_text);
  std::string sql =
      "SELECT m.*, c.name AS category, e.embedding_hex "
      "FROM memories m "
      "JOIN memory_categories c ON c.id = m.category_id "
      "JOIN memory_embeddings e ON e.memory_id = m.id "
      "WHERE m.is_deleted = 0 ";
  if (exclude_special) sql += "AND lower(c.name) != 'specialvault' ";
  sql += ";";
  auto all = db.query(sql);
  if (!all.ok) return make_fail(500, "SEMANTIC_SEARCH_FAILED", all.error);

  struct Scored {
    double score;
    nlohmann::json row;
  };
  std::vector<Scored> scored;
  scored.reserve(all.rows.size());
  for (auto row : all.rows) {
    std::string hex = row.value("embedding_hex", "");
    row.erase("embedding_hex");
    auto v = hex_to_vec(hex);
    double dot = 0.0;
    for (int i = 0; i < kEmbDims; ++i) dot += static_cast<double>(q_vec[i]) * static_cast<double>(v[i]);
    row["similarity"] = dot;
    scored.push_back({dot, std::move(row)});
  }
  std::sort(scored.begin(), scored.end(), [](const Scored& a, const Scored& b) { return a.score > b.score; });

  int cap = std::max(1, std::min(100, limit));
  nlohmann::json out = nlohmann::json::array();
  for (size_t i = 0; i < scored.size() && static_cast<int>(i) < cap; ++i) {
    out.push_back(std::move(scored[i].row));
  }
  return make_success({{"memories", out}, {"indexed_count", scored.size()}, {"engine", "aura-vec-128d"}});
}

OpOutcome BrainManager::create_encrypted_backup(const std::string& brain_id,
                                                  const std::string& user_id,
                                                  const std::string& passphrase) {
  if (passphrase.size() < 6) {
    return make_fail(400, "WEAK_PASSPHRASE", "Passphrase must be at least 6 characters");
  }
  std::lock_guard<std::mutex> lock(mutex_for_brain(brain_id));
  BrainDb db(brain_db_path(brain_id).string());
  auto auth = open_verified_brain(brain_id, user_id, db);
  if (!auth.ok) return auth;

  std::string tmp_name = "tmp_e2ee_" + crypto::random_hex(6) + ".db";
  auto tmp_dest = validator::safe_join_under_root(brain_dir(brain_id), "backups/" + tmp_name);
  if (!tmp_dest) return make_fail(500, "BACKUP_PATH_INVALID", "Invalid temp backup path");

  std::string err;
  if (!db.backup_to(tmp_dest->string(), &err)) {
    return make_fail(500, "BACKUP_FAILED", err);
  }
  std::ifstream ifs(tmp_dest->string(), std::ios::binary);
  std::string raw_bytes((std::istreambuf_iterator<char>(ifs)), std::istreambuf_iterator<char>());
  std::error_code ec;
  std::filesystem::remove(*tmp_dest, ec);

  std::string b64 = crypto::base64_encode(reinterpret_cast<const unsigned char*>(raw_bytes.data()), raw_bytes.size());
  std::string key = crypto::sha256_hex(passphrase + ":" + brain_id);
  std::string cipher = crypto::encrypt_aes256_gcm(b64, key);
  std::string digest = crypto::sha256_hex(raw_bytes);

  std::string bak_name = "brain_e2ee_" + crypto::random_hex(4) + ".aurabak";
  auto bak_dest = validator::safe_join_under_root(brain_dir(brain_id), "backups/" + bak_name);
  if (bak_dest) {
    nlohmann::json env = {
        {"format", "aura-e2ee-v1"},
        {"brain_id", brain_id},
        {"sha256", digest},
        {"size_bytes", raw_bytes.size()},
        {"encrypted_payload", cipher},
    };
    std::ofstream ofs(bak_dest->string(), std::ios::binary);
    ofs << env.dump();
  }
  return make_success({
      {"format", "aura-e2ee-v1"},
      {"backup_file", bak_name},
      {"sha256", digest},
      {"size_bytes", raw_bytes.size()},
      {"encrypted_payload", cipher},
  });
}

OpOutcome BrainManager::restore_encrypted_backup(const std::string& brain_id,
                                                   const std::string& user_id,
                                                   const std::string& passphrase,
                                                   const std::string& encrypted_payload) {
  if (passphrase.size() < 6 || encrypted_payload.empty()) {
    return make_fail(400, "INVALID_INPUT", "passphrase and encrypted_payload are required");
  }
  std::string key = crypto::sha256_hex(passphrase + ":" + brain_id);
  auto dec_b64 = crypto::decrypt_aes256_gcm(encrypted_payload, key);
  if (!dec_b64) {
    return make_fail(400, "INVALID_PASSPHRASE", "Decryption failed: wrong passphrase or corrupted backup");
  }
  auto raw_bytes = crypto::base64_decode(*dec_b64);
  if (!raw_bytes || raw_bytes->size() < 16 || raw_bytes->rfind("SQLite format 3", 0) != 0) {
    return make_fail(400, "CORRUPT_BACKUP", "Decrypted payload is not a valid SQLite brain database");
  }

  std::lock_guard<std::mutex> lock(mutex_for_brain(brain_id));
  auto target = brain_db_path(brain_id);
  auto tmp = target;
  tmp += ".restore_tmp";
  {
    std::ofstream ofs(tmp, std::ios::binary);
    ofs.write(raw_bytes->data(), static_cast<std::streamsize>(raw_bytes->size()));
  }
  std::error_code ec;
  std::filesystem::rename(tmp, target, ec);
  if (ec) {
    std::filesystem::remove(tmp, ec);
    return make_fail(500, "RESTORE_FAILED", "Failed to replace brain.db");
  }
  return make_success({{"restored", true}, {"size_bytes", raw_bytes->size()}});
}

}  // namespace aura::server3
