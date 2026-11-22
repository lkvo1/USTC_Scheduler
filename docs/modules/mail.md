# 邮箱日程

从科大邮箱（Coremail）的收件箱读新邮件，识别里面的任务和截止时间，写进日程。调研和方案对比见 [邮箱日程调研](../third%20party%20techniques/mail-schedule.md)。

## BB 作业回执（0.18.0）

对自动发来的「Submission received」「作业提交回执」等确认邮件，收件箱会记录「BB 作业提交回执，已跳过」。过滤发生在关键词、Jev、AI 和重试队列之前，结合发件人、回执主题与确认信息判断。老师发的作业、退回修改和补交要求仍按所选方式处理。旧版已排队的回执在重试时也会核对。监听邮件应用时，同样检查通知预览。

## 负责什么，不负责什么

- 负责：保存邮箱地址和客户端专用密码；按需同步，只读收件箱；把邮件变成纯文本交给任务识别；记住处理过的邮件。
- 不负责：判断邮件是不是任务（交给 [智能分诊](smart-triage.md) 的 `TriageService`）；保存、去重、日历和提醒（交给 `TaskStore`）；发信、标已读、删除、读附件、读其他文件夹。

## 现在的实现

2026-10-15 写完，0.8.0（2026-10-16）发布。

| 类 | 模块 | 做什么 |
| --- | --- | --- |
| `mail.MailClient` | `:core:mail` | 一次同步：连接、`ID`、`LOGIN`、`EXAMINE INBOX`、`UID SEARCH`、`UID FETCH`，返回新邮件和新的游标 |
| `mail.ImapSession`、`ImapReader` | `:core:mail` | IMAP 命令和响应：带标签的命令、`{n}` 字面量（收发两个方向）、括号列表、`NIL` |
| `mail.Mime` | `:core:mail` | RFC 2047 编码词（按字节拼接同一字符集的相邻编码词）、base64 和 quoted-printable、GBK/GB2312 按 GB18030 解码、从 `BODYSTRUCTURE` 选正文部分 |
| `mail.MailText` | `:core:mail` | HTML 转文本、去掉回复里的引用、去掉转发头和“发自我的 iPhone”、截断到 5000 字、主题放第一行 |
| `mail.TlsConnector` | `:core:mail` | 993 端口直接 TLS，打开主机名校验；应用另外传入 `HttpsURLConnection.getDefaultHostnameVerifier()` 再查一次 |
| `feature.mail.MailRepository` | `:app` | 账号、单线程同步、导入、错误和“密码被拒”状态，`StateFlow<MailState>` |
| `feature.mail.MailImport` | `:app` | 不依赖 Android 的规则：来源标签、任务备注、专用密码去空格、记住的邮件键 |
| `feature.mail.MailAccountActivity` | `:app` | 设置里的“科大邮箱”页；“怎么获取客户端专用密码”弹窗列出网页版里的步骤，可以直接打开 mail.ustc.edu.cn |

没有用 JavaMail（`com.sun.mail:android-mail`）。需要的命令只有六条，自己实现和 `CampusHttp`、`CookieJar` 一样可以对着假服务器测；不用新增依赖和 APK 体积，也省去 R8 规则。

## 流程

```mermaid
sequenceDiagram
    participant UI as 今天 / 日程 / 邮箱页
    participant MR as MailRepository
    participant MC as MailClient
    participant SV as mail.ustc.edu.cn:993
    participant TR as TriageService
    participant TS as TaskStore
    UI->>MR: refresh(force)
    MR->>MC: fetch(账号, 游标, 现在)
    MC->>SV: ID → LOGIN → EXAMINE INBOX
    MC->>SV: UID SEARCH UID n:*（或 SINCE 7 天前）
    MC->>SV: UID FETCH (UID INTERNALDATE ENVELOPE BODYSTRUCTURE)
    MC->>SV: 每封 UID FETCH (BODY.PEEK[正文部分]<0.262144>)
    MC-->>MR: 新邮件（已清理的正文）+ 新游标
    loop 每封没处理过的邮件
        MR->>TR: judge(主题 + 正文, "邮箱 · 发件人", 邮件时间)
        MR->>TS: importParsedNotification(tasks, 文本, 来源)
        MR->>MR: 记下 Message-ID 和识别结果
    end
    MR->>MR: 保存游标，有新任务时发“已提取 N 项待办”通知
```

- 时机：打开“今天”或“日程”页时，距上次同步或上次尝试超过 30 分钟就同步；邮箱页的“立即同步”和保存账号时马上同步。0.13.0 起后台任务每 2 小时也按同样的规则调一次 `refresh(force = false)`，所以应用不打开也会读新邮件；密码被拒后后台不再尝试，见 [通知监听 · 后台任务](notification-listener.md#后台任务0130)。`refresh` 现在返回这次有没有开始同步。
- 范围：第一次和收件箱 `UIDVALIDITY` 变了时，看最近 7 天；之后只看上次最大 UID 之后的邮件。每次最多处理最新的 30 封，更早的跳过，游标照样前移。
- 只读：`EXAMINE` 打开收件箱，正文用 `BODY.PEEK` 取，邮件不会变成已读。只下载选中的正文部分，最多 256 KB；附件（`attachment` 或带文件名的部分）和附带的邮件不下载。
- 正文：优先 text/plain，没有才用 text/html。主题以“Re:”“回复：”“答复：”开头的回复，切掉“-----原始邮件-----”“在 … 写道：”之后的内容和 HTML 里的 blockquote；转发邮件保留全文（学校里转发的通知本身就是内容），只去掉“发件人：”“发送时间：”“收件人：”“抄送：”这几行，免得把发送时间当成截止时间。
- 入库：来源是“邮箱 · 发件人名”（没有名字时用地址），识别的参照时间是邮件的 `Date`，任务备注加“来自邮件《主题》”。`importParsedNotification` 遵守 `ignored_imports`，删掉的任务同一封邮件不会再导入。
- 去重：处理过的邮件按 Message-ID 记最近 500 个（没有 Message-ID 时用 `uid:<UIDVALIDITY>:<UID>`），每处理完一封就保存，换识别方式或游标重置都不会让同一封邮件再判断一次。

## 数据

SharedPreferences `mail`：

| key | 类型 | 用途 |
| --- | --- | --- |
| `address` | String | 规范化后的邮箱地址；只填用户名时补 `@mail.ustc.edu.cn`，只接受 `ustc.edu.cn` 及其子域 |
| `uid_validity`、`last_uid` | long | 游标 |
| `synced_at` | long | 上次成功同步的时间 |
| `error` | String | 上次失败的说明 |
| `auth_failed` | boolean | 服务器拒绝了密码；为真时不自动同步 |
| `keys` | String | 处理过的邮件键，换行分隔，最多 500 个 |
| `log` | String（JSON 数组） | 最近 30 封邮件的发件人、主题、发送时间、导入数和识别说明，不存正文 |

密码在 `SecretStore` 的 `mail_password`（Keystore AES-GCM）。换邮箱地址时清空游标、键和记录；“删除邮箱账号”清空全部，已导入的任务不动。

## 权限和限制

- 密码要用网页版“设置 → 安全设置 → 客户端专用密码”生成的 16 位专用密码。网页版帮助里写着：开启过二次验证或生成过专用密码（即便已经移除）的账号，客户端只能用专用密码登录。网页上的专用密码每 4 位一组显示，输入带空格的形式也会去掉空格。
- 一篇较早的学校安全文章说连续输错密码的地址会被禁止客户端登录（现在是否仍这样没核实），所以服务器回 `NO` 后标记“密码被拒”，不再自动重试，直到用户保存新密码或手动同步。
- 识别方式是 AI 接口或 Jev 时，邮件主题和正文（最多 5000 字）会发给用户配置的服务，邮箱页会写明；关键词规则时邮件不出手机。AI 模式下关键词预筛照常生效，没有日期和任务词的邮件不发送；在任务识别方式里打开“所有通知都交给 AI 判断”后，每封新邮件都发送。
- 邮箱不是用统一身份认证（`id.ustc.edu.cn`）登录的：网页版的登录表单是邮箱自己的账号和密码，页面上另有一个“扫码登录”链接（`passport.ustc.edu.cn/login?service=…/coremail/ustc/cas/casCoremailLogin.jsp&qrcode=true`）。所以应用保存的校园登录凭据不能代替专用密码。

## 测试和验收

- `BbSubmissionReceiptTest` 覆盖中英文提交回执、包含截止时间的回执、老师的回复和要求重新提交的邮件。
- 原有 `:core:mail` 20 条：`MailClientTest` 9 条对着 `FakeImapServer`（欢迎语、能力列表、登录失败的文字照 2026-10-15 探测到的真实服务器写）测只读、增量、`UIDVALIDITY` 变化、数量上限、密码错误、字面量和转义密码、连接失败、地址规范化；`MimeTest` 6 条；`MailTextTest` 5 条。
- `:app` 的 `MailImportTest` 5 条，包括转发的通知经关键词规则得到 10 月 30 日的任务、回复里引用的旧截止时间不会变成任务。
- 2026-10-15 用 `MailClient` 和 `TlsConnector` 连真实的 `mail.ustc.edu.cn:993`，用不存在的账号登录一次：TLS 握手、`ID`、`LOGIN` 被拒变成 `MailAuthException` 都正常；用证书不符的地址连接在握手时被拒。
- 真实账号登录、真实邮件的解析、真机上的页面和通知都**未验证**，见 [验收状态](../testing/acceptance.md) 的 B18。

## 待定问题

- 发件人白名单（像群白名单那样只看勾选的发件人）没做，广告和订阅邮件也会进识别。
- 是否读收件箱以外的文件夹（比如用户自己用收信规则分进去的文件夹）。
