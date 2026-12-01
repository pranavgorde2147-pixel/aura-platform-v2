# AURA Database Schema & ER Diagram

## 1. Central Platform Database (Server 1 — PostgreSQL)

```mermaid
erDiagram
    users ||--|| ai_identities : "has one"
    users ||--|| brains : "owns one"
    users ||--o| ai_provider_configs : "configures"
    users ||--o{ user_app_permissions : "grants"
    applications ||--o{ user_app_permissions : "scoped by"
    brains ||--o{ app_events : "receives"
```

## 2. Per-User Private Brain Database (`brains/{brain_id}/brain.db` — SQLite)

```mermaid
erDiagram
    brain_profile
    memory_categories ||--o{ memory_categories : "parent_id"
    memory_categories ||--o{ memories : "categorizes"
    memory_categories ||--o{ documents : "categorizes"
    memories ||--o{ memory_relationships : "source/target"
    memories ||--o{ timeline_events : "linked_memory"
    memories ||--o{ application_records : "linked_memory"
    documents ||--o{ document_metadata : "has metadata"
    documents ||--o{ timeline_events : "linked_document"
    conversations ||--o{ conversation_messages : "contains"
    conversations ||--o{ ai_operations : "triggers"
    ai_operations ||--o{ audit_logs : "records"
    personal_preferences
    vault_versions
```

## 3. Relational Constraints Used
- **Primary Keys** on every table (`TEXT` UUIDs in Platform DB, `INTEGER PRIMARY KEY AUTOINCREMENT` in Brain DB).
- **Foreign Keys** (`PRAGMA foreign_keys = ON`) with `ON DELETE CASCADE`, `ON DELETE RESTRICT`, and `ON DELETE SET NULL`.
- **CHECK constraints** on `memories.memory_type`, `memories.confidence_status`, `memories.importance`, `documents.media_type`, `ai_operations.operation_type`, and `ai_operations.verification_status`.
- **UNIQUE constraints** on `memory_categories.name`, `personal_preferences.preference_key`, `documents.storage_rel_path`, and `memory_relationships(source_memory_id, target_memory_id, relation_type)`.
- **Transactions** (`BEGIN IMMEDIATE ... COMMIT / ROLLBACK`) wrapping all multi-table mutations, version snapshots, and audit log inserts.
