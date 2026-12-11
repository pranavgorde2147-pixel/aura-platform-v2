#pragma once

#include <cstdint>
#include <filesystem>
#include <memory>
#include <mutex>
#include <nlohmann/json.hpp>
#include <optional>
#include <string>
#include <unordered_map>

#include "server3/brain_db.hpp"

namespace aura::server3 {

struct OpOutcome {
  bool ok = false;
  int http_status = 200;
  std::string error_code;
  std::string error_message;
  nlohmann::json data = nlohmann::json::object();
};

class BrainManager {
 public:
  BrainManager(std::filesystem::path data_root, std::uint64_t max_brain_storage_bytes);

  // Provisioning & lifecycle
  OpOutcome provision_brain(const std::string& brain_id,
                            const std::string& user_id,
                            const std::string& ai_identity,
                            const std::string& display_name);
  OpOutcome delete_brain(const std::string& brain_id, const std::string& user_id);
  OpOutcome verify_owner(const std::string& brain_id, const std::string& user_id);
  OpOutcome get_brain_summary(const std::string& brain_id, const std::string& user_id);

  // Categories
  OpOutcome list_categories(const std::string& brain_id, const std::string& user_id);
  OpOutcome create_category(const std::string& brain_id,
                            const std::string& user_id,
                            const std::string& name,
                            const std::string& description,
                            const std::string& actor,
                            const std::string& user_request = "");

  // Memories CRUD + links + versions
  OpOutcome list_memories(const std::string& brain_id,
                          const std::string& user_id,
                          const std::string& query_text,
                          const std::string& category,
                          const std::string& memory_type,
                          const std::string& source_app,
                          int limit = 100,
                          bool exclude_special = false);
  OpOutcome create_memory(const std::string& brain_id,
                          const std::string& user_id,
                          const nlohmann::json& body,
                          const std::string& actor,
                          const std::string& user_request = "");
  OpOutcome update_memory(const std::string& brain_id,
                          const std::string& user_id,
                          long long memory_id,
                          const nlohmann::json& body,
                          const std::string& actor,
                          const std::string& user_request = "");
  OpOutcome delete_memory(const std::string& brain_id,
                          const std::string& user_id,
                          long long memory_id,
                          const std::string& actor,
                          const std::string& user_request = "");
  OpOutcome link_memories(const std::string& brain_id,
                          const std::string& user_id,
                          long long source_id,
                          long long target_id,
                          const std::string& relation_type,
                          const std::string& source_app,
                          const std::string& actor);
  OpOutcome list_relationships(const std::string& brain_id, const std::string& user_id);
  OpOutcome semantic_search_memories(const std::string& brain_id,
                                     const std::string& user_id,
                                     const std::string& query_text,
                                     int limit = 15,
                                     bool exclude_special = false);

  // Preferences
  OpOutcome list_preferences(const std::string& brain_id, const std::string& user_id);
  OpOutcome upsert_preference(const std::string& brain_id,
                              const std::string& user_id,
                              const nlohmann::json& body,
                              const std::string& actor,
                              const std::string& user_request = "");
  OpOutcome delete_preference(const std::string& brain_id,
                              const std::string& user_id,
                              const std::string& key,
                              const std::string& actor,
                              const std::string& user_request = "");

  // Application structured records
  OpOutcome list_app_records(const std::string& brain_id,
                             const std::string& user_id,
                             const std::string& app_id);
  OpOutcome create_app_record(const std::string& brain_id,
                              const std::string& user_id,
                              const nlohmann::json& body,
                              const std::string& actor,
                              const std::string& user_request = "");
  OpOutcome update_app_record(const std::string& brain_id,
                              const std::string& user_id,
                              long long record_id,
                              const nlohmann::json& body,
                              const std::string& actor,
                              const std::string& user_request = "");
  OpOutcome delete_app_record(const std::string& brain_id,
                              const std::string& user_id,
                              long long record_id,
                              const std::string& actor,
                              const std::string& user_request = "");

  // Timeline & Conversations
  OpOutcome get_timeline(const std::string& brain_id, const std::string& user_id, int limit = 100);
  OpOutcome append_conversation_turn(const std::string& brain_id,
                                     const std::string& user_id,
                                     long long conversation_id,
                                     const std::string& title,
                                     const std::string& source_app,
                                     const std::string& user_msg,
                                     const std::string& assistant_msg,
                                     const nlohmann::json& tool_calls);
  OpOutcome get_conversations(const std::string& brain_id, const std::string& user_id);
  OpOutcome get_conversation_messages(const std::string& brain_id,
                                      const std::string& user_id,
                                      long long conversation_id);

  // Documents & File Storage
  OpOutcome list_documents(const std::string& brain_id,
                           const std::string& user_id,
                           const std::string& category = "",
                           bool exclude_special = false);
  OpOutcome upload_document(const std::string& brain_id,
                            const std::string& user_id,
                            const std::string& filename,
                            const std::string& media_type,
                            const std::string& mime_type,
                            const std::string& category_name,
                            const std::string& source_app,
                            const std::string& content_bytes,
                            const std::string& actor,
                            const std::string& user_request = "");
  OpOutcome download_document(const std::string& brain_id,
                              const std::string& user_id,
                              long long doc_id,
                              std::string& out_bytes,
                              std::string& out_mime,
                              std::string& out_filename,
                              bool exclude_special = false);
  OpOutcome update_document(const std::string& brain_id,
                            const std::string& user_id,
                            long long doc_id,
                            const nlohmann::json& body,
                            const std::string& actor,
                            const std::string& user_request = "");
  OpOutcome delete_document(const std::string& brain_id,
                            const std::string& user_id,
                            long long doc_id,
                            const std::string& actor,
                            const std::string& user_request = "");

  // Versioning, Export/Import, Backup
  OpOutcome list_versions(const std::string& brain_id,
                          const std::string& user_id,
                          const std::string& target_table,
                          long long record_id);
  OpOutcome restore_version(const std::string& brain_id,
                            const std::string& user_id,
                            long long version_id,
                            const std::string& actor);
  OpOutcome export_vault(const std::string& brain_id, const std::string& user_id);
  OpOutcome import_vault(const std::string& brain_id,
                         const std::string& user_id,
                         const nlohmann::json& bundle,
                         const std::string& actor);
  OpOutcome create_backup(const std::string& brain_id, const std::string& user_id);
  OpOutcome create_encrypted_backup(const std::string& brain_id,
                                    const std::string& user_id,
                                    const std::string& passphrase);
  OpOutcome restore_encrypted_backup(const std::string& brain_id,
                                     const std::string& user_id,
                                     const std::string& passphrase,
                                     const std::string& encrypted_payload);

  // Record an AI operation (e.g. SELECT or failed operation) cleanly
  OpOutcome record_ai_operation(const std::string& brain_id,
                                const std::string& user_id,
                                const nlohmann::json& op_record);

  std::filesystem::path brain_dir(const std::string& brain_id) const;
  std::filesystem::path brain_db_path(const std::string& brain_id) const;
  const std::filesystem::path& data_root() const { return data_root_; }
  std::mutex& mutex_for_brain(const std::string& brain_id);

 private:
  std::filesystem::path data_root_;
  std::uint64_t max_brain_storage_bytes_;
  std::mutex map_mutex_;
  std::unordered_map<std::string, std::unique_ptr<std::mutex>> brain_mutexes_;

  std::uint64_t calculate_storage_bytes(const std::filesystem::path& dir) const;
  long long resolve_or_create_category(BrainDb& db, const std::string& category_name);
  OpOutcome open_verified_brain(const std::string& brain_id,
                                const std::string& user_id,
                                BrainDb& db,
                                bool require_owner_match = true);
  long long insert_ai_op_and_audit(BrainDb& db,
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
                                   const std::string& actor);
  void insert_version_snapshot(BrainDb& db,
                               const std::string& target_table,
                               long long record_id,
                               int version_num,
                               const nlohmann::json& snapshot,
                               const std::string& changed_by);
};

}  // namespace aura::server3
