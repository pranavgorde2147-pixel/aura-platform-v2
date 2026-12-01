#pragma once

#include <libpq-fe.h>
#include <sqlite3.h>

#include <mutex>
#include <nlohmann/json.hpp>
#include <optional>
#include <string>
#include <vector>

namespace aura::server1 {

struct DbResult {
  bool ok = false;
  std::string error;
  nlohmann::json rows = nlohmann::json::array();
};

class PlatformDb {
 public:
  explicit PlatformDb(std::string database_url);
  ~PlatformDb();

  PlatformDb(const PlatformDb&) = delete;
  PlatformDb& operator=(const PlatformDb&) = delete;

  bool connect_and_migrate();
  bool is_connected() const;
  bool is_postgres() const { return use_postgres_; }

  // Uses $1, $2, ... placeholders universally (auto-translated to ? when using SQLite driver)
  DbResult query(const std::string& pg_sql, const std::vector<std::string>& params = {});
  DbResult execute(const std::string& pg_sql, const std::vector<std::string>& params = {});

 private:
  std::string database_url_;
  bool use_postgres_ = false;
  std::mutex db_mutex_;
  PGconn* pg_conn_ = nullptr;
  sqlite3* sqlite_conn_ = nullptr;

  bool seed_applications();
  std::string to_sqlite_sql(const std::string& pg_sql) const;
};

}  // namespace aura::server1
