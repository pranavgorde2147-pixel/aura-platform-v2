-- AURA Core Central Platform Schema (PostgreSQL compatible)

CREATE TABLE IF NOT EXISTS users (
  user_id TEXT PRIMARY KEY,
  email TEXT NOT NULL UNIQUE,
  full_name TEXT NOT NULL,
  password_hash TEXT NOT NULL,
  role TEXT NOT NULL DEFAULT 'user',
  is_active INTEGER NOT NULL DEFAULT 1,
  created_at TEXT NOT NULL,
  updated_at TEXT NOT NULL
);

CREATE TABLE IF NOT EXISTS ai_identities (
  ai_identity TEXT PRIMARY KEY,
  user_id TEXT NOT NULL UNIQUE REFERENCES users(user_id) ON DELETE CASCADE,
  display_name TEXT NOT NULL,
  created_at TEXT NOT NULL
);

CREATE TABLE IF NOT EXISTS brains (
  brain_id TEXT PRIMARY KEY,
  user_id TEXT NOT NULL UNIQUE REFERENCES users(user_id) ON DELETE CASCADE,
  ai_identity TEXT NOT NULL REFERENCES ai_identities(ai_identity) ON DELETE CASCADE,
  display_folder_name TEXT NOT NULL,
  status TEXT NOT NULL DEFAULT 'provisioning',
  db_path TEXT NOT NULL DEFAULT '',
  storage_namespace TEXT NOT NULL DEFAULT '',
  created_at TEXT NOT NULL,
  updated_at TEXT NOT NULL
);

CREATE TABLE IF NOT EXISTS applications (
  app_id TEXT PRIMARY KEY,
  name TEXT NOT NULL,
  description TEXT NOT NULL,
  category TEXT NOT NULL,
  capabilities_json TEXT NOT NULL DEFAULT '[]',
  health_status TEXT NOT NULL DEFAULT 'healthy',
  created_at TEXT NOT NULL
);

CREATE TABLE IF NOT EXISTS user_app_permissions (
  user_id TEXT NOT NULL REFERENCES users(user_id) ON DELETE CASCADE,
  app_id TEXT NOT NULL REFERENCES applications(app_id) ON DELETE CASCADE,
  can_read INTEGER NOT NULL DEFAULT 1,
  can_write INTEGER NOT NULL DEFAULT 1,
  can_delete INTEGER NOT NULL DEFAULT 0,
  allowed_categories_json TEXT NOT NULL DEFAULT '["*"]',
  updated_at TEXT NOT NULL,
  PRIMARY KEY (user_id, app_id)
);

CREATE TABLE IF NOT EXISTS ai_provider_configs (
  user_id TEXT PRIMARY KEY REFERENCES users(user_id) ON DELETE CASCADE,
  provider TEXT NOT NULL,
  model TEXT NOT NULL,
  base_url TEXT NOT NULL DEFAULT '',
  encrypted_api_key TEXT NOT NULL DEFAULT '',
  updated_at TEXT NOT NULL
);

CREATE TABLE IF NOT EXISTS app_events (
  event_id TEXT PRIMARY KEY,
  user_id TEXT NOT NULL REFERENCES users(user_id) ON DELETE CASCADE,
  brain_id TEXT NOT NULL REFERENCES brains(brain_id) ON DELETE CASCADE,
  source_app TEXT NOT NULL,
  event_type TEXT NOT NULL,
  payload_json TEXT NOT NULL,
  status TEXT NOT NULL DEFAULT 'routed',
  created_at TEXT NOT NULL
);
