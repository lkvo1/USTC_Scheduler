# USTC Scheduler · 蜗壳日程

给科大学生用的 Android 日程助手。作业、考试、组会和活动通知散落在 QQ/微信群、教务系统和 BB 平台里，蜗壳日程把它们收到一处，判断哪些要紧，自动写进日历、设好截止提醒。

当前版本是 0.15.0（versionCode 25，2026-11-19 发布）。Kotlin 为主、Java 为辅：界面全部是 Jetpack Compose（Material 3，“蜗壳 · 生长纹”配色），中文日期规则和任务存储、日历、提醒几个平台类仍是 Java。最低 Android 8.0（API 26），目标 API 35。0.7.0 起用 release 签名，经应用内更新发布，每一版加了什么见 `release/releases.json` 和 [开发日志](docs/log/README.md)。

各版本的主要内容：0.2.0 群白名单；0.3.0 统一身份认证、教务课表和第二课堂；0.4.0 任务识别方式（关键词规则 / AI 接口 / Jev）；0.5.0 BB 作业和任意应用的通知；0.6.0 助教管理；0.7.0 应用内更新；0.7.4 考试安排；0.8.0 科大邮箱和“心情与休息”；0.9.0 统一身份认证过期后自动重新登录，删掉聊天辅助；0.10.0 粘贴和分享的文字也按识别方式判断；0.11.0 界面按 Material 3 重新设计；0.12.0 重复任务和导入去重；0.13.0 不打开应用也定时同步、自动重连通知读取；0.14.0 把手动记录、重复任务和文字分析合并到“记录任务”；0.15.0 支持图片文字识别、BB 公告与资料下载、第二课堂日历同步，并移除早晚计划推送。

验证情况：0.1.5 在 P780（Android 11）上做过完整的真机验证；0.2.0 在华为 MatePad Pro（HarmonyOS 4.2）上跑过一轮真机回归；统一身份认证、课表和 BB 作业在 MatePad Pro 上用真实账号验证过；Compose 版的四个页签在 Xiaomi Pad 8 上跑过 `ui` 检查；0.6.1 在小米手机上用真实账号跑通了助教同步。0.7.1 以后的改动大多只在 JVM 单元测试和两台 Android 15 模拟器上验证过，真机和真实账号还没有逐项核对，见 [验收状态](docs/testing/acceptance.md)。计划和进展见 [plan.md](plan.md)。

## 现在能做什么

| 功能 | 说明 |
| --- | --- |
| 群通知提取 | 监听 QQ、微信发出的系统通知，识别任务和中文日期，按来源、标题、原文和截止时间去重。删掉的自动任务不会被同一通知再次导入。0.2.0 起可以只勾选需要的群；0.5.0 起可以在“监听的应用”里加入 QQ、微信以外的任何应用；0.4.0 起可以在“任务识别方式”里选关键词规则（可自定义词表和日期正则）、AI 接口（OpenAI 兼容 / Anthropic / Gemini）或 Jev 判断模型，0.10.0 起可以把所有通知都交给 AI 判断 |
| 校园数据 | 通过统一身份认证同步教务课表、教学周、考试安排（0.7.4）、第二课堂活动和 BB 作业；考试和 BB 作业会生成待办及提醒；已报名的第二课堂活动可按实际时段和地点写入日历。登录后可按课程查看 BB 公告和下载课件、作业附件。开发中的「课程」栏目支持按提交状态查看作业、阅读成绩和反馈，以及内置 PDF、Word 和幻灯片阅读器。0.9.0 起可以保存学号密码，登录凭据过期后在后台自动重新登录（默认关闭） |
| 科大邮箱 | 0.8.0：用客户端专用密码以 IMAP 只读方式读收件箱，新邮件交给任务识别方式，识别出的任务写进日程。不标已读、不删邮件 |
| 助教管理 | 0.6.0：复用校园账号，读取本学期已录用课程、岗位要求和周/月汇报；从未读通知与公告中提取有日期的任务。没有明确截止的汇报先放入待确认，可手动设置提醒。入口在“设置 → 助教管理”，同步默认关闭；0.6.1 起独立同步并显示阶段，不再等待课表与 BB |
| 手动录入 | 新建、编辑、完成、恢复、删除；支持粘贴、系统分享和选中文字，0.10.0 起按任务识别方式判断，保存前先预览。0.12.0 起新识别的任务和已有任务同名同时间时不再保存 |
| 重复任务 | 0.12.0：一句话记下每周固定的事（“这学期每周一上午9:45交电磁学C作业”），识别星期、时刻、每两周或单双周和结束日期，每一次自动变成普通日程，只提前建最近一次 |
| 日历与提醒 | 授权后建立独立的“蜗壳日程”本地日历；应用自己的提醒默认提前 15 分钟；开机、升级、改时间后自动恢复 |
| 图片识别 | 配置视觉模型后，可在“记录任务”中手动选图。自动识别通知图片默认关闭，开启后会将监听范围内的通知图片发送到所选服务 |
| 后台运行 | 0.13.0：有网络时每 2 小时左右运行一次后台任务，检查科大邮箱，距上次超过 6 小时就同步 BB、课表和考试，并把断开的通知读取重新连上。设置里的“后台运行”可以申请不受电池优化限制，并按手机品牌说明去哪里开自启动 |
| 心情与休息 | 0.8.0 发布，真机未验证。设置里的“心情与休息”：找人聊聊（科大心理中心、12356）、一分钟呼吸和 5-4-3-2-1、可选的心情签到和晚间签到问题、心情记录的导出和删除。过了截止的任务默认写“昨天 23:59 截止”，点开可以直接改时间或标成已交。可选的首页本周负荷（只和自己过去四周比）、任务详情里的“先做一小步”、每周过一遍的担心清单、去向规划（三种五年、这个月的小实验、关键日期）；配了 AI 接口时可以让 AI 拆步骤、理一理担心。心情记录、担心和去向规划只存在手机上，文字加密，不上传。见 [情绪支持与压力疏导](docs/modules/wellbeing.md) |
| 应用内更新 | 0.7.0 起每次打开检查新版本，弹窗说明新增内容，可以以后再说或跳过这个版本；安全更新和大版本必须更新。安装包和更新说明都经过签名校验，系统安装器会再核对 APK 签名 |

通知文字提取默认使用本机关键词规则。选择 AI 接口或 Jev 后，文字会交给配置的服务判断。图片识别独立配置，选图发送或开启自动识别后，图片会交给所选视觉模型转录。

真实环境下已经验证过的：QQ 9.3.60 上一条真实群通知自动变成任务并写入日历（0.1.4），默认 08:00 早间通知实际送达，0.2.0 的各项真机检查在鸿蒙平板上通过。真实微信通知仍待验证。完整情况见 [验收状态](docs/testing/acceptance.md)。

## 构建

需要：

- JDK 17 或更高（字节码目标是 17，JDK 23 也能运行 Gradle）。
- Android SDK：Platform 35、Build Tools 35.0.0、Platform Tools。
- 仓库放在纯英文路径下。Android Gradle Plugin 在 Windows 上遇到中文路径会拒绝构建，可以放到 `D:\USTC_Scheduler` 这样的位置。

工具链版本：Gradle 8.11.1（Wrapper 自动下载），Android Gradle Plugin 8.9.2，Kotlin 2.1.21，Compose BOM 2025.05.00。依赖版本统一写在 `gradle/libs.versions.toml`。第一次构建要下载 Gradle 和依赖，需要几分钟。

可以直接用 Android Studio 打开，也可以在命令行构建：

```bash
# 指向 Android SDK；local.properties 不提交。Windows 上写正斜杠，例如 sdk.dir=D:/Android/Sdk
printf 'sdk.dir=/absolute/path/to/android-sdk\n' > local.properties

# 全部 JVM 单元测试（0.13.0 时共 289 个）
./gradlew :core:rules:test :core:campus:test :core:triage:test :core:mail:test :core:update:test :tools:update-publisher:test :app:testDebugUnitTest
./gradlew :app:assembleDebug                         # 构建主应用
```

产物在 `app/build/outputs/apk/debug/app-debug.apk`。`./gradlew assembleDebug` 会同时构建测试用的 `fixture` 应用。Windows 上用 `gradlew.bat`。

安装到已开启 USB 调试的手机：

```bash
adb install -r app/build/outputs/apk/debug/app-debug.apk
adb shell am start -n cn.edu.ustc.scheduler/.MainActivity
```

0.7.0 起正式版用 release 签名，通过应用内更新发布：密钥放在仓库外，`local.properties` 里的 `releaseSigning=` 指向它，没有时 `assembleRelease` 产出未签名的包。发布一个新版本是 `bash scripts/publish-update.sh`，步骤见 [应用内更新](docs/modules/app-update.md)。0.6.1 及以前都是 debug 签名，升到 0.7.0 要先卸载一次。各版本 APK 的校验值见 [开发日志](docs/log/README.md)。

## 第一次使用

1. 在“今天”或“日程”点右下角的加号打开“记录任务”。默认手动填写，打开“重复任务”可设置每周安排。顶部切到“AI 分析”可输入一句话，预览后保存。识别方式默认使用本机规则，也可配置 AI 服务。
2. 在“设置 → 读取群通知”里打开系统通知使用权，并开启“自动提取通知中的任务”。用下方的入口检查 QQ/微信的系统通知总开关和“普通消息”频道；QQ 客户端里“设置 → 消息通知”的“系统消息通知”和“通知显示消息预览”也要打开，群消息才会以带正文的通知出现。不需要扫码登录 QQ/微信，也不影响电脑端登录。
3. 打开“系统日历”并授予读写权限，已有任务会补写进日历。
4. 打开“日程与每日提醒”。Android 13 以上要给通知权限；Android 12 以上想准点提醒还要打开“准时提醒”特殊权限。省电设置可能影响后台提醒，可以从设置页进入系统设置调整。
5. 在“设置 → 校园账号”完成统一身份认证。需要助教课程与工作安排时，进入“设置 → 助教管理”，开启“同步助教管理系统”；已经登录校园账号就直接复用登录状态。没有明确期限的工作可以点开它补充时间，后续无日期同步会保留手动设置。
6. 想从邮件里收日程，在“设置 → 科大邮箱”填邮箱地址和客户端专用密码（邮箱网页版“设置 → 安全设置 → 客户端专用密码”生成）。
7. 在“设置 → 后台运行”点“不受电池优化限制”，再按下面的说明打开自启动，应用不打开时也能定时同步、重连通知读取。

华为、荣耀设备还要在“设置 → 应用和服务 → 应用启动管理”里把蜗壳日程改成手动管理，打开自启动、关联启动和后台活动。不改的话，应用退到后台被回收后系统会停掉通知读取。华为默认也关掉侧载应用的通知，要在应用信息的“通知管理”里打开“允许通知”，否则提醒发不出来。小米、OPPO、vivo、三星的做法，设置页“后台运行”分组会按本机品牌写出来。

这些权限都可以不给：不读通知也能手动记录和粘贴，不给日历权限任务也保存在应用里。

## 已知限制

- 系统通知不等于聊天记录。群免打扰、正文隐藏、消息折叠、正在前台聊天时可能拿不到正文；历史消息、语音、图片和附件都读不到。免打扰群的可行做法见 [免打扰群聊调研](docs/third%20party%20techniques/muted-group-messages.md)。
- 日期提取是规则。有日期没时刻时暂按 23:59，并在备注里说明；缺日期、日期无效、重复周期或时间有歧义时标为“待确认”。群通知中的延期消息不会自动改掉旧任务。
- 助教管理只读取学生身份可见的数据，不提交周/月报、不申请或审批岗位。周报“汇报日”和月报“月份”不作为截止日期；通知中的期限仍需核对原文。真实助教账号的登录、数据字段和权限尚待验证，详见 [助教管理模块](docs/modules/teaching-assistant.md)。
- 应用提醒和系统日历提醒是两套渠道，可能各响一次。日历是单向同步，系统日历里的修改不会回写。
- 数据只在本机，没有云同步，卸载前请自行备份。

## 文档

| 文档 | 内容 |
| --- | --- |
| [plan.md](plan.md) | 产品目标、现状差距、开发路线和建议 |
| [docs/architecture/current-architecture.md](docs/architecture/current-architecture.md) | 现在的代码结构、数据、规则和平台集成 |
| [docs/architecture/target-architecture.md](docs/architecture/target-architecture.md) | 下一阶段的架构设计 |
| [docs/architecture/kotlin-migration.md](docs/architecture/kotlin-migration.md) | Kotlin 迁移方案和步骤 |
| [docs/modules/](docs/modules/README.md) | 各功能模块的设计 |
| [docs/third party techniques/](docs/third%20party%20techniques/) | Jev 判断模型、pyustc、BB 作业、免打扰群聊消息获取、邮箱日程的调研 |
| [docs/testing/](docs/testing/) | 验收状态、测试和真机检查手册 |
| [docs/log/](docs/log/README.md) | 按日期的开发日志 |
| [docs/presentations/](docs/presentations/) | 余庆杯答辩用的 Beamer 幻灯片（`midterm/` 中期，`final/` 决赛模板） |

## 代码结构

```
app/src/main/java/cn/edu/ustc/scheduler/   主应用的 Java 部分：MainActivity（导航）、任务存储、通知监听、日历、提醒
app/src/main/kotlin/cn/edu/ustc/scheduler/ 主应用的 Kotlin 部分：feature/ 下按功能分包的 Compose 页面和逻辑
core/rules/                                纯 Java 规则：任务提取、待办排序，可在电脑上直接测试
core/campus/                               统一身份认证、教务、考试、第二课堂、BB（纯 Kotlin）
core/triage/                               任务识别：关键词规则、AI 接口、Jev（纯 Kotlin）
core/mail/                                 只读 IMAP 读科大邮箱（纯 Kotlin）
core/update/                               应用内更新的签名清单、强制规则和下载校验（纯 Kotlin）
core/designsystem/                         Compose 主题和通用组件
tools/update-publisher/                    发布更新用的桌面工具，不进 APK
app/src/debug/                             只在 debug 构建里的真机检查
fixture/                                   发合成通知的测试应用
tests/、scripts/                           真机检查脚本和它们自己的测试、发布脚本
```
