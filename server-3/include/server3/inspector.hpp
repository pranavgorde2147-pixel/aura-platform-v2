#pragma once

#include <string>

#include "server3/brain_manager.hpp"

namespace aura::server3 {

class DatabaseInspector {
 public:
  explicit DatabaseInspector(BrainManager& manager);

  // Admin platform-wide list of brain directories on Server 3
  OpOutcome list_all_brains();

  // Inspect tables, columns, PKs, FKs, and row counts in one Brain DB
  OpOutcome list_tables(const std::string& brain_id, const std::string& user_id, bool is_admin);

  // Inspect actual rows in a table
  OpOutcome get_table_rows(const std::string& brain_id,
                           const std::string& user_id,
                           bool is_admin,
                           const std::string& table_name,
                           int limit = 100,
                           int offset = 0);

  // Inspect AI operations & audit logs (SQL demonstration feed)
  OpOutcome get_activity(const std::string& brain_id,
                         const std::string& user_id,
                         bool is_admin,
                         int limit = 100);

 private:
  BrainManager& manager_;
  OpOutcome authorize_and_open(const std::string& brain_id,
                               const std::string& user_id,
                               bool is_admin,
                               BrainDb& db);
};

}  // namespace aura::server3
