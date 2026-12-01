#include "aura/validator.hpp"

#include <algorithm>
#include <cctype>
#include <regex>

namespace aura::validator {

bool is_valid_email(const std::string& email) {
  if (email.size() < 5 || email.size() > 254) return false;
  static const std::regex re(R"(^[A-Za-z0-9._%+\-]+@[A-Za-z0-9.\-]+\.[A-Za-z]{2,}$)");
  return std::regex_match(email, re);
}

bool is_valid_brain_id(const std::string& brain_id) {
  static const std::regex re(R"(^brain_[A-Za-z0-9_\-]{6,64}$)");
  return std::regex_match(brain_id, re);
}

bool is_valid_identifier(const std::string& ident) {
  static const std::regex re(R"(^[A-Za-z_][A-Za-z0-9_\-]{0,63}$)");
  return std::regex_match(ident, re);
}

bool is_valid_media_type(const std::string& media_type) {
  return media_type == "documents" || media_type == "images" || media_type == "audio" ||
         media_type == "video" || media_type == "uploads";
}

bool is_valid_memory_type(const std::string& memory_type) {
  return memory_type == "short_term" || memory_type == "long_term" ||
         memory_type == "episodic" || memory_type == "semantic" ||
         memory_type == "structured";
}

std::string sanitize_filename(const std::string& name) {
  std::string out;
  out.reserve(name.size());
  for (char c : name) {
    if (std::isalnum(static_cast<unsigned char>(c)) || c == '.' || c == '-' || c == '_') {
      out.push_back(c);
    } else if (c == ' ') {
      out.push_back('_');
    }
  }
  // Prevent hidden files or empty/dot names
  while (!out.empty() && out.front() == '.') out.erase(out.begin());
  if (out.empty() || out == "." || out == "..") return "file.bin";
  if (out.size() > 120) out.resize(120);
  return out;
}

std::string slugify_display_name(const std::string& name) {
  std::string out;
  for (char c : name) {
    if (std::isalnum(static_cast<unsigned char>(c))) {
      out.push_back(static_cast<char>(std::tolower(static_cast<unsigned char>(c))));
    } else if ((c == ' ' || c == '-' || c == '_') && (out.empty() || out.back() != '_')) {
      out.push_back('_');
    }
  }
  while (!out.empty() && out.back() == '_') out.pop_back();
  if (out.empty()) out = "user";
  if (out.size() > 32) out.resize(32);
  return out;
}

std::optional<std::filesystem::path> safe_join_under_root(const std::filesystem::path& root_dir,
                                                          const std::string& rel_path) {
  if (rel_path.empty()) return std::nullopt;
  if (rel_path.find('\0') != std::string::npos) return std::nullopt;

  std::filesystem::path rel(rel_path);
  if (rel.is_absolute()) return std::nullopt;
  for (const auto& part : rel) {
    if (part == "..") return std::nullopt;
  }

  std::error_code ec;
  std::filesystem::path canon_root = std::filesystem::weakly_canonical(root_dir, ec);
  if (ec) return std::nullopt;
  std::filesystem::path candidate = std::filesystem::weakly_canonical(canon_root / rel, ec);
  if (ec) return std::nullopt;

  auto root_it = canon_root.begin();
  auto cand_it = candidate.begin();
  for (; root_it != canon_root.end(); ++root_it, ++cand_it) {
    if (cand_it == candidate.end() || *root_it != *cand_it) {
      return std::nullopt;
    }
  }
  return candidate;
}

}  // namespace aura::validator
