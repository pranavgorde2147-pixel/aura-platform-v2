#include "server3/brain_db.hpp"

#include <filesystem>

namespace aura::server3 {

namespace {
bool bind_params(sqlite3_stmt* stmt, const std::vector<nlohmann::json>& params, std::string& err) {
  for (size_t i = 0; i < params.size(); ++i) {
    int idx = static_cast<int>(i + 1);
    const auto& p = params[i];
    int rc = SQLITE_OK;
    if (p.is_null()) {
      rc = sqlite3_bind_null(stmt, idx);
    } else if (p.is_boolean()) {
      rc = sqlite3_bind_int(stmt, idx, p.get<bool>() ? 1 : 0);
    } else if (p.is_number_integer()) {
      rc = sqlite3_bind_int64(stmt, idx, p.get<long long>());
    } else if (p.is_number_float()) {
      rc = sqlite3_bind_double(stmt, idx, p.get<double>());
    } else if (p.is_string()) {
      const std::string& s = p.get_ref<const std::string&>();
      rc = sqlite3_bind_text(stmt, idx, s.c_str(), static_cast<int>(s.size()), SQLITE_TRANSIENT);
    } else {
      std::string dumped = p.dump();
      rc = sqlite3_bind_text(stmt, idx, dumped.c_str(), static_cast<int>(dumped.size()), SQLITE_TRANSIENT);
    }
    if (rc != SQLITE_OK) {
      err = sqlite3_errmsg(sqlite3_db_handle(stmt));
      return false;
    }
  }
  return true;
}
}  // namespace

BrainDb::BrainDb(std::string db_path) : db_path_(std::move(db_path)) {}

BrainDb::~BrainDb() { close(); }

bool BrainDb::open(bool create_if_missing) {
  if (db_) return true;
  if (!create_if_missing && !std::filesystem::exists(db_path_)) {
    return false;
  }
  int flags = SQLITE_OPEN_READWRITE | SQLITE_OPEN_FULLMUTEX;
  if (create_if_missing) flags |= SQLITE_OPEN_CREATE;
  if (sqlite3_open_v2(db_path_.c_str(), &db_, flags, nullptr) != SQLITE_OK) {
    if (db_) {
      sqlite3_close(db_);
      db_ = nullptr;
    }
    return false;
  }
  exec_script("PRAGMA foreign_keys = ON; PRAGMA journal_mode = WAL; PRAGMA busy_timeout = 5000;");
  return true;
}

void BrainDb::close() {
  if (db_) {
    sqlite3_close(db_);
    db_ = nullptr;
  }
}

bool BrainDb::exec_script(const std::string& sql, std::string* err) {
  if (!db_) {
    if (err) *err = "database not open";
    return false;
  }
  char* errmsg = nullptr;
  int rc = sqlite3_exec(db_, sql.c_str(), nullptr, nullptr, &errmsg);
  if (rc != SQLITE_OK) {
    if (err) *err = errmsg ? errmsg : sqlite3_errmsg(db_);
    if (errmsg) sqlite3_free(errmsg);
    return false;
  }
  return true;
}

SqliteResult BrainDb::query(const std::string& sql, const std::vector<nlohmann::json>& params) {
  SqliteResult res;
  if (!db_) {
    res.error = "database not open";
    return res;
  }
  sqlite3_stmt* stmt = nullptr;
  if (sqlite3_prepare_v2(db_, sql.c_str(), -1, &stmt, nullptr) != SQLITE_OK) {
    res.error = sqlite3_errmsg(db_);
    return res;
  }
  if (!bind_params(stmt, params, res.error)) {
    sqlite3_finalize(stmt);
    return res;
  }

  int col_count = sqlite3_column_count(stmt);
  while (true) {
    int rc = sqlite3_step(stmt);
    if (rc == SQLITE_ROW) {
      nlohmann::json row = nlohmann::json::object();
      for (int c = 0; c < col_count; ++c) {
        const char* name = sqlite3_column_name(stmt, c);
        std::string col_name = name ? name : ("col_" + std::to_string(c));
        int type = sqlite3_column_type(stmt, c);
        switch (type) {
          case SQLITE_NULL:
            row[col_name] = nullptr;
            break;
          case SQLITE_INTEGER:
            row[col_name] = static_cast<long long>(sqlite3_column_int64(stmt, c));
            break;
          case SQLITE_FLOAT:
            row[col_name] = sqlite3_column_double(stmt, c);
            break;
          case SQLITE_TEXT: {
            const unsigned char* txt = sqlite3_column_text(stmt, c);
            int bytes = sqlite3_column_bytes(stmt, c);
            row[col_name] = txt ? std::string(reinterpret_cast<const char*>(txt), bytes) : "";
            break;
          }
          case SQLITE_BLOB: {
            int bytes = sqlite3_column_bytes(stmt, c);
            row[col_name] = "<BLOB:" + std::to_string(bytes) + " bytes>";
            break;
          }
        }
      }
      res.rows.push_back(std::move(row));
    } else if (rc == SQLITE_DONE) {
      res.ok = true;
      break;
    } else {
      res.error = sqlite3_errmsg(db_);
      break;
    }
  }
  sqlite3_finalize(stmt);
  return res;
}

SqliteResult BrainDb::execute(const std::string& sql, const std::vector<nlohmann::json>& params) {
  SqliteResult res;
  if (!db_) {
    res.error = "database not open";
    return res;
  }
  sqlite3_stmt* stmt = nullptr;
  if (sqlite3_prepare_v2(db_, sql.c_str(), -1, &stmt, nullptr) != SQLITE_OK) {
    res.error = sqlite3_errmsg(db_);
    return res;
  }
  if (!bind_params(stmt, params, res.error)) {
    sqlite3_finalize(stmt);
    return res;
  }

  int rc = sqlite3_step(stmt);
  if (rc == SQLITE_DONE || rc == SQLITE_ROW) {
    res.ok = true;
    res.changes = sqlite3_changes(db_);
    res.last_insert_rowid = sqlite3_last_insert_rowid(db_);
  } else {
    res.error = sqlite3_errmsg(db_);
  }
  sqlite3_finalize(stmt);
  return res;
}

bool BrainDb::with_transaction(const std::function<bool(std::string& err)>& fn, std::string* err) {
  std::string local_err;
  if (!exec_script("BEGIN IMMEDIATE;", &local_err)) {
    if (err) *err = local_err;
    return false;
  }
  bool ok = false;
  try {
    ok = fn(local_err);
  } catch (const std::exception& ex) {
    local_err = ex.what();
    ok = false;
  }
  if (ok) {
    if (!exec_script("COMMIT;", &local_err)) {
      exec_script("ROLLBACK;", nullptr);
      if (err) *err = local_err;
      return false;
    }
    return true;
  }
  exec_script("ROLLBACK;", nullptr);
  if (err) *err = local_err;
  return false;
}

bool BrainDb::backup_to(const std::string& dest_path, std::string* err) {
  if (!db_) {
    if (err) *err = "source database not open";
    return false;
  }
  sqlite3* dest_db = nullptr;
  if (sqlite3_open_v2(dest_path.c_str(), &dest_db, SQLITE_OPEN_READWRITE | SQLITE_OPEN_CREATE, nullptr) !=
      SQLITE_OK) {
    if (err) *err = dest_db ? sqlite3_errmsg(dest_db) : "failed to open backup target";
    if (dest_db) sqlite3_close(dest_db);
    return false;
  }
  sqlite3_backup* backup = sqlite3_backup_init(dest_db, "main", db_, "main");
  if (!backup) {
    if (err) *err = sqlite3_errmsg(dest_db);
    sqlite3_close(dest_db);
    return false;
  }
  int rc = sqlite3_backup_step(backup, -1);
  sqlite3_backup_finish(backup);
  bool ok = (rc == SQLITE_DONE);
  if (!ok && err) {
    *err = sqlite3_errmsg(dest_db);
  }
  sqlite3_close(dest_db);
  return ok;
}

}  // namespace aura::server3
