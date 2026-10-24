# Kotlin 迁移方案

把现在的纯 Java 工程改成以 Kotlin 为主、Java 为辅。新代码一律用 Kotlin；已经测得很扎实的纯 Java 规则类保留为 Java，放进独立模块，由 Kotlin 调用。

各功能模块的设计见 [模块文档](../modules/README.md)，迁移后的整体形态见 [目标架构](target-architecture.md)。

## 原则

1. 不推倒重来。每一步之后应用都能编译、安装、通过现有测试。
2. 新功能直接写 Kotlin。旧 Java 类只在要大改它的时候才转成 Kotlin，不为转换而转换。
3. 纯逻辑和 Android 分开。`RuleParser`、`DailyPlanner` 不依赖 Android，放进纯 JVM 模块，电脑上几秒就能测完。
4. 界面层整体换成 Jetpack Compose。旧的 `MainActivity` 在新首页完成前继续可用，真机 UI 检查（`UiChecks`）在切换入口时一起改写。
5. 模块只在边界清楚、能带来好处的地方拆。学生团队维护不了二十个 Gradle 模块，先从三个开始。

## Java 和 Kotlin 的分工

| 用 Kotlin | 保留 Java |
| --- | --- |
| 全部 Compose 界面和设计系统 | `RuleParser`、`DailyPlanner`、`Task`（`:core:rules`） |
| 新功能：群白名单、统一身份认证、教务和 BB 同步、Jev 客户端、收件箱 | `TaskStore`、`CalendarBridge`、`ReminderScheduler`、`ReminderReceiver`、`BootReceiver`，等迁到 Room 时再改写 |
| Room 实体和 DAO、Repository、WorkManager 任务 | `MessageListener`，等对应模块重构时再改写 |
| 新的单元测试 | debug 真机检查类和 fixture（它们本身是测试资产，改写收益低） |

### 互相调用的约定

- Kotlin 给 Java 调的入口用 `object` 加 `@JvmStatic`，或者普通类加 `@JvmOverloads`，Java 侧不用写 `INSTANCE`。
- Kotlin 不暴露 `suspend` 函数给 Java。需要给 Java 用的地方另写一个阻塞版本或回调版本。
- Java 类新增或修改的公开方法加 `androidx.annotation.NonNull` / `Nullable`，Kotlin 才能得到正确的空安全类型。
- 包名保持 `cn.edu.ustc.scheduler`，新代码按功能分子包：`feature.groups`、`feature.home`、`source.cas`、`triage.jev`、`ui.theme` 等。
- `:core:rules` 和 `:app` 用同一个包名。Java 的包级访问在两个模块之间仍然有效（不使用 JPMS），跨模块用到的包级字段不用改可见性（2026-10-16 删掉 `LiveCloudThrottle` 后已经没有这种用法）。

## 模块划分

```mermaid
flowchart TB
    app[":app<br/>Kotlin + Java<br/>Activity、Service、Receiver、Compose 页面"]
    rules[":core:rules<br/>纯 Java，JVM 库<br/>Task、RuleParser、DailyPlanner"]
    ds[":core:designsystem<br/>Kotlin + Compose<br/>主题、颜色、字体、通用组件"]
    fixture[":fixture<br/>Java，测试应用"]
    data[":core:data（以后）<br/>Room、Repository"]
    net[":core:network（以后）<br/>OkHttp、JevClient"]
    app --> rules
    app --> ds
    app -.-> data
    app -.-> net
    data -.-> rules
```

| 模块 | 类型 | 语言 | 现在 |
| --- | --- | --- | --- |
| `:app` | Android application | Kotlin 为主，旧 Java 类暂留 | 已有，本次加入 Kotlin 和 Compose |
| `:core:rules` | `java-library`（纯 JVM） | Java | 本次从 `:app` 抽出 |
| `:core:designsystem` | Android library | Kotlin | 本次新建 |
| `:fixture` | Android application | Java | 不变 |
| `:core:data` | Android library | Kotlin | Room 迁移时新建 |
| `:core:network` | Android library | Kotlin | 接入 Jev、统一身份认证时新建 |

功能页面（首页、日程、收件箱、设置）先放在 `:app` 的子包里，等某个功能足够大再拆成 `:feature:*` 模块。

## 构建系统

- 构建脚本从 Groovy 改成 Kotlin DSL（`*.gradle.kts`），依赖版本统一写在 `gradle/libs.versions.toml`。
- 保持 Gradle 8.11.1、Android Gradle Plugin 8.9.2、compileSdk/targetSdk 35、minSdk 26，这些是已经在真机上验证过的组合。
- `gradle.properties` 打开 `android.useAndroidX=true`。

| 依赖 | 版本 | 用途 |
| --- | --- | --- |
| Kotlin（`kotlin-android`、`plugin.compose`） | 2.1.21 | 语言和 Compose 编译器插件 |
| Compose BOM | 2025.05.00 | Compose UI、Foundation、Material3 的版本对齐 |
| `androidx.core:core-ktx` | 1.16.0 | Kotlin 扩展 |
| `androidx.activity:activity-compose` | 1.10.1 | `ComponentActivity.setContent` |
| `androidx.lifecycle:lifecycle-runtime-ktx` / `-runtime-compose` | 2.9.0 | 生命周期和 `collectAsStateWithLifecycle` |
| `kotlinx-coroutines-android` | 1.10.2 | 协程 |
| JUnit | 4.13.2 | JVM 单元测试 |

这些版本都支持 compileSdk 35。Room、WorkManager、OkHttp、kotlinx.serialization 等到用的时候再加，避免先引入用不上的依赖。

升级到 AGP 9 和 compileSdk 36 是单独的一步，等这次迁移稳定后再做，那时可以一起换成更新的 Compose 和 AndroidX 版本。

## 迁移步骤

| 步骤 | 内容 | 完成标准 | 状态 |
| --- | --- | --- | --- |
| K0 构建 | Kotlin DSL、版本目录、启用 AndroidX、Kotlin、Compose | `assembleDebug`、`lintDebug` 通过，APK 行为不变 | 本次完成 |
| K1 规则模块 | `Task`、`RuleParser`、`DailyPlanner`、`ChatAnalyzer`、`LiveCloudThrottle` 移到 `:core:rules`；原有测试改成 Gradle 可运行，`scripts/test-core.sh`、`test-chat.sh` 跟着改路径 | `./gradlew :core:rules:test` 通过 193 + 14 + 23 条断言 | 本次完成；`ChatAnalyzer`、`LiveCloudThrottle` 和 `test-chat.sh` 在 2026-10-16 随聊天辅助删除 |
| K2 设计系统 | `:core:designsystem`：颜色、字体、间距、圆角，大标题页、分组列表、开关行等组件，浅色和深色 | 组件有 Preview，被至少一个页面使用 | 本次完成第一版 |
| K3 第一个 Kotlin 功能 | 群白名单：Kotlin 的策略和存储，Compose 设置页，Java 的 `MessageListener` 调用它 | 单元测试通过；真机上未勾选的群不产生任务 | 本次完成，2026-10-09 在 MatePad Pro 上用 fixture 验证 |
| K4 数据层 | `:core:data`，Room 接管 schema 3 的数据库，`TaskStore` 改成 Kotlin Repository | 旧库升级后任务、指纹和删除队列不丢；`core`、`import_deletion` 真机阶段通过 | 待做 |
| K5 新首页 | Compose 版首页、日程、设置，替换 `MainActivity` 的四个页面；改写 `UiChecks` | 新的 `ui` 真机阶段通过 | 基本完成：2026-10-12 四个页签（今天、日程、收件箱、设置）都换成 Compose（`feature.home` / `schedule` / `inbox` / `settings`），“沟通”并进收件箱；`UiChecks` 改成用加号新建、用 `select()` 切换筛选；Xiaomi Pad 8 上 `core`、`ui` 通过。2026-10-19 导航（`ShellEmbed`）和 `MainActivity` 的任务对话框（`feature.task`）也换成 Compose，`UiChecks` 改成按文字和测试标签找对话框，两台模拟器上 `ui` 通过。剩下：心情与休息页的几个 View 对话框 |
| K6 网络和数据源 | `:core:network`，统一身份认证、教务、Jev 客户端 | 见各模块文档的完成标准 | 换了做法：没有单独的 `:core:network`，客户端按数据源放进纯 Kotlin 模块，用 `HttpURLConnection` 和自写的 `CookieJar`：`:core:campus`（0.3.0 起，统一身份认证、教务、考试、第二课堂、BB）、`:core:triage`（0.4.0，AI 接口和 Jev）、`:core:mail`（0.8.0）、`:core:update`（0.7.0），都对着本地假服务器测试 |
| K7 平台组件 | `MessageListener`、提醒相关类按需改写为 Kotlin | 对应真机阶段通过 | 待做 |

每一步单独提交，提交说明写清楚跑过哪些测试。

K0 到 K3 的验证（2026-10-09，Windows，JDK 23，在纯英文路径的副本里）：`clean :core:rules:test :app:testDebugUnitTest :app:assembleDebug :fixture:assembleDebug :app:lintDebug` 全部成功。规则测试 193 + 14 + 23 条、群白名单 8 条通过，`test-core.sh`、`test-chat.sh` 也通过。lint 0 errors / 39 warnings。debug APK 约 10.5 MB，大部分来自 Compose 和 AndroidX，release 构建要打开 R8 压缩。

同一天把仓库迁到 `D:\USTC_Scheduler` 后重新构建，装到 HUAWEI MatePad Pro（HarmonyOS 4.2，API 31）上：`DeviceChecks` 的预检和八个检查阶段、外部通知单条和批量脚本、群白名单手动检查都通过，Compose 页面在平板上显示正常。过程见 [开发日志](../log/2026-10-09.md)。

## 测试怎么跟着变

| 测试 | 迁移后 |
| --- | --- |
| `CoreTest` | 移到 `core/rules/src/test/java`，由 JUnit 包一层，`./gradlew :core:rules:test` 运行；`scripts/test-core.sh` 仍可单独用。`ChatAnalyzerTest`、`LiveCloudThrottleTest`、`ModelClientEndpointTest` 在 2026-10-16 随聊天辅助删除 |
| 新的 Kotlin 逻辑 | `app/src/test/kotlin`，JUnit 4，`./gradlew :app:testDebugUnitTest` |
| 真机检查 | `DeviceChecks` 各阶段不变；K5 替换界面时同步改写 `UiChecks` |

## 风险

- 项目路径里有中文时，Android Gradle Plugin 在 Windows 上会拒绝构建。仓库要放在纯英文路径下，例如 `D:\dev\USTC_Scheduler`。
- 引入 AndroidX 和 Compose 后 APK 会变大（大约增加几 MB），release 构建需要打开 R8 压缩。
- 包级访问跨模块只在 Java 和 Kotlin 编译时有效，以后如果把 `:core:rules` 改成 Kotlin，要把这些成员改成 `internal` 以外的可见性。
- 本机 JDK 是 23。Gradle 8.11.1 和 Kotlin 2.1.21 都支持在 JDK 23 上运行，字节码目标仍是 17。如果遇到工具链问题，再装 JDK 17 并在 `gradle.properties` 里指定 `org.gradle.java.home`。
