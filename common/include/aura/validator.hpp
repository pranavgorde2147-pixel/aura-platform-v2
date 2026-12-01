#pragma once

#include <filesystem>
#include <optional>
#include <string>

namespace aura::validator {

bool is_valid_email(const std::string& email);
bool is_valid_brain_id(const std::string& brain_id);
bool is_valid_identifier(const std::string& ident);
bool is_valid_media_type(const std::string& media_type);
bool is_valid_memory_type(const std::string& memory_type);

std::string sanitize_filename(const std::string& name);
std::string slugify_display_name(const std::string& name);

// Resolves rel_path under root_dir and guarantees it cannot escape root_dir.
std::optional<std::filesystem::path> safe_join_under_root(const std::filesystem::path& root_dir,
                                                          const std::string& rel_path);

}  // namespace aura::validator
