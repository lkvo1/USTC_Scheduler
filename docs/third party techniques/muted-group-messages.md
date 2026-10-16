# 免打扰群聊的消息获取：QQ 和微信的可行方式

调研日期：2026-10-13。方法：网页搜索；读相关 GitHub 仓库的 README 和代码，用 GitHub API 查了每个仓库是否归档、最后推送时间；在 MatePad Pro（XYAO-W00，HarmonyOS 4.2 / API 31，QQ 9.3.70、微信 8.0.78）上用 `dumpsys notification` 看了 QQ 和微信的通知渠道，只看渠道配置，没有看通知内容。QQ 开放平台的文档站是前端渲染的，抓不到正文，群聊全量消息的说明来自第三方项目的文档和代码，下文都注明了出处。

## 要解决的问题

用户在 QQ/微信里把一些群设成了免打扰，这些群里偶尔会有作业、考试、调课通知。希望蜗壳能读到这些群的消息，识别出日程并加入，同时不打扰用户。

现在的通知监听做不到。免打扰的群不发系统通知，`MessageListener` 什么也收不到（README 的“已知限制”里写了这一条）。

## 结论

1. 推荐先做端上方案“由蜗壳托管免打扰”（方案一）。用户在 QQ/微信里取消这些群的免打扰，让客户端照常发通知，再在系统设置里把 QQ、微信的消息通知渠道改成静默。蜗壳读到托管群的通知后只提取任务，并把通知从通知栏移除；其他会话的提醒由蜗壳补发。这样只用 Android 公开 API，不碰 QQ/微信本身，符合 [plan.md](../../plan.md) 的合规要求，QQ 和微信都适用。代价是蜗壳要接管 QQ/微信的消息提醒，有几项行为要先在真机上确认。
2. QQ 官方机器人现在能收到群里的全部消息（`GROUP_MESSAGE_CREATE`），前提是群主把机器人拉进群，并把“机器人可获取的群聊消息范围”设成全部。消息推到开发者的服务器，不推到手机。适合用户自己当群主的群，比如课题组群，解决不了“我加入的课程群开了免打扰”。微信没有对应的官方能力。
3. 第三方方案不建议接入。NapCat、Lagrange、LLBot 这类 NTQQ 协议端，WeChatFerry、wxauto、Gewechat、PadLocal 这类微信机器人，以及解密本地数据库、Xposed 模块，都要么登录一个 QQ/微信账号跑在电脑或服务器上，要么需要 root。它们违反用户协议，有封号风险，和 plan.md 里“不读数据库、不 hook”的约束冲突；几个微信项目已经停止维护或删库。

## 免打扰的群为什么收不到

- QQ 群的消息设置有“接收消息并提醒”“接收消息但不提醒”“收进群助手且不提醒”“屏蔽群消息”几档（名称以客户端为准），后三档不弹通知。腾讯 IM SDK 的群消息接收选项也是这个思路：接收并推送、接收但离线不推送、不接收 [1]。
- 微信群打开“消息免打扰”后同样不发通知。
- 免打扰群里被 @、@全体成员 的消息是否仍然发通知，没有找到可靠说明，要在真机上测。
- MatePad Pro 上 QQ 9.3.70 和微信 8.0.78 的聊天消息各自只走一个通知渠道。QQ 是 `CHANNEL_ID_SHOW_BADGE`（“普通消息”，importance 4），另外还有 `CHANNEL_ID_HIDE_BADGE`（importance 2）、`CHANNEL_ID_THIRD_PUSH_MSG` 等；微信是 `message_channel_new_id`（“新消息通知”，importance 4）。所有渠道的 `mConversationId` 都是空的，说明没有按会话拆分的渠道，所以没法在系统设置里只把某一个群设成静默。Android 11 起的“对话”设置可以单独静默某个对话，但要求应用用会话快捷方式发通知，这台设备上没看到 QQ/微信这样做。

## 方案一：由蜗壳托管免打扰（端上，推荐）

思路是把免打扰从 QQ/微信挪到蜗壳里做，QQ/微信照常发通知。

1. 用户在蜗壳的群白名单页把某个群标为“托管免打扰”。这是和“收集”并列的新状态，会话键沿用 `GroupAllowlistStore` 的“包名 + 标题”。
2. 用户在 QQ/微信里取消这个群的免打扰。
3. 用户在系统设置里把 QQ 的“普通消息”渠道、微信的“新消息通知”渠道改成静默：不响铃、不振动、不弹横幅，但保留通知。蜗壳设置页给出跳转入口，和现在检查 QQ/微信通知开关的入口一样。
4. `MessageListener` 收到通知后分两种情况处理：
   - 托管群：照常经过白名单和 `TriageService.judge` 提取任务，然后用 `cancelNotification(sbn.key)` 把通知从通知栏移除。
   - 其他会话（私聊、没有托管的群）：QQ/微信那条静默通知留在通知栏不动，蜗壳用自己的“QQ/微信消息提醒”渠道补发一条有声音的通知，标题和正文照抄，点击时用原通知的 `contentIntent` 打开 QQ/微信，几秒后用 `setTimeoutAfter` 自动消失。通知栏里只留 QQ/微信原来那条，不会出现两份。

这条路走得通的依据：

- 静默通知照样交给监听服务。`NotificationListenerService` 的过滤类型里有静默一类（`FLAG_FILTER_TYPE_SILENT`）；清单里不声明 `META_DATA_DEFAULT_FILTER_TYPES` 时，源码注释写的是“An absent value means 'allow all types'”[2]。Android 12 起用户可以在“通知使用权”里关掉某一类，设置页要提醒用户保持静默通知打开。
- 渠道只能改成静默，不能关掉。渠道被关闭后应用发不出通知，监听服务也就收不到。
- `cancelNotification(key)` 是监听服务的公开 API，可以移除其他应用的可清除通知 [2]。
- 不读数据库、不注入、不替用户操作 QQ/微信，用的还是现在已有的通知使用权。

以下几项都未验证，要先在真机上确认：

- 电脑 QQ 在线时，手机 QQ 是否还发通知（和 QQ 自己的设置有关）。QQ 在前台、用户正看着这个群时本来就不发通知。
- 群里连续来消息时 QQ 会合并成一条“N 条新消息”。现有代码处理了 MessagingStyle 和 Inbox 样式，要确认合并后的通知里每条正文都还在。
- 在 Android 14 及以上的后台启动限制下，从蜗壳的通知里触发 QQ/微信的 `contentIntent` 能不能打开对应会话；原通知上的回复按钮能不能一起转过来。
- 华为、小米对“代发提醒”有没有限制；鸿蒙的渠道设置能否单独关掉横幅和铃声。
- 蜗壳被系统杀掉或监听断开时，静默后的 QQ/微信就完全没有提醒了。首页和设置页要把这种状态显示得很明显。现在已经有“重新连接通知读取”的提示，0.7.2 起也会自动重连。

可以先做一个简化版：只做第 1、2 步和第 4 步里托管群那一半，不改渠道、不补发提醒。托管群的通知照样响，蜗壳提取后马上把它移除，用户会听到提示音，但通知栏里不留。改动最小，适合先验证提取效果。

## 方案二：用户打开 QQ/微信时读可见内容（端上，补充）

调研时的聊天辅助 `ChatAssistantService` 能在 QQ/微信聊天页读可见文字（最多 220 个节点），它在 2026-10-16 随聊天辅助删除，要做这个方案得重新写一个无障碍服务。思路是两件事：用户打开托管群的聊天页时，把可见消息交给分诊；打开消息列表时，读每个会话最后一条消息的预览。这样就算群仍然开着免打扰，用户点开看过的内容也能补上。

缺点是只能读到在屏幕上出现过的内容，而且依赖界面结构，QQ/微信改版后可能失效。所以它只能做补充，要默认关闭，由用户主动打开。

## 方案三：QQ 官方机器人（云端，限群主）

能力：

- QQ 开放平台事件文档里，群聊的消息事件原来只有用户 @ 机器人时的 `GROUP_AT_MESSAGE_CREATE` [3]。
- 现在多了群聊全量消息事件 `GROUP_MESSAGE_CREATE`。群主或管理员在手机 QQ 的群设置里打开机器人设置，把“机器人可获取的群聊消息范围”设为“获取群内全部消息”，开放平台的回调配置里勾选这个事件，机器人就能收到群里每条消息 [4]。WebSocket 接入时它对应 intent 位 `1 << 26` [5]。一个第三方项目记载这项能力在 2026-06-22 开放，我们没有在官方文档里核实；社区项目到 2026 年 10 月才陆续适配 [6][7]。
- 打开全量消息后，@ 机器人的消息也改走 `GROUP_MESSAGE_CREATE`，不再推送 `GROUP_AT_MESSAGE_CREATE`，事件体相同，要自己判断有没有被 @ [7]。

限制：

- 机器人要被拉进群才能收消息。用扫码一键创建的机器人“目前只能添加到自己为群主的群聊”；手动申请的机器人在审核上线前只能进沙箱群，沙箱群不超过 20 人 [4]。消息范围也只有群主或管理员能改。课程群的群主一般是老师或助教，学生没法替整个群做这个决定。
- 消息推到开发者的服务器，不推到手机。Webhook 方式要有公网 HTTPS，开放平台还要求配置 IP 白名单 [4]。蜗壳得在 frp-end 上跑一个服务，让用户把群和自己的 App 绑定起来（事件里只有 `group_openid`、`member_openid`，都是机器人维度的标识，没有群号和群名），再把识别出的任务推到每个用户的手机上。蜗壳现在没有账号体系，也没有推送通道，这是一整套新的后端。
- 机器人能看到群里所有人的消息，需要群成员知情，隐私说明也得重写，现在“数据只在本机”的说法就不成立了。

所以它适合用户自己当群主的群，比如课题组群、班委建的通知群，可以以后作为“群通知机器人”单独立项。

微信没有可以进普通群收消息的官方机器人。腾讯 2026 年 3 月推出的 ClawBot（iLink 协议，接入域名 `ilinkai.weixin.qq.com`）是个人号和机器人之间的一对一会话：扫码登录，长轮询收消息，回复必须带 `context_token`，不能主动发消息 [8]。没有找到它能进群的官方说明。

## 方案四：第三方协议端和机器人框架（不推荐）

GitHub 状态是 2026-10-13 用 GitHub API 查的。

| 项目 | 原理 | 状态 | 对蜗壳的问题 |
| --- | --- | --- | --- |
| [NapCatQQ](https://github.com/NapNeko/NapCatQQ) | 在电脑或服务器上运行官方 NTQQ 客户端，对外提供 OneBot 11 接口 | 在维护，约 1.1 万星；README 推荐新框架 SnowLuma | 要登录一个 QQ 号常驻在电脑或服务器上。用主号时以电脑端身份登录，可能和用户自己的电脑 QQ 冲突（未实测）；用小号就得让小号加进每个群 |
| [LuckyLilliaBot](https://github.com/LLOneBot/LuckyLilliaBot)（原 LLOneBot） | 同样基于 NTQQ，支持 OneBot 11、Satori、Milky | 在维护 | 同上 |
| [Lagrange.Core](https://github.com/LagrangeDev/Lagrange.Core) | 用 C# 重新实现 NTQQ 协议 | V2 在维护，V1 已停止 | 直接模拟协议，比挂官方客户端更容易被检测 |
| [go-cqhttp](https://github.com/Mrs4s/go-cqhttp) | 旧的 QQ 协议库 | README 写明“由于QQ官方针对协议库的围追堵截, 不断更新加密方案, 我们已无力继续维护此项目” | 已不可用 |
| [LiteLoaderQQNT](https://github.com/LiteLoaderQQNT/LiteLoaderQQNT) | 电脑 QQNT 的插件加载器 | 2026-05 已归档 | 已停止 |
| OpenShamrock | 安卓 QQ 上用 Xposed 注入，提供 OneBot 接口 | 原仓库 `whitechi73/OpenShamrock` 已不存在 | 需要 root，属于修改客户端 |
| [QAuxiliary](https://github.com/cinit/QAuxiliary) | 安卓 QQ 的 Xposed 模块 | 在维护 | 需要 root 和 LSPosed，属于修改客户端 |
| [WeChatFerry](https://github.com/lich0821/WeChatFerry) | 注入 Windows 微信进程 | 2026-07 已归档 | 已停止 |
| [wxauto](https://github.com/cluic/wxauto) | 用 UIAutomation 操作 Windows 微信 3.9 | README 标题写着“2021-2025”，免责声明写“禁止用于实际生产项目” | 只能在开着的 Windows 微信上用 |
| [Gewechat](https://github.com/Devo919/Gewechat) | 托管的 iPad 协议服务 | 已停止维护，服务和镜像都不再提供，README 指向微信“针对违规获取及利用微信终端用户数据行为的打击公告” | 已停止 |
| [puppet-padlocal](https://github.com/wechaty/puppet-padlocal)（Wechaty） | iPad 协议，需要付费 token | 2023-07 以后没有推送 | 灰色服务，持续性没保障 |
| [PyWxDump](https://github.com/xaoyaoo/PyWxDump)、[chatlog](https://github.com/sjzar/chatlog) | 解密电脑微信的本地数据库 | PyWxDump 仓库描述只剩“删库”；chatlog 2025-10 以后没有推送 | 读数据库，plan.md 明确排除 |

这几类方案有几个共同点：

- 都不在手机上运行。要接入就得有一台常开的电脑或服务器，再加一条把消息送到手机的通道，复杂程度和方案三差不多。
- 都违反平台规则。微信的公告把用 Xposed 等框架向微信进程注入模块、用机器人自动控制账号列为违规，处罚从限制功能到限制登录 [9][10]；go-cqhttp 停更的原因就是 QQ 官方持续封堵协议库。
- 账号是用户的主号或小号，一旦被冻结，损失由用户承担。这和蜗壳“只读系统通知能看到的内容”的定位不符（见 plan.md“隐私和合规”）。

## 建议的下一步

1. 真机摸底。写一个 debug 阶段，只记录通知的元数据：包名、渠道、category、是否 MessagingStyle、消息条数、有没有正文、是不是分组摘要，不记录正文。在 MatePad Pro 和小米手机上用真实 QQ、微信各找一个测试群，把群的几档消息设置和普通消息、@我、@全体成员、群公告几种消息组合起来测；再把 QQ/微信的消息渠道改成静默，看监听是否照常收到。结果写进开发日志。
2. 如果静默渠道下监听照常收到，就先做方案一的简化版（托管群提取后移除通知），群白名单页加“托管免打扰”。
3. 再做补发提醒。这一步改变了用户接收 QQ/微信提醒的方式，设置里要默认关闭，打开时说清楚后果。
4. 方案二要新写无障碍服务（原来的聊天浮层已删除），默认关闭；目前不打算做。
5. QQ 官方机器人暂时不做。等有用户自己当群主的需求，再单独立项设计后端和隐私说明。

## 来源

1. 腾讯云 IM SDK，群消息接收选项：<https://comm.qq.com/im/doc/electron/en/Api/advanceMessageManager/TIMMsgSetGroupReceiveMessageOpt.html>
2. AOSP `NotificationListenerService.java`（android15-release 分支）：<https://github.com/aosp-mirror/platform_frameworks_base/blob/android15-release/core/java/android/service/notification/NotificationListenerService.java>
3. QQ 机器人官方文档，事件订阅：<https://bot.q.qq.com/wiki/develop/api-v2/dev-prepare/interface-framework/event-emit.html>
4. AstrBot 文档，通过 QQ 官方机器人接入（Webhook）：<https://github.com/AstrBotDevs/AstrBot/blob/master/docs/zh/platform/qqofficial/webhook.md>
5. qwen-code 的 QQ 机器人通道，intent 定义：<https://github.com/QwenLM/qwen-code/blob/main/packages/channels/qqbot/src/types.ts>
6. AmiyaBot-core PR #118，适配全量群消息：<https://github.com/AmiyaBot/Amiya-Bot-core/pull/118>
7. dsh-im issue #311，开启全量后 @ 消息也走 `GROUP_MESSAGE_CREATE`：<https://github.com/xmanrui/dsh-im/issues/311>
8. wechat-ilink-demo，ClawBot / iLink 协议拆解：<https://github.com/x1ah/wechat-ilink-demo>
9. IT 之家，微信打击外挂的公告：<https://www.ithome.com/0/428/859.htm>
10. 安全内参，微信打击外挂和群控：<https://www.secrss.com/articles/11898>
