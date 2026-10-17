# pyustc 与 USTC 统一身份认证调研

调研日期：2026-10-09。仓库 <https://github.com/USTC-XeF2/pyustc>，版本 1.2.1，最后一次提交 2026-09-12。

## 它是什么

一个 Python 库，封装了科大几个网络服务的登录和常用接口。要求 Python 3.11 以上，依赖 `httpx`（异步 HTTP）、`pycryptodome`（AES）和 `ua-generator`，MIT 协议。

| 模块 | 服务 | 能做什么 |
| --- | --- | --- |
| `cas` | 统一身份认证 `id.ustc.edu.cn` | 账号密码登录、保存和加载登录令牌、获取用户信息、为其他服务换取 ticket |
| `eams` | 教务系统 `jw.ustc.edu.cn` | 当前教学周、课表、成绩、选课、调课 |
| `young` | 第二课堂 `young.ustc.edu.cn` | 第二课堂活动查询和管理 |
| `venue_booking` | 体育场馆预约 | 场馆查询、空闲时段、个人订单 |

它不包括 BB 平台（Blackboard）、考试安排、科大邮箱和研究生系统。这些要自己调研。

## 统一身份认证的登录流程

以下按 `src/pyustc/cas/client.py` 整理：

1. `GET https://id.ustc.edu.cn/cas/login`，从页面里取两个值：`<p id="login-croypto">` 里是 Base64 编码的 AES 密钥，`<p id="login-page-flowkey">` 里是本次登录流程的 key。
2. 用这把密钥做 AES-ECB、PKCS7 填充，加密密码，也加密字符串 `{}` 作为 `captcha_payload`，结果再 Base64。
3. `POST /cas/login`，表单字段：`type=UsernamePassword`、`_eventId=submit`、`croypto=<密钥>`、`username`、`password=<密文>`、`captcha_payload=<密文>`、`execution=<flowkey>`。
4. 返回重定向表示成功；否则从页面 `#login-error-msg` 里读错误信息。
5. 登录成功后 Cookie `SOURCEID_TGC` 就是登录凭据。pyustc 把它和 domain 存成 JSON，下次直接设置这个 Cookie；访问 `/cas/login` 能被重定向就说明还有效，失效时可以退回密码登录。
6. 访问其他服务时，`GET /cas/login?service=<服务的回调地址>`，不跟随重定向，从 `Location` 里取 `ticket` 参数。

教务系统的登录：用上面的方法拿 `service=https://jw.ustc.edu.cn/ucas-sso/login` 的 ticket，再 `GET https://jw.ustc.edu.cn/ucas-sso/login?ticket=...`，最终落到 `home` 页面即成功。之后：

- `GET /for-std/course-table`：跳转后的 URL 最后一段是学生内部 ID，页面里的 `<option>` 列出各学期及其 ID，带 `selected` 的是当前学期。
- `GET /home/get-current-teach-week`：返回 `{"weekIndex": N}`。
- `GET /for-std/course-table/semester/{学期ID}/print-data/{学生ID}?weekIndex=N`：返回 JSON，课表在 `studentTableVm` 下，课程含代码、名称、地点、星期、教师、节次和起止时间。

`captcha_payload` 字段说明认证系统有验证码机制。pyustc 目前直接发空对象能登录，但学校随时可能对新设备或异常登录要求验证码或二次验证。这一点要在真机上实测。

## 移植到安卓的几种方式

pyustc 是 Python 写的，不能直接放进 APK。可选方案：

| 方案 | 做法 | 优点 | 问题 |
| --- | --- | --- | --- |
| A. WebView 登录取 Cookie | 在应用内 WebView 打开 `id.ustc.edu.cn` 登录页，用户自己输入账号密码、处理验证码，登录后从 `CookieManager` 读 `SOURCEID_TGC` | 应用不经手密码；验证码和二次验证天然支持；学校改登录页也不怕 | 凭据过期后要用户重新登录一次 |
| B. 用 Java/Kotlin 重写登录 | 按上面的流程用 OkHttp 和 `javax.crypto`（`AES/ECB/PKCS5Padding`，对 AES 与 PKCS7 等价）实现 | 可以后台自动续期 | 要保存密码；遇到验证码就失败；登录页改版就要跟着改 |
| C. 把 Python 打包进 APK（Chaquopy） | 直接调用 pyustc | 复用现成代码 | APK 增大不少；要兼容 Python 3.11 和异步 httpx；构建链变复杂 |
| D. 自建服务器跑 pyustc | 手机把账号交给服务器 | 手机端最简单 | 用户密码要交给第三方服务器，隐私和合规风险最大，不考虑 |

建议以 A 为主：登录交给 WebView，应用只保存 `SOURCEID_TGC`（用 Android Keystore 加密）。之后的 ticket 换取和教务接口调用用 Kotlin/Java 的 HTTP 客户端实现，pyustc 作为对照参考。B 可以作为可选的“记住密码自动续期”，默认关闭。开发时在电脑上用 pyustc 跑同样的接口，对比返回数据，方便排查安卓端的问题。

2026-10-17：B 已实现为账号页的“过期后自动重新登录”（`CasLogin`，见 [校园账号与数据源](../modules/ustc-sources.md)）。当天核对：登录页仍有 `login-croypto` 和 `login-page-flowkey`；用不存在的学号提交，学校回 HTTP 401，错误不在 `<p>` 字段里，而在 `<div id="login-error-msg"><span>用户名或密码错误</span></div>`，`login-error-code` 是空的。

## 还需要调研的数据源

| 数据 | 可能的来源 | 状态 |
| --- | --- | --- |
| 考试安排 | 教务系统学生端的考试页面 | pyustc 没有实现。2026-10-13 补充：Life@USTC 和 DailyNic 都读 `/for-std/exam-arrange` 页面里的 `#exams` 表，已按此接入，见 [校园账号与数据源](../modules/ustc-sources.md) |
| BB 作业、公告 | BB 平台（Blackboard Learn） | pyustc 没有实现。Blackboard 官方 REST API 需要学校注册应用密钥，学生端大概率只能在 CAS 登录后解析网页，需要实测 |
| 研究生课表、科研课题 | 研究生系统、导师或课题组的群消息 | 没有统一接口，先靠群消息和手动录入 |
| 邮件通知 | 科大邮箱（是否开放 IMAP 需确认） | 可作为后续扩展 |

## 使用约束

- 只用用户本人的账号，只读自己的数据。
- 控制请求频率：课表每天同步一次就够，作业和考试几小时一次，手动下拉刷新另算。
- 凭据只存在手机上，加密保存，不上传，不写日志。
- 学校接口没有公开承诺，随时可能变化。每个数据源都要有失败提示，不能因为一个源坏了让整个应用不可用。
