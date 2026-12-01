#include "server1/platform_db.hpp"

#include <filesystem>
#include <regex>

#include "aura/logger.hpp"

namespace aura::server1 {

namespace {
const char* kPlatformInitSql = R"SQL(
CREATE TABLE IF NOT EXISTS users (
  user_id TEXT PRIMARY KEY,
  email TEXT NOT NULL UNIQUE,
  full_name TEXT NOT NULL,
  password_hash TEXT NOT NULL,
  role TEXT NOT NULL DEFAULT 'user',
  is_active INTEGER NOT NULL DEFAULT 1,
  created_at TEXT NOT NULL,
  updated_at TEXT NOT NULL
);

CREATE TABLE IF NOT EXISTS ai_identities (
  ai_identity TEXT PRIMARY KEY,
  user_id TEXT NOT NULL UNIQUE REFERENCES users(user_id) ON DELETE CASCADE,
  display_name TEXT NOT NULL,
  created_at TEXT NOT NULL
);

CREATE TABLE IF NOT EXISTS brains (
  brain_id TEXT PRIMARY KEY,
  user_id TEXT NOT NULL UNIQUE REFERENCES users(user_id) ON DELETE CASCADE,
  ai_identity TEXT NOT NULL REFERENCES ai_identities(ai_identity) ON DELETE CASCADE,
  display_folder_name TEXT NOT NULL,
  status TEXT NOT NULL DEFAULT 'provisioning',
  db_path TEXT NOT NULL DEFAULT '',
  storage_namespace TEXT NOT NULL DEFAULT '',
  created_at TEXT NOT NULL,
  updated_at TEXT NOT NULL
);

CREATE TABLE IF NOT EXISTS applications (
  app_id TEXT PRIMARY KEY,
  name TEXT NOT NULL,
  description TEXT NOT NULL,
  category TEXT NOT NULL,
  capabilities_json TEXT NOT NULL DEFAULT '[]',
  health_status TEXT NOT NULL DEFAULT 'healthy',
  created_at TEXT NOT NULL
);

CREATE TABLE IF NOT EXISTS user_app_permissions (
  user_id TEXT NOT NULL REFERENCES users(user_id) ON DELETE CASCADE,
  app_id TEXT NOT NULL REFERENCES applications(app_id) ON DELETE CASCADE,
  can_read INTEGER NOT NULL DEFAULT 1,
  can_write INTEGER NOT NULL DEFAULT 1,
  can_delete INTEGER NOT NULL DEFAULT 0,
  allowed_categories_json TEXT NOT NULL DEFAULT '["*"]',
  updated_at TEXT NOT NULL,
  PRIMARY KEY (user_id, app_id)
);

CREATE TABLE IF NOT EXISTS ai_provider_configs (
  user_id TEXT PRIMARY KEY REFERENCES users(user_id) ON DELETE CASCADE,
  provider TEXT NOT NULL,
  model TEXT NOT NULL,
  base_url TEXT NOT NULL DEFAULT '',
  encrypted_api_key TEXT NOT NULL DEFAULT '',
  updated_at TEXT NOT NULL
);

CREATE TABLE IF NOT EXISTS app_events (
  event_id TEXT PRIMARY KEY,
  user_id TEXT NOT NULL REFERENCES users(user_id) ON DELETE CASCADE,
  brain_id TEXT NOT NULL REFERENCES brains(brain_id) ON DELETE CASCADE,
  source_app TEXT NOT NULL,
  event_type TEXT NOT NULL,
  payload_json TEXT NOT NULL,
  status TEXT NOT NULL DEFAULT 'routed',
  created_at TEXT NOT NULL
);
)SQL";
}  // namespace

PlatformDb::PlatformDb(std::string database_url) : database_url_(std::move(database_url)) {
  use_postgres_ = (database_url_.rfind("postgresql://", 0) == 0 ||
                   database_url_.rfind("postgres://", 0) == 0);
}

PlatformDb::~PlatformDb() {
  if (pg_conn_) PQfinish(pg_conn_);
  if (sqlite_conn_) sqlite3_close(sqlite_conn_);
}

std::string PlatformDb::to_sqlite_sql(const std::string& pg_sql) const {
  static const std::regex param_re(R"(\$\d+)");
  return std::regex_replace(pg_sql, param_re, "?");
}

bool PlatformDb::is_connected() const {
  if (use_postgres_) {
    return pg_conn_ != nullptr && PQstatus(pg_conn_) == CONNECTION_OK;
  }
  return sqlite_conn_ != nullptr;
}

bool PlatformDb::connect_and_migrate() {
  {
    std::lock_guard<std::mutex> lock(db_mutex_);
    if (use_postgres_) {
      pg_conn_ = PQconnectdb(database_url_.c_str());
      if (!pg_conn_ || PQstatus(pg_conn_) != CONNECTION_OK) {
        Logger::error("PostgreSQL connection failed",
                      {{"error", pg_conn_ ? PQerrorMessage(pg_conn_) : "null conn"}});
        return false;
      }
      PGresult* s_res = PQexec(pg_conn_, "CREATE SCHEMA IF NOT EXISTS aura_cpp; SET search_path TO aura_cpp;");
      if (PQresultStatus(s_res) != PGRES_COMMAND_OK) {
        Logger::error("PostgreSQL schema setup failed", {{"error", PQerrorMessage(pg_conn_)}});
        PQclear(s_res);
        return false;
      }
      PQclear(s_res);

      PGresult* res = PQexec(pg_conn_, kPlatformInitSql);
      if (PQresultStatus(res) != PGRES_COMMAND_OK) {
        Logger::error("PostgreSQL migration failed", {{"error", PQerrorMessage(pg_conn_)}});
        PQclear(res);
        return false;
      }
      PQclear(res);
    } else {
      std::string path = database_url_;
      if (path.rfind("sqlite://", 0) == 0) path = path.substr(9);
      if (path.empty()) path = "./data/platform/platform.db";
      std::filesystem::path p(path);
      if (p.has_parent_path()) {
        std::error_code ec;
        std::filesystem::create_directories(p.parent_path(), ec);
      }
      if (sqlite3_open_v2(path.c_str(),
                          &sqlite_conn_,
                          SQLITE_OPEN_READWRITE | SQLITE_OPEN_CREATE | SQLITE_OPEN_FULLMUTEX,
                          nullptr) != SQLITE_OK) {
        Logger::error("SQLite platform DB open failed",
                      {{"path", path}, {"error", sqlite_conn_ ? sqlite3_errmsg(sqlite_conn_) : ""}});
        return false;
      }
      sqlite3_exec(sqlite_conn_, "PRAGMA foreign_keys = ON; PRAGMA journal_mode = WAL; PRAGMA busy_timeout = 5000;",
                   nullptr, nullptr, nullptr);
      char* errmsg = nullptr;
      if (sqlite3_exec(sqlite_conn_, kPlatformInitSql, nullptr, nullptr, &errmsg) != SQLITE_OK) {
        Logger::error("SQLite platform migration failed", {{"error", errmsg ? errmsg : ""}});
        if (errmsg) sqlite3_free(errmsg);
        return false;
      }
    }
  }

  return seed_applications();
}

DbResult PlatformDb::query(const std::string& pg_sql, const std::vector<std::string>& params) {
  std::lock_guard<std::mutex> lock(db_mutex_);
  DbResult out;
  if (use_postgres_) {
    if (!pg_conn_) {
      out.error = "PostgreSQL not connected";
      return out;
    }
    if (PQstatus(pg_conn_) != CONNECTION_OK) {
      PQreset(pg_conn_);
      PGresult* s_res = PQexec(pg_conn_, "SET search_path TO aura_cpp;");
      if (s_res) PQclear(s_res);
    }

    std::vector<const char*> c_params;
    c_params.reserve(params.size());
    for (const auto& p : params) c_params.push_back(p.c_str());

    PGresult* res = PQexecParams(pg_conn_,
                                 pg_sql.c_str(),
                                 static_cast<int>(c_params.size()),
                                 nullptr,
                                 c_params.empty() ? nullptr : c_params.data(),
                                 nullptr,
                                 nullptr,
                                 0);
    auto st = PQresultStatus(res);
    if (st != PGRES_TUPLES_OK && st != PGRES_COMMAND_OK) {
      out.error = PQerrorMessage(pg_conn_);
      PQclear(res);
      return out;
    }
    int rows = PQntuples(res);
    int cols = PQnfields(res);
    for (int r = 0; r < rows; ++r) {
      nlohmann::json obj = nlohmann::json::object();
      for (int c = 0; c < cols; ++c) {
        std::string col = PQfname(res, c);
        if (PQgetisnull(res, r, c)) {
          obj[col] = nullptr;
        } else {
          obj[col] = std::string(PQgetvalue(res, r, c));
        }
      }
      out.rows.push_back(std::move(obj));
    }
    PQclear(res);
    out.ok = true;
    return out;
  }

  // SQLite path
  if (!sqlite_conn_) {
    out.error = "SQLite platform DB not open";
    return out;
  }
  std::string sql = to_sqlite_sql(pg_sql);
  sqlite3_stmt* stmt = nullptr;
  if (sqlite3_prepare_v2(sqlite_conn_, sql.c_str(), -1, &stmt, nullptr) != SQLITE_OK) {
    out.error = sqlite3_errmsg(sqlite_conn_);
    return out;
  }
  for (size_t i = 0; i < params.size(); ++i) {
    sqlite3_bind_text(stmt, static_cast<int>(i + 1), params[i].c_str(),
                      static_cast<int>(params[i].size()), SQLITE_TRANSIENT);
  }
  int cols = sqlite3_column_count(stmt);
  while (true) {
    int rc = sqlite3_step(stmt);
    if (rc == SQLITE_ROW) {
      nlohmann::json obj = nlohmann::json::object();
      for (int c = 0; c < cols; ++c) {
        std::string col = sqlite3_column_name(stmt, c);
        if (sqlite3_column_type(stmt, c) == SQLITE_NULL) {
          obj[col] = nullptr;
        } else {
          const unsigned char* txt = sqlite3_column_text(stmt, c);
          int bytes = sqlite3_column_bytes(stmt, c);
          obj[col] = txt ? std::string(reinterpret_cast<const char*>(txt), bytes) : "";
        }
      }
      out.rows.push_back(std::move(obj));
    } else if (rc == SQLITE_DONE) {
      out.ok = true;
      break;
    } else {
      out.error = sqlite3_errmsg(sqlite_conn_);
      break;
    }
  }
  sqlite3_finalize(stmt);
  return out;
}

DbResult PlatformDb::execute(const std::string& pg_sql, const std::vector<std::string>& params) {
  return query(pg_sql, params);
}

bool PlatformDb::seed_applications() {
  struct AppSeed {
    const char* id;
    const char* name;
    const char* desc;
    const char* category;
    const char* caps;
  };
  const AppSeed seeds[] = {
      {"aura_health", "AURA Health", "Health records, fitness, nutrition & medical insights", "Health",
       R"(["read_memories","write_memories","timeline","documents"])"},
      {"aura_diary", "AURA Diary", "Daily activities, thoughts, voice reflections & timeline", "Diary",
       R"(["read_memories","write_memories","timeline","audio"])"},
      {"aura_travel", "AURA Travel", "Travel plans, itineraries, destinations & preferences", "Travel",
       R"(["read_memories","write_memories","preferences","timeline"])"},
      {"aura_meetings", "AURA Meetings", "Meeting transcripts, summaries, decisions & action items", "Meetings",
       R"(["read_memories","write_memories","relationships","documents"])"},
      {"aura_tasks", "AURA Tasks", "Personal tasks, reminders & action item tracking", "Tasks",
       R"(["read_memories","write_memories","relationships","timeline"])"},
      {"aura_finance", "AURA Finance", "Financial records, budgets & spending insights", "Finance",
       R"(["read_memories","write_memories","documents"])"},
      {"aura_knowledge", "AURA Knowledge", "Notes, documents, research & personal knowledge graph", "Knowledge",
       R"(["read_memories","write_memories","documents","relationships"])"},
      {"aura_calendar", "AURA Calendar", "Events, appointments & daily planning", "Calendar",
       R"(["read_memories","write_memories","timeline"])"},
      {"aura_study", "AURA Study", "Personal AI tutor, exam prep & learning progress", "Knowledge",
       R"(["read_memories","write_memories","timeline"])"},
      {"aura_notifications", "AURA Notification Hub", "Automated cross-app alerts, exams, meetings & deadlines", "General",
       R"(["read_memories","write_memories","timeline"])"},
  };
  std::string now = Logger::current_iso_timestamp();
  for (const auto& s : seeds) {
    auto r = execute(
        "INSERT INTO applications(app_id, name, description, category, capabilities_json, health_status, created_at) "
        "VALUES ($1, $2, $3, $4, $5, 'healthy', $6) "
        "ON CONFLICT (app_id) DO NOTHING;",
        {s.id, s.name, s.desc, s.category, s.caps, now});
    if (!r.ok) {
      Logger::error("Failed seeding application", {{"app_id", s.id}, {"error", r.error}});
      return false;
    }
  }
  return true;
}

}  // namespace aura::server1
