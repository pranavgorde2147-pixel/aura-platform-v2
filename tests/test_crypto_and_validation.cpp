#include <gtest/gtest.h>

#include "aura/crypto.hpp"
#include "aura/validator.hpp"

TEST(CryptoTest, PasswordHashAndVerify) {
  std::string h = aura::crypto::hash_password("SuperSecret123!");
  EXPECT_TRUE(aura::crypto::verify_password("SuperSecret123!", h));
  EXPECT_FALSE(aura::crypto::verify_password("WrongPassword", h));
}

TEST(CryptoTest, JwtSignVerifyAndTamperRejection) {
  std::string secret = "test_jwt_secret_key_123456";
  std::string tok = aura::crypto::sign_jwt({{"sub", "usr_1"}, {"role", "user"}}, secret, 3600);
  auto claims = aura::crypto::verify_jwt(tok, secret);
  ASSERT_TRUE(claims.has_value());
  EXPECT_EQ(claims->value("sub", ""), "usr_1");

  // Tamper signature
  tok.back() = (tok.back() == 'a') ? 'b' : 'a';
  EXPECT_FALSE(aura::crypto::verify_jwt(tok, secret).has_value());

  // Expired token
  std::string expired = aura::crypto::sign_jwt({{"sub", "usr_1"}}, secret, -10);
  EXPECT_FALSE(aura::crypto::verify_jwt(expired, secret).has_value());
}

TEST(CryptoTest, Aes256GcmEncryptDecrypt) {
  std::string key = "master_key_32_bytes_secret_value!";
  std::string secret_api_key = "sk-live-test-key-987654321";
  std::string enc = aura::crypto::encrypt_aes256_gcm(secret_api_key, key);
  EXPECT_EQ(enc.find(secret_api_key), std::string::npos);
  auto dec = aura::crypto::decrypt_aes256_gcm(enc, key);
  ASSERT_TRUE(dec.has_value());
  EXPECT_EQ(*dec, secret_api_key);
  EXPECT_FALSE(aura::crypto::decrypt_aes256_gcm(enc, "wrong_master_key").has_value());
}

TEST(ValidatorTest, PathTraversalAndIdentifiers) {
  EXPECT_TRUE(aura::validator::is_valid_brain_id("brain_pranav_1234abcd"));
  EXPECT_FALSE(aura::validator::is_valid_brain_id("../brain_hack"));
  EXPECT_FALSE(aura::validator::is_valid_brain_id("brain_a/b"));
  EXPECT_TRUE(aura::validator::is_valid_email("pranav@example.com"));
  EXPECT_FALSE(aura::validator::is_valid_email("bad-email"));

  std::filesystem::path root = "/tmp/aura_test_root";
  EXPECT_TRUE(aura::validator::safe_join_under_root(root, "storage/documents/a.txt").has_value());
  EXPECT_FALSE(aura::validator::safe_join_under_root(root, "../../etc/passwd").has_value());
  EXPECT_FALSE(aura::validator::safe_join_under_root(root, "/etc/passwd").has_value());
}
