# 校园账号与数据源

## 负责什么

用 USTC 统一身份认证登录，从教务系统、BB 平台拉取课表、考试、作业和公告，转成任务和课程。

技术细节见 [pyustc 调研](../third%20party%20techniques/pyustc-ustc-services.md)。

## 现在

没有实现。

## 设计

### 登录

```mermaid
sequenceDiagram
    participant U as 用户
    participant W as WebView 登录页
    participant V as 凭据保险箱（Keystore）
    participant T as Ticket 服务
    participant J as 教务系统
    U->>W: 在 id.ustc.edu.cn 输入账号密码（含验证码）
    W-->>V: 登录成功后读取 SOURCEID_TGC Cookie，加密保存
    T->>V: 需要访问教务时取出 TGC
    T->>T: GET /cas/login?service=教务回调，不跟随重定向，取 ticket
    T->>J: GET /ucas-sso/login?ticket=...
    J-->>T: 教务会话 Cookie
```

- 密码只在 WebView 里由用户输入，应用不读取、不保存。
- TGC 失效时（访问 `/cas/login` 不再重定向），首页显示“校园账号需要重新登录”，不在后台反复尝试。
- 退出登录时删除 TGC 和所有服务的会话 Cookie。

### 数据源接口

```kotlin
interface CampusSource {
    val id: String                      // "eams_timetable"、"eams_exam"、"bb"
    suspend fun sync(session: CampusSession): SyncResult
}

sealed interface SyncResult {
    data class Ok(val courses: List<Course>, val items: List<RawItem>) : SyncResult
    data object NeedLogin : SyncResult
    data class Failed(val reason: String) : SyncResult
}
```

结构化的数据（课程、考试时间）直接生成课程和任务，不经过 Jev；BB 公告这类自由文本走 [智能分诊](smart-triage.md)。

### 各数据源

| 数据源 | 地址和方式 | 状态 |
| --- | --- | --- |
| 教学周 | `GET jw.ustc.edu.cn/home/get-current-teach-week` → `weekIndex` | pyustc 有参考实现 |
| 课表 | `GET /for-std/course-table` 取学生 ID 和学期，再 `GET /for-std/course-table/semester/{学期ID}/print-data/{学生ID}?weekIndex=` | pyustc 有参考实现 |
| 考试 | 教务学生端考试页面 | 要抓包调研 |
| BB 作业和公告 | BB 平台，CAS 登录后解析页面 | 要调研；官方 REST API 需要学校注册应用 |
| 第二课堂 | `young.ustc.edu.cn` | pyustc 有实现，优先级低 |

### 同步时机

- WorkManager 周期任务：课表每天一次（06:30 左右），考试和 BB 每 6 小时一次，只在有网络时运行。
- 首页下拉刷新时立即同步一次。
- 每次同步记录时间和结果，设置页显示“上次同步：今天 06:31 · 成功”。

### 网络

`:core:network` 模块，OkHttp。每个服务一个 CookieJar，Cookie 持久化时加密。User-Agent 用普通浏览器的值。请求频率控制在上面的同步时机内。

## 测试

- 解析逻辑（课表 JSON、考试页面）用保存下来的去标识化样本做 JVM 单元测试。
- 电脑上用 pyustc 拉同一份课表，对比字段，作为对照。
- 真机：登录、课表显示、杀进程后凭据仍有效、凭据过期提示。

## 待定

- 研究生的课表是不是同一个系统。需要研究生队员实测。
- 统一身份认证对新设备是否会要求二次验证。WebView 方案能处理，但要实测一次确认流程顺畅。
