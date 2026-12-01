#include <gtest/gtest.h>

#include <filesystem>

#include "aura/crypto.hpp"
#include "server3/brain_manager.hpp"
#include "server3/inspector.hpp"

namespace {
std::filesystem::path make_temp_dir(const std::string& name) {
  auto p = std::filesystem::temp_directory_path() / ("aura_" + name + "_" + aura::crypto::random_hex(4));
  std::filesystem::create_directories(p);
  return p;
}
}  // namespace

TEST(BrainStorageTest, ProvisioningIsolationVersioningAndBackup) {
  auto root = make_temp_dir("s3");
  aura::server3::BrainManager mgr(root, 1024 * 1024);
  aura::server3::DatabaseInspector inspector(mgr);

  auto p1 = mgr.provision_brain("brain_usera_111111", "usr_a", "ai_a", "Pranav");
  ASSERT_TRUE(p1.ok) << p1.error_message;
  EXPECT_TRUE(std::filesystem::exists(root / "brains" / "brain_usera_111111" / "brain.db"));
  EXPECT_TRUE(std::filesystem::exists(root / "brains" / "brain_usera_111111" / "storage" / "documents"));

  // Cross-user access blocked
  auto bad = mgr.list_memories("brain_usera_111111", "usr_b", "", "", "", "");
  EXPECT_FALSE(bad.ok);
  EXPECT_EQ(bad.http_status, 403);

  // Create, update, and restore memory version
  auto c1 = mgr.create_memory("brain_usera_111111",
                              "usr_a",
                              {{"title", "Trip Plan"}, {"content", "Goa in Dec"}, {"category", "Travel"}},
                              "user");
  ASSERT_TRUE(c1.ok);
  long long mem_id = c1.data["memory"]["id"].get<long long>();

  auto u1 = mgr.update_memory("brain_usera_111111",
                              "usr_a",
                              mem_id,
                              {{"content", "Japan in April"}},
                              "user");
  ASSERT_TRUE(u1.ok);
  EXPECT_EQ(u1.data["memory"]["version"].get<int>(), 2);

  auto vers = mgr.list_versions("brain_usera_111111", "usr_a", "memories", mem_id);
  ASSERT_TRUE(vers.ok);
  ASSERT_GE(vers.data["versions"].size(), 2U);

  // Restore v1 (last element since ordered DESC)
  long long v1_id = vers.data["versions"].back()["id"].get<long long>();
  auto rst = mgr.restore_version("brain_usera_111111", "usr_a", v1_id, "user");
  ASSERT_TRUE(rst.ok);

  auto mems = mgr.list_memories("brain_usera_111111", "usr_a", "", "", "", "");
  ASSERT_TRUE(mems.ok);
  EXPECT_EQ(mems.data["memories"][0]["content"].get<std::string>(), "Goa in Dec");

  // Upload & download document
  auto up = mgr.upload_document("brain_usera_111111",
                                "usr_a",
                                "report.txt",
                                "documents",
                                "text/plain",
                                "Finance",
                                "aura_finance",
                                "Budget 2026: $5000",
                                "user");
  ASSERT_TRUE(up.ok);
  long long doc_id = up.data["document"]["id"].get<long long>();
  std::string bytes, mime, fname;
  auto dl = mgr.download_document("brain_usera_111111", "usr_a", doc_id, bytes, mime, fname);
  ASSERT_TRUE(dl.ok);
  EXPECT_EQ(bytes, "Budget 2026: $5000");

  // Backup & Inspector
  auto bkp = mgr.create_backup("brain_usera_111111", "usr_a");
  ASSERT_TRUE(bkp.ok);
  EXPECT_TRUE(std::filesystem::exists(bkp.data["path"].get<std::string>()));

  auto tbls = inspector.list_tables("brain_usera_111111", "usr_a", false);
  ASSERT_TRUE(tbls.ok);
  EXPECT_GE(tbls.data["tables"].size(), 14U);

  std::error_code ec;
  std::filesystem::remove_all(root, ec);
}
