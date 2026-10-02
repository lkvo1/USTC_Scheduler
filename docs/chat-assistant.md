# 聊天辅助模块

`ChatAnalyzer.analyze(text)` 是不依赖 Android 的离线规则分析；`inspect(text)` 同时返回紧急程度、可能意图、建议行动、回复参考及敏感关键词标记。规则不会把“未命中风险关键词”当成安全结论，不会承诺看透真实意图。默认结果明确标注“非 AI，未上传”。

`ChatAssistantService` 的应用内开关是 `settings.chat_enabled`，默认关闭，还需系统启用无障碍服务。系统事件和文本处理都限制在 QQ / 微信；debug 构建额外支持 `cn.edu.ustc.scheduler.fixture`，release 不含此白名单。服务最多遍历 220 个节点、20 层，每次收集最多 6000 字符；只读取可见的非密码、非编辑框文字，输入中的草稿不读取、不保存。需要识别到非搜索输入框才展示浮层，因此某些版本的自绘界面、语音输入模式或无障碍节点不完整时可能没有入口，应用内粘贴文本分析仍可用。

界面更新按 450ms 合并，另有 1.5 秒的检查用于退出聊天页后清除浮层。其他应用仅检查当前根节点的包名，不遍历其文字。进入其他应用、关屏、停用开关、服务销毁时清除内存中的片段和浮层。浮层可以拖动；点开卡片，长按收起状态下的浮层可关闭功能。展开后的片段固定，用户能检查将上传的准确内容，不会悄悄替换成后续新消息。复制是唯一输出操作，模块不执行任何聊天节点动作，也不会发送消息。

`ModelClient.analyze(context,text)` 必须由后台线程调用；`ModelClient.Request` 额外提供取消。`cloud_enabled` 与 `cloud_live_enabled` 默认都为 false。只打开前者时，浮层必须主动点击“上传上方片段并用 AI 分析”才发送；同时打开两项、设置有效 HTTPS 地址、模型名称与密钥后，服务才会自动上传当前白名单聊天的可见文字。请求对象也会在创建连接前与实际上传前检查相应开关，防止等待期间关闭设置后继续提交。

实时 AI 等待文字稳定 3 秒，自动请求至少间隔 30 秒，同一当前片段不重复上传。文本变化、离开聊天界面、锁屏、关闭功能或修改配置时取消旧自动请求并清除缓存；结果回调还检查请求版本与片段/应用身份，旧结果不进入新片段。自动调用失败后继续显示本地规则，不反复自动重试相同片段，用户可手动重试。自动与手动请求各用独立执行器，手动请求优先取消自动请求，避免排队抢占；手动已提交当前片段时不会紧接着重复自动上传。

0.1.3 修复了旧卡片手动请求阻断当前片段实时建议的问题：用户保留片段 A 的卡片，当前聊天已变成 B，手动分析 A 会暂时取消 B 的自动请求；结束后 B 重新获得自动分析机会，仍保留原稳定起点及上次请求时刻，不能绕过 3 秒稳定和 30 秒间隔。手动分析的正是当前片段时仍抑制重复上传；已经完成或失败的自动请求也不会被无关旧卡片再次触发。该修复有纯 Java 策略回归，真实模型与聊天客户端联调仍未验证。

云结果完成后，入口显示“AI建议就绪”及简短建议。点击才打开对应片段的云结果；已经打开的卡片始终保持原片段和分析，后台新结果只提示用户收起后查看，不悄悄替换卡片或待上传的文字。默认未开启实时 AI 的行为仍然是本地规则、手动云分析。

仅接受 HTTPS 完整 `/chat/completions` endpoint 或 base URL（自动补路径）；模型和密钥由用户配置。禁止跟随重定向，防止密钥被转发到其他地址；连接超时 15 秒、读取超时 40 秒，限制响应 1 MiB，不记录密钥、正文或服务器错误正文。清除浮层、修改模型设置或关闭云开关会取消未完成请求；已送达服务的内容无法撤回。

2026-10-02 核对的 [DeepSeek 首次调用文档](https://api-docs.deepseek.com/) 示例使用 `https://api.deepseek.com/chat/completions`，鉴权为 Bearer API key。[Chat Completions 文档](https://api-docs.deepseek.com/api/create-chat-completion/)规定 messages、model 与非流式响应 choices[0].message.content；当前文档示例模型为 deepseek-flash / deepseek-v4-pro。仅对 api.deepseek.com 设置 thinking=disabled 来减少等待，其他兼容接口使用通用字段。

可用 `javac -d /tmp/ustc-chat-tests app/src/main/java/cn/edu/ustc/scheduler/ChatAnalyzer.java tests/chat/ChatAnalyzerTest.java` 后执行 `java -cp /tmp/ustc-chat-tests cn.edu.ustc.scheduler.ChatAnalyzerTest` 验证 14 条离线行为，包括空输入、不着急措辞与后续催办、截止与催办区分、资金/验证码提示及不伪造承诺。真机测试需另外验证 QQ / 微信实际节点和浮层生命周期；未提供真实模型密钥时，云请求不算通过端到端验证。

`tests/chat/ModelClientEndpointTest.java` 还有 11 条不联网的接口配置检查，包括 base URL / 完整 endpoint、拒绝 HTTP、拒绝 URL 内嵌用户名密码和 query / fragment。它需要 Android SDK 的 android.jar 参与编译和类加载，仅运行纯 Java 的 URL 校验方法；不运行 Android 平台方法，不构成真实服务可用性的证明。

本轮 `bash scripts/test-chat.sh` 的 [chat-0.1.3.log](../artifacts/chat-0.1.3.log) 已通过 14 条规则、11 条地址及 **23 条 `LiveCloudThrottleTest`** 检查。节流测试覆盖稳定等待、30 秒间隔、当前片段去重、退出停止、手动优先，以及旧卡片中断后当前片段恢复、相同片段手动处理保持去重和失败请求不被无关操作重试；策略不存聊天文字。

debug 构建提供 `ModelClientChecks.run(Context)`，可由真机 instrumentation 的后台线程调用。它注入内存中的假 HTTPS 连接，检查请求 JSON、Bearer 头、禁重定向、200 内容、401 / 429 / 5xx、异常 JSON、网络异常脱敏、关闭开关、主线程约束和进行中的取消，以及实时模式默认关闭、缺少任一开关或接口/模型/密钥时不创建连接。配置来自随机命名的独立测试 preferences，使用合成密钥与聊天文字，测试结束清除该文件；不读取或覆盖用户 settings。生产路径保持原生 HTTPS / TLS，此测试不能替代真实服务连通性与密钥验证。

## 参考交互与适配范围

2026-10-02 复核项目计划引用的 [Jev Chat Jarvis 官方仓库](https://github.com/jev-chat/jev-chat-jarvis) 及其 [发布说明](https://github.com/jev-chat/jev-chat-jarvis/releases)。本项目借鉴可见聊天片段、浮动入口、分析卡片和用户决定回复的交互思路；当前实现为独立代码，输出到剪贴板。Jev 的 OCR、多路模型、联系人上下文和输入框填入不属于当前已实现能力。参考项目的页面适配及运行记录不能作为蜗壳日程在 QQ／微信上的兼容性证据，两种客户端仍需本项目分别实测。
