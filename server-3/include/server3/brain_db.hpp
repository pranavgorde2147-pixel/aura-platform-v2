#pragma once

#include <sqlite3.h>

#include <functional>
#include <nlohmann/json.hpp>
#include <optional>
#include <string>
#include <vector>

namespace aura::server3 {

struct SqliteResult {
  bool ok = false;
  std::string error;
  int changes = 0;
  long long last_insert_rowid = 0;
  nlohmann::json rows = nlohmann::json::array();
};

class BrainDb {
 public:
  explicit BrainDb(std::string db_path);
  ~BrainDb();

  BrainDb(const BrainDb&) = delete;
  BrainDb& operator=(const BrainDb&) = delete;

  bool open(bool create_if_missing = false);
  void close();
  bool is_open() const { return db_ != nullptr; }

  bool exec_script(const std::string& sql, std::string* err = nullptr);
  SqliteResult query(const std::string& sql, const std::vector<nlohmann::json>& params = {});
  SqliteResult execute(const std::string& sql, const std::vector<nlohmann::json>& params = {});

  bool with_transaction(const std::function<bool(std::string& err)>& fn, std::string* err = nullptr);
  bool backup_to(const std::string& dest_path, std::string* err = nullptr);

  sqlite3* raw() const { return db_; }
  const std::string& path() const { return db_path_; }

 private:
  std::string db_path_;
  sqlite3* db_ = nullptr;
};

}  // namespace aura::server3
