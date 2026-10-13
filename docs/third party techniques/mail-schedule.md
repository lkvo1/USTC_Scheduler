# 从邮箱收取日程：调研和融合方案

调研日期：2026-10-13。方法：读了 [mail-calendar-bridge](https://github.com/TimPetrillo/mail-calendar-bridge)（提交 `7927068`，2026-08-31）的 README、`mail_reader.py`、`ddl_extractor.py`、`db.py`、`main.py` 和 GitHub Actions 工作流；查了在 Android 上读邮件可用的 Java 库。想在电脑上直接看科大邮箱 IMAP 服务的欢迎语和能力列表，但本机代理把 `mail.ustc.edu.cn` 解析成了 `198.18.0.155`（代理的虚拟地址），993 端口握手超时，没有拿到结果；平板上没有 `nc`，也没测成。下文关于科大邮箱的服务器参数都来自 mail-calendar-bridge 的 README，**未核实**。

## 结论

1. 能做，而且和现有管线接得上。邮件正文交给 `TriageService.judge`（关键词规则 / AI 接口 / Jev，以邮件发送时间作参照），再由 `TaskStore.importParsedNotification` 入库，去重、删除后不再导入、写日历和提醒都沿用。要新写的只有“在手机上读邮件”这一层。
2. mail-calendar-bridge 的做法可以借鉴，代码不能直接拿来用。它是 Python，跑在电脑或 GitHub Actions 上；仓库没有许可证文件（GitHub API 查 license 返回 404），默认不允许复制，只能参考思路自己实现。
3. 推荐在手机上直接用 IMAP 读科大邮箱：用户填邮箱地址和客户端授权码，授权码用 `SecretStore` 加密保存，只读打开收件箱。它那套“GitHub Actions 读邮件，生成 .ics 发布到 GitHub Pages，手机订阅”的方式不采用：邮箱授权码要放进 GitHub Secrets，日程文件发布在公开网址上，它的 README 自己也提醒公开仓库会把课程、会议、地点和邮件主题公开。

## mail-calendar-bridge 是怎么做的

```
USTC 邮箱 --IMAP--> 最近 N 天的邮件 --> Claude API（强制工具调用）--> 事件列表
   --> SQLite 记已处理的邮件 --> 追加到 .ics --> 手机导入或 webcal 订阅
```

| 文件 | 做什么 | 值得借鉴的细节 |
| --- | --- | --- |
| `mail_reader.py` | `imaplib.IMAP4_SSL` 连 `mail.ustc.edu.cn:993`，用户名和“客户端授权密码”登录；`select(folder, readonly=True)`，`UID SEARCH SINCE <日期>`，逐封 `UID FETCH (RFC822)` | 只读打开，不改已读状态；用 UID 搜索和获取；核对返回的 UID 和请求的一致；解码 RFC 2047 编码的中文主题；优先 text/plain，只有 HTML 时转纯文本；跳过附件；正文超过 5000 字截断 |
| `ddl_extractor.py` | 每封邮件调一次 Claude，`tool_choice` 强制调用 `extract_calendar_events` 工具，返回标题、开始/结束时间、全天、地点、说明、置信度、类型 | 正文前标注“邮件发送日期”作为“今天”；作业没写时刻按 23:59；只给日期的会议、考试按 1 小时；过去的事件、模糊日期、叙述性日期不提取；置信度低于 0.6 丢弃；8 种类型（作业、考试、会议、论文、报名、缴费、活动、其他） |
| `db.py` | SQLite 两张表：已处理邮件（UID 唯一，存 Message-ID 和内容哈希），日历事件（ics UID 唯一） | UID 和 Message-ID 都查，换了文件夹或 UID 失效时还能去重 |
| `calendar_writer.py` | 用 `ics` 库写日历文件，UID 由邮件 UID、标题、开始时间算出 | 同一事件重复导入时日历按 UID 去重 |
| `.github/workflows/daily-sync.yml` | 每天北京时间 9:00 跑一次，把 `docs/ddl_events.ics` 提交回仓库，由 Pages 发布 | 不采用，见上文 |

它没有处理的问题：每封邮件都调一次模型，没有本地预筛；工作流里 `data/mail_cache.db` 不提交，所以 Actions 每次运行都从空库开始，最近 7 天的邮件每天都会重新分析一遍（`ics` 按 UID 去重，日历里不会重复，但模型调用会重复）；`RFC822` 会把附件整个下载下来。

## 和蜗壳的对照

| 环节 | mail-calendar-bridge | 蜗壳现在 | 融合后 |
| --- | --- | --- | --- |
| 拿到文字 | 电脑或 Actions 上的 IMAP | 系统通知、粘贴、分享 | 手机上的 IMAP，新模块 |
| 判断和提取 | 固定用 Claude 工具调用 | `TriageService`：关键词规则、AI 接口（OpenAI 兼容 / Anthropic / Gemini）、Jev | 复用 `TriageService`；AI 模式的提示词可以吸收它的几条日期规则 |
| 去重 | 已处理邮件表 + ics UID | 按来源、标题、原文、截止时间的指纹，`import_key` 唯一；删除后记入 `ignored_imports` | 已处理邮件按 Message-ID 记一张表（换识别方式也不会重复调 AI），任务仍走 TaskStore 的指纹 |
| 输出 | .ics 文件或订阅 | 本地“蜗壳日程”日历 + 提前 15 分钟提醒 | 不变 |
| 时机 | 每天 9:00 | 校园数据在打开“今天”“日程”页且超过 12 小时时同步 | 跟校园数据一起；以后换成 WorkManager |

## 设计草案

### 读邮件

- 协议：IMAP over TLS，`mail.ustc.edu.cn:993`，用户名是完整邮箱地址，密码是邮箱网页版里生成的客户端授权密码（据 mail-calendar-bridge 的 README，**未核实**）。设置页要写清楚授权码在网页版哪里生成。
- 命令：`EXAMINE INBOX`（只读）→ `UID SEARCH SINCE <N 天前>` → 先 `UID FETCH BODYSTRUCTURE` 找出正文部分，再用 `BODY.PEEK[<部分>]` 只取 text/plain 或 text/html，不下载附件、不改已读状态。第一次同步看最近 7 天，之后只看上次最大 UID 之后的邮件（同时记下 `UIDVALIDITY`，变了就退回按日期搜索）。
- 库：`com.sun.mail:android-mail` 1.6.7 是 JavaMail 的 Android 构建，最低 API 19，配套 `android-activation` [2][3]。它的继任者 Eclipse Angus Mail（2.x，包名 `jakarta.mail`）没有找到 Android 构建。也可以照 `CampusHttp`、`CookieJar` 的做法自己写一个只支持上面几条命令的 IMAP 客户端，但 MIME 解析（多部分、base64、quoted-printable、GBK/GB18030、RFC 2047 头）容易出错，建议用库。接入前要量一下 APK 增加多少。
- 网易 163 邮箱要求客户端先发 IMAP `ID` 命令，否则拒绝选择文件夹。`mail_reader.py` 的注释说科大邮箱是 Coremail 系统，它的代码没有发 `ID`，README 的运行示例里照样登录和搜索成功；我们还是留好发 `ID` 的位置，真机上确认。
- 不考虑用统一身份认证登录网页版再调网页接口：要逆向前端，比 IMAP 脆弱。

### 预筛和正文处理

- 发件人白名单，和群白名单一样：默认“全部”，可以改成“只看勾选的发件人”。列表来自最近读到的发件人，只存地址和名字。
- 去掉引用的历史邮件（“在 … 写道：”“-----原始邮件-----”之后）和签名，避免把旧日期提取出来。
- HTML 用 `:core:campus` 里的 `HtmlText.plain` 的同类实现转纯文本。正文截断到 5000 字左右，和 mail-calendar-bridge 一样，主要是控制 AI 模式的费用；`TaskStore` 本身允许 32000 字。
- 关键词模式下先用 `RuleParser` 预筛，没有日期的邮件不送 AI（mail-calendar-bridge 每封都送）。

### 入库

- 来源写成“邮箱 · <发件人名或地址>”，`receivedAt` 用邮件的 `Date` 头。
- `TriageService.judge(context, 正文, 来源, receivedAt)` → `TaskStore.importParsedNotification`。和通知导入一样，用户删掉的任务同一封邮件不会再导入。
- 已处理邮件记 `Message-ID`（没有时用 UID + UIDVALIDITY），重复同步不再判断。

### 隐私

- 默认用关键词规则，邮件不出手机。选了 AI 接口或 Jev 时，邮件正文会发给用户自己配置的服务。邮件里可能有成绩、证件号、联系方式，第一次开启邮箱同步且识别方式不是关键词时，要明确提示。
- 授权码用 Keystore 加密保存（`SecretStore`），不写日志。识别记录只存标题和来源，不存正文，和现在一样。

### 代码位置和测试

- 新模块 `:core:mail`（纯 Kotlin/JVM）：`MailClient`、`MailMessage`、正文清理。测试用本地假 IMAP 服务器，和 `FakeCampusServer` 一样；可以用 GreenMail，也可以手写一个只回放固定会话的服务器。
- 应用：`feature/mail/`，设置页加“邮箱”（地址、授权码、发件人白名单、立即同步、最近一次同步结果），`MailRepository` 跟 `CampusRepository` 一样单线程同步。
- 真机：用真实科大邮箱验证登录、只读、中文主题、HTML 邮件和附件跳过。

## 待验证

- 科大邮箱的 IMAP 地址、端口、是否必须用客户端授权码、是否要求 `ID` 命令、校外能否访问。mail-calendar-bridge 的 README 说 GitHub Actions 能连上，说明对公网开放，我们没有核实。
- `com.sun.mail:android-mail` 在 minSdk 26、targetSdk 35、R8 下能否正常工作，APK 增加多少。
- 中文邮件里常见的日期写法 `RuleParser` 能识别多少，需要去标识化的样本。

## 来源

1. mail-calendar-bridge：<https://github.com/TimPetrillo/mail-calendar-bridge>
2. Maven Central，`com.sun.mail:android-mail`：<https://central.sonatype.com/artifact/com.sun.mail/android-mail>
3. Maven Central，`com.sun.mail:android`（Android support for Jakarta Mail）：<https://central.sonatype.com/artifact/com.sun.mail/android>
4. Jakarta Mail API 说明（Angus 是实现，2.x 改用 `jakarta.mail` 包名）：<https://github.com/jakartaee/mail-api/blob/a7f4dcc3f05dd3a5cb44db07ae9f358a7dab0301/www/README.md>
