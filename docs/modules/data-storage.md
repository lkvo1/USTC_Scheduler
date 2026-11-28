# 数据与存储

## 负责什么

手机和桌面各自保存任务、课程缓存、识别记录、设置和凭据。只有用户启用跨设备同步后，日程等共享字段才会写入指定的个人云盘资料库。

## 现在

- `TaskStore`（Java，`SQLiteOpenHelper`，schema 5）：表 `tasks`、`pending_calendar_deletes`、`ignored_imports`、`import_aliases`、`imported_deliveries`。导入指纹去重、删除后抑制、跨实例全局写锁、变更广播 `TASKS_CHANGED`。2026-10-20 起导入前还按 `TaskMatch` 查同名同时间的已有任务，有就跳过（见 [重复任务](recurring-tasks.md) 的去重一节）；重复任务的规则存在 SharedPreferences `recurring`。
- `SharedPreferences("settings")`：开关和计数。聊天辅助留下的模型配置和明文密钥在 2026-10-16 随功能删掉，`LegacySettings.clear` 会清掉旧值。
- `SharedPreferences("group_allowlist")`：群白名单（模式、勾选的群、最近出现的群）。
- 其他设置文件：`campus_prefs`、`triage`、`listen_apps`、`mail`、`recurring`、`background_sync`、`update`、`wellbeing`，字段见 [当前架构](../architecture/current-architecture.md#数据)。
- 凭据和密钥：统一身份认证 TGC 和学号密码（`CredentialVault`）、API 密钥和邮箱专用密码（`SecretStore`）都用 Android Keystore 的 AES-GCM 密钥加密。
- 校园数据（课表、考试、第二课堂、BB）以 JSON 快照缓存（`SnapshotCodec`）；心情记录在单独的 `wellbeing.db`。
- `recognition_retry.db` 保存 AI 待重试和手动待确认条目。原文、压缩图片、网页上下文和恢复结果用 Android Keystore 的 AES-GCM 密钥加密。任务指纹、状态和下次重试时间用于调度。成功导入或手动清除后删除对应内容。
- Android 禁用系统备份和数据迁移。启用云盘后，任务数据库的 `cloud_replica` 表按资料库保存同步记录和基线。WebDAV 专用密码放在 `SecretStore` 中。
- 桌面端在 `scheduler.sqlite` 保存记录，可导出和恢复 JSON 备份。恢复后需手动重新启用云盘同步。[桌面数据与恢复](../web/desktop.md#数据与恢复)

## 后续设计

### 迁到 Room

计划用 `:core:data` 和 Room 接管现有数据库。迁移版本需在实施时从当前 schema 继续递增。

```mermaid
erDiagram
    raw_items ||--o{ judgements : "被判断"
    raw_items ||--o| tasks : "产生"
    tasks ||--o{ actions : "执行过"
    courses ||--o{ course_sessions : "每次上课"
    raw_items {
        TEXT id PK
        TEXT channel
        TEXT label
        TEXT text
        INTEGER received_at
    }
    tasks {
        TEXT id PK
        TEXT title
        INTEGER due_at
        TEXT category
        INTEGER urgency
        TEXT status
        TEXT origin_item_id FK
        TEXT import_key
    }
    judgements {
        TEXT id PK
        TEXT item_id FK
        TEXT question_version
        TEXT answers_json
        REAL cost_usd
    }
    actions {
        TEXT id PK
        TEXT task_id FK
        TEXT kind
        TEXT external_ref
    }
    courses {
        TEXT id PK
        TEXT code
        TEXT name
    }
    course_sessions {
        TEXT id PK
        TEXT course_id FK
        INTEGER start_at
        INTEGER end_at
        TEXT place
    }
```

- `tasks` 保留现有全部列（`id`、`title`、`source`、`original_text`、`notes`、`due_at`、`created_at`、`completed_at`、`calendar_event_id`、`completed`、`priority`、`import_key`、`notification_import`），新增 `category`、`urgency`、`status`、`origin_item_id`。
- `pending_calendar_deletes`、`ignored_imports` 原样保留。
- `raw_items` 默认保留 30 天，设置里可改，过期自动删。
- `actions.kind`：`calendar`、`app_reminder`、`system_alarm`、`popup`；`external_ref` 存日历事件 ID 或闹钟请求码，任务删除时据此撤销。

未来迁到 Room 时需保留任务、导入回执、删除队列、忽略记录和云盘同步基线。可沿用 `ImportDeletionChecks` 的隔离库检查跨版本数据。

### Repository

```kotlin
interface TaskRepository {
    fun observeOpen(): Flow<List<Task>>
    suspend fun importFromTriage(item: RawItem, result: TriageResult): Task?
    suspend fun save(task: Task)
    suspend fun complete(id: String, done: Boolean)
    suspend fun delete(id: String, rememberImport: Boolean = true)
}
```

现在 `TaskStore` 里的锁和“只传 ID、重读最新任务”的提醒恢复规则，迁移后在 Repository 里继续保持。

### 设置

普通开关迁到 DataStore（Preferences）。迁移期间旧代码还在读 `settings`，所以先保留 SharedPreferences，等 K5 界面替换完成后一次迁移。

### 凭据和密钥

AI 接口和 Jev 的密钥、邮箱专用密码（`SecretStore`）、统一身份认证 TGC（`CredentialVault`）用 Android Keystore 生成的 AES-GCM 密钥加密后存储。原来聊天云分析的明文密钥 `settings.model_key` 随聊天辅助在 2026-10-16 删除，`LegacySettings.clear` 在打开应用和升级时把它从已安装的手机上删掉。

## 测试

- Room 迁移测试：从 schema 3 至 5 的数据库样本分别升级，逐列比对。
- 现有真机阶段 `core`、`import_deletion` 在新数据层上通过。
- 加密存储：写入、读取、卸载重装后不可读。

## 待定

- 原始消息是否需要全文搜索（FTS）。收件箱条目多了以后可能需要。
- 是否提供导出备份（加密 JSON）。卸载会丢数据，建议做。
