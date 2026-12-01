#include "aura/crypto.hpp"

#include <openssl/crypto.h>
#include <openssl/evp.h>
#include <openssl/hmac.h>
#include <openssl/rand.h>
#include <openssl/sha.h>

#include <algorithm>
#include <array>
#include <ctime>
#include <iomanip>
#include <sstream>
#include <stdexcept>
#include <vector>

namespace aura::crypto {

namespace {
std::string to_hex(const unsigned char* data, std::size_t len) {
  std::ostringstream oss;
  oss << std::hex << std::setfill('0');
  for (std::size_t i = 0; i < len; ++i) {
    oss << std::setw(2) << static_cast<unsigned int>(data[i]);
  }
  return oss.str();
}

std::optional<std::vector<unsigned char>> from_hex(const std::string& hex) {
  if (hex.size() % 2 != 0) return std::nullopt;
  std::vector<unsigned char> out(hex.size() / 2);
  for (std::size_t i = 0; i < out.size(); ++i) {
    unsigned int byte = 0;
    std::istringstream iss(hex.substr(i * 2, 2));
    if (!(iss >> std::hex >> byte)) return std::nullopt;
    out[i] = static_cast<unsigned char>(byte);
  }
  return out;
}

std::array<unsigned char, 32> derive_aes_key(const std::string& master_key) {
  std::array<unsigned char, 32> key{};
  SHA256(reinterpret_cast<const unsigned char*>(master_key.data()), master_key.size(), key.data());
  return key;
}
}  // namespace

std::string random_hex(std::size_t num_bytes) {
  std::vector<unsigned char> buf(num_bytes);
  if (RAND_bytes(buf.data(), static_cast<int>(num_bytes)) != 1) {
    throw std::runtime_error("RAND_bytes failed");
  }
  return to_hex(buf.data(), buf.size());
}

std::string sha256_hex(const std::string& input) {
  unsigned char hash[SHA256_DIGEST_LENGTH];
  SHA256(reinterpret_cast<const unsigned char*>(input.data()), input.size(), hash);
  return to_hex(hash, SHA256_DIGEST_LENGTH);
}

std::string base64_encode(const unsigned char* data, std::size_t len) {
  if (len == 0) return "";
  std::string out(4 * ((len + 2) / 3), '\0');
  int actual = EVP_EncodeBlock(reinterpret_cast<unsigned char*>(out.data()), data, static_cast<int>(len));
  if (actual < 0) return "";
  out.resize(static_cast<std::size_t>(actual));
  return out;
}

std::optional<std::string> base64_decode(const std::string& input) {
  if (input.empty()) return std::string{};
  if (input.size() % 4 != 0) return std::nullopt;
  std::size_t padding = 0;
  if (input.size() >= 1 && input[input.size() - 1] == '=') padding++;
  if (input.size() >= 2 && input[input.size() - 2] == '=') padding++;

  std::vector<unsigned char> out((input.size() / 4) * 3);
  int decoded_len = EVP_DecodeBlock(out.data(),
                                    reinterpret_cast<const unsigned char*>(input.data()),
                                    static_cast<int>(input.size()));
  if (decoded_len < 0) return std::nullopt;
  std::size_t final_len = static_cast<std::size_t>(decoded_len);
  if (padding <= final_len) final_len -= padding;
  return std::string(reinterpret_cast<const char*>(out.data()), final_len);
}

std::string base64url_encode(const std::string& input) {
  std::string b64 = base64_encode(reinterpret_cast<const unsigned char*>(input.data()), input.size());
  for (char& c : b64) {
    if (c == '+') c = '-';
    else if (c == '/') c = '_';
  }
  while (!b64.empty() && b64.back() == '=') b64.pop_back();
  return b64;
}

std::optional<std::string> base64url_decode(const std::string& input) {
  std::string b64 = input;
  for (char& c : b64) {
    if (c == '-') c = '+';
    else if (c == '_') c = '/';
  }
  while (b64.size() % 4 != 0) b64.push_back('=');
  return base64_decode(b64);
}

bool constant_time_equals(const std::string& a, const std::string& b) {
  if (a.size() != b.size()) return false;
  if (a.empty()) return true;
  return CRYPTO_memcmp(a.data(), b.data(), a.size()) == 0;
}

std::string hash_password(const std::string& password) {
  constexpr int kIterations = 100000;
  std::array<unsigned char, 16> salt{};
  if (RAND_bytes(salt.data(), static_cast<int>(salt.size())) != 1) {
    throw std::runtime_error("RAND_bytes failed");
  }
  std::array<unsigned char, 32> derived{};
  if (PKCS5_PBKDF2_HMAC(password.data(),
                        static_cast<int>(password.size()),
                        salt.data(),
                        static_cast<int>(salt.size()),
                        kIterations,
                        EVP_sha256(),
                        static_cast<int>(derived.size()),
                        derived.data()) != 1) {
    throw std::runtime_error("PBKDF2 failed");
  }
  return "pbkdf2_sha256$" + std::to_string(kIterations) + "$" +
         to_hex(salt.data(), salt.size()) + "$" + to_hex(derived.data(), derived.size());
}

bool verify_password(const std::string& password, const std::string& stored_hash) {
  std::vector<std::string> parts;
  std::istringstream iss(stored_hash);
  std::string part;
  while (std::getline(iss, part, '$')) parts.push_back(part);
  if (parts.size() != 4 || parts[0] != "pbkdf2_sha256") return false;

  int iterations = 0;
  try {
    iterations = std::stoi(parts[1]);
  } catch (...) {
    return false;
  }
  if (iterations < 10000) return false;

  auto salt = from_hex(parts[2]);
  auto expected = from_hex(parts[3]);
  if (!salt || !expected || expected->empty()) return false;

  std::vector<unsigned char> derived(expected->size());
  if (PKCS5_PBKDF2_HMAC(password.data(),
                        static_cast<int>(password.size()),
                        salt->data(),
                        static_cast<int>(salt->size()),
                        iterations,
                        EVP_sha256(),
                        static_cast<int>(derived.size()),
                        derived.data()) != 1) {
    return false;
  }
  return CRYPTO_memcmp(derived.data(), expected->data(), derived.size()) == 0;
}

std::string sign_jwt(const nlohmann::json& payload, const std::string& secret, int ttl_seconds) {
  nlohmann::json header = {{"alg", "HS256"}, {"typ", "JWT"}};
  std::time_t now = std::time(nullptr);
  nlohmann::json claims = payload;
  if (!claims.contains("iat")) claims["iat"] = static_cast<long long>(now);
  if (!claims.contains("exp")) claims["exp"] = static_cast<long long>(now + ttl_seconds);

  std::string signing_input = base64url_encode(header.dump()) + "." + base64url_encode(claims.dump());
  unsigned char mac[EVP_MAX_MD_SIZE];
  unsigned int mac_len = 0;
  HMAC(EVP_sha256(),
       secret.data(),
       static_cast<int>(secret.size()),
       reinterpret_cast<const unsigned char*>(signing_input.data()),
       signing_input.size(),
       mac,
       &mac_len);
  std::string sig(reinterpret_cast<const char*>(mac), mac_len);
  return signing_input + "." + base64url_encode(sig);
}

std::optional<nlohmann::json> verify_jwt(const std::string& token, const std::string& secret) {
  auto dot1 = token.find('.');
  if (dot1 == std::string::npos) return std::nullopt;
  auto dot2 = token.find('.', dot1 + 1);
  if (dot2 == std::string::npos) return std::nullopt;
  if (token.find('.', dot2 + 1) != std::string::npos) return std::nullopt;

  std::string header_b64 = token.substr(0, dot1);
  std::string payload_b64 = token.substr(dot1 + 1, dot2 - dot1 - 1);
  std::string sig_b64 = token.substr(dot2 + 1);

  std::string signing_input = header_b64 + "." + payload_b64;
  unsigned char mac[EVP_MAX_MD_SIZE];
  unsigned int mac_len = 0;
  HMAC(EVP_sha256(),
       secret.data(),
       static_cast<int>(secret.size()),
       reinterpret_cast<const unsigned char*>(signing_input.data()),
       signing_input.size(),
       mac,
       &mac_len);
  std::string expected_sig_b64 = base64url_encode(std::string(reinterpret_cast<const char*>(mac), mac_len));
  if (!constant_time_equals(sig_b64, expected_sig_b64)) return std::nullopt;

  auto header_str = base64url_decode(header_b64);
  auto payload_str = base64url_decode(payload_b64);
  if (!header_str || !payload_str) return std::nullopt;

  try {
    auto header = nlohmann::json::parse(*header_str);
    if (header.value("alg", "") != "HS256") return std::nullopt;
    auto claims = nlohmann::json::parse(*payload_str);
    if (claims.contains("exp") && claims["exp"].is_number_integer()) {
      long long exp = claims["exp"].get<long long>();
      if (static_cast<long long>(std::time(nullptr)) > exp) return std::nullopt;
    }
    return claims;
  } catch (...) {
    return std::nullopt;
  }
}

std::string encrypt_aes256_gcm(const std::string& plaintext, const std::string& master_key) {
  auto key = derive_aes_key(master_key);
  std::array<unsigned char, 12> iv{};
  if (RAND_bytes(iv.data(), static_cast<int>(iv.size())) != 1) {
    throw std::runtime_error("RAND_bytes failed for IV");
  }

  EVP_CIPHER_CTX* ctx = EVP_CIPHER_CTX_new();
  if (!ctx) throw std::runtime_error("EVP_CIPHER_CTX_new failed");

  std::vector<unsigned char> ciphertext(plaintext.size() + 16);
  int len = 0;
  int total_len = 0;
  std::array<unsigned char, 16> tag{};

  bool ok = (EVP_EncryptInit_ex(ctx, EVP_aes_256_gcm(), nullptr, nullptr, nullptr) == 1) &&
            (EVP_CIPHER_CTX_ctrl(ctx, EVP_CTRL_GCM_SET_IVLEN, static_cast<int>(iv.size()), nullptr) == 1) &&
            (EVP_EncryptInit_ex(ctx, nullptr, nullptr, key.data(), iv.data()) == 1) &&
            (EVP_EncryptUpdate(ctx,
                               ciphertext.data(),
                               &len,
                               reinterpret_cast<const unsigned char*>(plaintext.data()),
                               static_cast<int>(plaintext.size())) == 1);
  total_len = len;
  if (ok) {
    ok = (EVP_EncryptFinal_ex(ctx, ciphertext.data() + total_len, &len) == 1);
    total_len += len;
  }
  if (ok) {
    ok = (EVP_CIPHER_CTX_ctrl(ctx, EVP_CTRL_GCM_GET_TAG, static_cast<int>(tag.size()), tag.data()) == 1);
  }
  EVP_CIPHER_CTX_free(ctx);
  if (!ok) throw std::runtime_error("AES-256-GCM encryption failed");

  ciphertext.resize(static_cast<std::size_t>(total_len));
  return base64_encode(iv.data(), iv.size()) + ":" +
         base64_encode(ciphertext.data(), ciphertext.size()) + ":" +
         base64_encode(tag.data(), tag.size());
}

std::optional<std::string> decrypt_aes256_gcm(const std::string& encoded_blob,
                                              const std::string& master_key) {
  auto p1 = encoded_blob.find(':');
  if (p1 == std::string::npos) return std::nullopt;
  auto p2 = encoded_blob.find(':', p1 + 1);
  if (p2 == std::string::npos) return std::nullopt;

  auto iv_str = base64_decode(encoded_blob.substr(0, p1));
  auto ct_str = base64_decode(encoded_blob.substr(p1 + 1, p2 - p1 - 1));
  auto tag_str = base64_decode(encoded_blob.substr(p2 + 1));
  if (!iv_str || !ct_str || !tag_str || iv_str->size() != 12 || tag_str->size() != 16) {
    return std::nullopt;
  }

  auto key = derive_aes_key(master_key);
  EVP_CIPHER_CTX* ctx = EVP_CIPHER_CTX_new();
  if (!ctx) return std::nullopt;

  std::vector<unsigned char> plaintext(ct_str->size() + 16);
  int len = 0;
  int total_len = 0;

  bool ok = (EVP_DecryptInit_ex(ctx, EVP_aes_256_gcm(), nullptr, nullptr, nullptr) == 1) &&
            (EVP_CIPHER_CTX_ctrl(ctx, EVP_CTRL_GCM_SET_IVLEN, static_cast<int>(iv_str->size()), nullptr) == 1) &&
            (EVP_DecryptInit_ex(ctx,
                                nullptr,
                                nullptr,
                                key.data(),
                                reinterpret_cast<const unsigned char*>(iv_str->data())) == 1) &&
            (EVP_DecryptUpdate(ctx,
                               plaintext.data(),
                               &len,
                               reinterpret_cast<const unsigned char*>(ct_str->data()),
                               static_cast<int>(ct_str->size())) == 1);
  total_len = len;
  if (ok) {
    ok = (EVP_CIPHER_CTX_ctrl(ctx,
                              EVP_CTRL_GCM_SET_TAG,
                              static_cast<int>(tag_str->size()),
                              const_cast<char*>(tag_str->data())) == 1);
  }
  if (ok) {
    ok = (EVP_DecryptFinal_ex(ctx, plaintext.data() + total_len, &len) == 1);
    total_len += len;
  }
  EVP_CIPHER_CTX_free(ctx);
  if (!ok) return std::nullopt;

  return std::string(reinterpret_cast<const char*>(plaintext.data()), static_cast<std::size_t>(total_len));
}

}  // namespace aura::crypto
