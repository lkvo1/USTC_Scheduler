# 从邮箱收取日程：调研和融合方案

调研日期：2026-10-13。方法：读了 [mail-calendar-bridge](https://github.com/TimPetrillo/mail-calendar-bridge)（提交 `7927068`，2026-08-31）的 README、`mail_reader.py`、`ddl_extractor.py`、`db.py`、`main.py` 和 GitHub Actions 工作流；查了在 Android 上读邮件可用的 Java 库。想在电脑上直接看科大邮箱 IMAP 服务的欢迎语和能力列表，但本机代理把 `mail.ustc.edu.cn` 解析成了 `198.18.0.155`（代理的虚拟地址），993 端口握手超时，没有拿到结果；平板上没有 `nc`，也没测成。下文关于科大邮箱的服务器参数都来自 mail-calendar-bridge 的 README，**未核实**。

**2026-10-15 补充：** 服务器参数已核实（见下面“2026-10-15 核实”一节），并按本文的方案实现了，实现见 [邮箱日程](../modules/mail.md)。和草案不同的地方：没有用 `android-mail`，自己写了只支持几条命令的 IMAP 客户端；发件人白名单没做。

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

## 2026-10-15 核实

这次本机代理能连上 `mail.ustc.edu.cn:993`（域名仍解析到代理的虚拟地址 `198.18.0.19`）：

- 欢迎语 `* OK Coremail System IMap Server Ready(ustccn[…])`，确认是 Coremail。
- `CAPABILITY`：`IMAP4rev1 XLIST SPECIAL-USE ID LITERAL+ STARTTLS APPENDLIMIT=20971520 UIDPLUS`。支持 `ID`，回 `("name" "Coremail Imap" "vendor" "Mailtech" …)`；没有列出 `AUTH=`，但 `LOGIN` 可用。
- 用不存在的账号 `LOGIN`，回 `NO LOGIN Login error or password error`。
- 证书链：`mail.ustc.edu.cn` ← ZeroSSL RSA DV SSL CA 2 ← Sectigo Public Server Authentication Root R46，服务器还发了 R46 由 USERTrust RSA Certification Authority 交叉签名的证书，老版本 Android 也认。JDK 17 默认信任库握手通过。
- 143 端口的 STARTTLS 没有响应，只用 993。

学校的 [Foxmail 设置说明](https://mail.ustc.edu.cn/notice/foxmail/) 写了：IMAP 服务器 `mail.ustc.edu.cn`，SSL，993；登录名是完整地址（学生 `@mail.ustc.edu.cn`，教工 `@ustc.edu.cn`）；密码填网页版“设置 → 安全设置 → 客户端专用密码”生成的 16 位专用密码，只在生成时显示一次，最多 6 个，显示时每 4 位一个空格、输入时不带空格。网页版帮助的“客户端设置”页（`/coremail/help/clientoption.jsp?locale=zh_CN`）另有特别提醒：一旦开启二次验证，或者生成过客户端专用密码（即便已经移除），客户端都要用专用密码才能登录。另外，一篇较早的安全文章说学校对连续输错密码的地址禁止 POP/IMAP/SMTP 登录、时间逐步变长，现在是否仍这样没有核实；实现上按会封禁处理，密码被拒后不自动重试。

网页版的登录表单是邮箱自己的账号和密码（字段 `uid`、`password`、`domain`，域名可选 `ustc.edu.cn`、`mail.ustc.edu.cn`、`ah.edu.cn`）。页面上另有一个“扫码登录”链接，指向 `passport.ustc.edu.cn/login?service=https://mail.ustc.edu.cn/coremail/ustc/cas/casCoremailLogin.jsp&qrcode=true`。邮箱不是用统一身份认证（`id.ustc.edu.cn`）登录的，应用保存的校园登录凭据用不上。（10-15 的初稿把这个链接当成了统一身份认证登录，依据只是 `passport.ustc.edu.cn` 把一个不带 `qrcode` 的请求 302 到了 `id.ustc.edu.cn`，10-16 经用户指出后更正。）

## 待验证

- 用真实账号和客户端专用密码登录，以及普通邮箱密码在没开二次验证的账号上能否登录。地址、端口、`ID` 已在 2026-10-15 核实，那次经本机代理连接，出口在哪不确定；校外能否直连仍只有 mail-calendar-bridge 的 README 作依据。
- 中文邮件里常见的日期写法 `RuleParser` 能识别多少，需要去标识化的样本。

## 来源

1. mail-calendar-bridge：<https://github.com/TimPetrillo/mail-calendar-bridge>
2. Maven Central，`com.sun.mail:android-mail`：<https://central.sonatype.com/artifact/com.sun.mail/android-mail>
3. Maven Central，`com.sun.mail:android`（Android support for Jakarta Mail）：<https://central.sonatype.com/artifact/com.sun.mail/android>
4. Jakarta Mail API 说明（Angus 是实现，2.x 改用 `jakarta.mail` 包名）：<https://github.com/jakartaee/mail-api/blob/a7f4dcc3f05dd3a5cb44db07ae9f358a7dab0301/www/README.md>
