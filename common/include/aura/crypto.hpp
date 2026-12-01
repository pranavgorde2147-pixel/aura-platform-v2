#pragma once

#include <cstddef>
#include <nlohmann/json.hpp>
#include <optional>
#include <string>

namespace aura::crypto {

std::string random_hex(std::size_t num_bytes);
std::string sha256_hex(const std::string& input);

std::string base64_encode(const unsigned char* data, std::size_t len);
std::optional<std::string> base64_decode(const std::string& input);
std::string base64url_encode(const std::string& input);
std::optional<std::string> base64url_decode(const std::string& input);

bool constant_time_equals(const std::string& a, const std::string& b);

// Format: pbkdf2_sha256$<iterations>$<salt_hex>$<hash_hex>
std::string hash_password(const std::string& password);
bool verify_password(const std::string& password, const std::string& stored_hash);

// HS256 JWT
std::string sign_jwt(const nlohmann::json& payload, const std::string& secret, int ttl_seconds = 86400);
std::optional<nlohmann::json> verify_jwt(const std::string& token, const std::string& secret);

// AES-256-GCM encryption for external AI provider credentials
std::string encrypt_aes256_gcm(const std::string& plaintext, const std::string& master_key);
std::optional<std::string> decrypt_aes256_gcm(const std::string& encoded_blob, const std::string& master_key);

}  // namespace aura::crypto
