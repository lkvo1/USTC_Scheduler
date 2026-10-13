# USTC Scheduler · 蜗壳日程

给科大学生用的 Android 日程助手。作业、考试、组会和活动通知散落在 QQ/微信群、教务系统和 BB 平台里，蜗壳日程把它们收到一处，判断哪些要紧，自动写进日历、设好提醒，每天早上给出今日计划，晚上给出复盘和明日安排。

当前代码是 0.7.0（versionCode 13），Kotlin 为主、Java 为辅：新功能和界面用 Kotlin 加 Jetpack Compose，规则和平台类仍保留 Java。最低 Android 8.0（API 26），目标 API 35。现已接入统一身份认证、教务、第二课堂和 BB，0.6.0 新增助教管理系统的课程、工作安排和截止提醒，0.7.0 新增应用内更新并开始用 release 签名发布。0.1.5 在 P780（Android 11）上做过完整的真机验证；0.2.0 在华为 MatePad Pro（HarmonyOS 4.2）上跑过一轮真机回归，群白名单也在那台设备上用合成通知验证过。这些是对应旧版本的验证记录，0.6.1 已在小米手机用真实账号验证助教独立同步，约 3.3 秒完成；工作明细和提醒送达仍需逐项核对。计划见 [plan.md](plan.md)。

## 现在能做什么

| 功能 | 说明 |
| --- | --- |
| 群通知提取 | 监听 QQ、微信发出的系统通知，识别任务和中文日期，按来源、标题、原文和截止时间去重。删掉的自动任务不会被同一通知再次导入。0.2.0 起可以只勾选需要的群；0.5.0 起可以在“监听的应用”里加入 QQ、微信以外的任何应用；0.4.0 起可以在“任务识别方式”里选关键词规则（可自定义词表和日期正则）、AI 接口（OpenAI 兼容 / Anthropic / Gemini）或 Jev 判断模型 |
| 校园数据 | 通过统一身份认证同步教务课表、教学周、第二课堂活动和 BB 作业；BB 作业可生成待办及提醒 |
| 助教管理 | 0.6.0：复用校园账号，读取本学期已录用课程、岗位要求和周/月汇报；从未读通知与公告中提取有日期的任务。没有明确截止的汇报先放入待确认，可手动设置提醒。入口在“设置 → 助教管理”，同步默认关闭；0.6.1 起独立同步并显示阶段，不再等待课表与 BB |
| 手动录入 | 新建、编辑、完成、恢复、删除；支持粘贴、系统分享和选中文字后处理，保存前先预览 |
| 日历与提醒 | 授权后建立独立的“蜗壳日程”本地日历；应用自己的提醒默认提前 15 分钟；开机、升级、改时间后自动恢复 |
| 每日安排 | 默认 08:00 推送今日计划，21:00 推送复盘和明日计划，时刻可调；复盘按实际标记的完成时间统计 |
| 沟通辅助 | 应用内分析一段聊天文字；可选在 QQ/微信聊天页显示浮层，读取当前可见文字，给出可能意图、紧急线索、建议和回复参考，只复制，不代发 |
| 可选云分析 | 用户自己配置兼容 Chat Completions 的 HTTPS 服务。默认关闭；只开云服务时要手动上传，再开实时建议才会自动分析聊天页 |
| 应用内更新 | 0.7.0 起每次打开检查新版本，弹窗说明新增内容，可以以后再说或跳过这个版本；安全更新和大版本必须更新。安装包和更新说明都经过签名校验，系统安装器会再核对 APK 签名 |

每日安排和默认的沟通分析是本地规则。通知提取默认也是本地关键词规则，只有在设置里换成 AI 接口或 Jev 并填了密钥后才会调用外部服务。

真实环境下已经验证过的：QQ 9.3.60 上一条真实群通知自动变成任务并写入日历（0.1.4），QQ 聊天页浮层读到正文（0.1.5），默认 08:00 早间通知实际送达，0.2.0 的各项真机检查在鸿蒙平板上通过。真实微信、真实云模型和默认 21:00 还没有验证。完整情况见 [验收状态](docs/testing/acceptance.md)。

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

./gradlew :core:rules:test :app:testDebugUnitTest   # 单元测试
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

1. 打开“今天”页，可以先用“记录任务”或“粘贴通知”离线试用。
2. 在“设置 → 读取群通知”里打开系统通知使用权，并开启“自动提取通知中的任务”。用下方的入口检查 QQ/微信的系统通知总开关和“普通消息”频道；QQ 客户端里“设置 → 消息通知”的“系统消息通知”和“通知显示消息预览”也要打开，群消息才会以带正文的通知出现。不需要扫码登录 QQ/微信，也不影响电脑端登录。
3. 打开“系统日历”并授予读写权限，已有任务会补写进日历。
4. 打开“日程与每日提醒”。Android 13 以上要给通知权限；Android 12 以上想准点提醒还要打开“准时提醒”特殊权限。省电设置可能影响后台提醒，可以从设置页进入系统设置调整。
5. 需要聊天浮层时，打开“显示聊天辅助入口”，并在系统里启用本应用的无障碍服务。进入 QQ/微信聊天页后出现入口：点击分析，拖动换位置，长按收起状态的入口关闭。
6. 在“设置 → 校园账号”完成统一身份认证。需要助教课程与工作安排时，进入“设置 → 助教管理”，开启“同步助教管理系统”；已经登录校园账号就直接复用登录状态。没有明确期限的工作可点“查看待办与设置提醒”补充时间，后续无日期同步会保留手动设置。

华为、荣耀设备还要在“设置 → 应用和服务 → 应用启动管理”里把蜗壳日程改成手动管理，打开自启动、关联启动和后台活动。不改的话，应用退到后台被回收后系统会停掉通知读取。华为默认也关掉侧载应用的通知，要在应用信息的“通知管理”里打开“允许通知”，否则提醒发不出来。

这些权限都可以不给：不读通知也能手动记录和粘贴，不给日历权限任务也保存在应用里。

## 配置云模型（可选）

在“设置 → 配置模型服务”填写 HTTPS 地址（完整的 `/chat/completions` 地址或服务基础地址都行）、模型名称和 API 密钥。应用不带任何账号或免费额度。

“启用云模型服务”和“聊天界面实时云建议”默认都关闭。只开前者时，需要在“收件箱”页或浮层里主动点击上传。两个都开、配置完整、聊天浮层也开着时，QQ/微信当前可见的文字稳定 3 秒后自动分析，两次自动请求至少隔 30 秒，同一片段不重复上传。

上传的只有当前可见的文字，不会读完整聊天记录，也不会自动发送回复。关闭开关或离开聊天页会取消未完成的请求，但已经发出的内容撤不回来，服务商可能按用量计费。

## 已知限制

- 系统通知不等于聊天记录。群免打扰、正文隐藏、消息折叠、正在前台聊天时可能拿不到正文；历史消息、语音、图片和附件都读不到。
- 日期提取是规则。有日期没时刻时暂按 23:59，并在备注里说明；缺日期、日期无效、重复周期或时间有歧义时标为“待确认”。群通知中的延期消息不会自动改掉旧任务。
- 助教管理只读取学生身份可见的数据，不提交周/月报、不申请或审批岗位。周报“汇报日”和月报“月份”不作为截止日期；通知中的期限仍需核对原文。真实助教账号的登录、数据字段和权限尚待验证，详见 [助教管理模块](docs/modules/teaching-assistant.md)。
- 浮层依赖 QQ/微信的无障碍节点，客户端改版可能失效；这时仍可以在应用里粘贴文字分析。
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
| [docs/third party techniques/](docs/third%20party%20techniques/) | Jev 判断模型、pyustc 调研 |
| [docs/testing/](docs/testing/) | 验收状态、测试和真机检查手册 |
| [docs/log/](docs/log/README.md) | 按日期的开发日志 |

## 代码结构

```
app/src/main/java/cn/edu/ustc/scheduler/   主应用的 Java 部分：旧界面、任务存储、通知、日历、提醒、聊天浮层
app/src/main/kotlin/cn/edu/ustc/scheduler/ 主应用的 Kotlin 部分：新功能和 Compose 页面（如 feature/groups 群白名单）
core/rules/                                纯 Java 规则：任务提取、每日安排、沟通规则，可在电脑上直接测试
core/designsystem/                         Compose 主题和通用组件
app/src/debug/                             只在 debug 构建里的真机检查
fixture/                                   测试用的通知和聊天页应用
tests/、scripts/                           单元测试和真机检查脚本
```
