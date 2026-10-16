# 模块设计

USTC Scheduler 按功能分成下面这些模块。每篇文档写这个模块负责什么、现在做到哪、接口怎么设计、怎么测、还有什么没定。整体分层见 [目标架构](../architecture/target-architecture.md)，代码语言和 Gradle 模块的安排见 [Kotlin 迁移方案](../architecture/kotlin-migration.md)。

| 模块 | 文档 | 现在 | 下一步 |
| --- | --- | --- | --- |
| 界面与设计系统 | [ui-design.md](ui-design.md) | 四个页签（今天、日程、收件箱、设置）都已改用 Compose 和设计系统，小米平板上 `ui` 检查通过；参考应用和五项设计决策已定 | 收件箱的“建议加入”；日程的一周日期条和周课表；Compose 版底部标签栏 |
| 首页与每日安排 | [home-and-daily-plan.md](home-and-daily-plan.md) | 首页五张卡片已写好（总结、待确认、时间线、待办、明天），小米平板浅色、深色模式下核对过 | 真实课表下核对；早晚通知和首页用同一句总结；待确认接入分诊队列 |
| 通知监听 | [notification-listener.md](notification-listener.md) | QQ/微信通知自动提取，群白名单在真机上用合成通知验证过；0.7.2 起断开后自动重连 | 真实群上验证白名单；免打扰群的“托管免打扰”（见 [调研](../third%20party%20techniques/muted-group-messages.md)）；输出统一的 `RawItem` |
| 智能分诊（任务识别） | [smart-triage.md](smart-triage.md) | 0.4.0：通知是否是任务可选关键词规则、AI 接口或 Jev 三种方式判断 | Jev 完整题目集（适用对象、改期识别、建议动作）、校准、待确认队列 |
| 提醒与弹窗 | [reminders-and-popups.md](reminders-and-popups.md) | 应用提醒、早晚通知 | 按紧急度分渠道，系统闹钟，全屏提醒 |
| 系统日历 | [calendar.md](calendar.md) | 独立本地日历，单向同步 | 课程写入，按类别设置提醒 |
| 聊天辅助（Jev Chat） | [jev-chat.md](jev-chat.md) | 浮层读可见文字，本地规则或云模型分析 | 先判断后生成，多条候选回复，Jev 排序 |
| 校园账号与数据源 | [ustc-sources.md](ustc-sources.md) | 统一身份认证、教务课表、第二课堂（0.3.0）和 BB 作业（0.5.0）已接入，考试安排已接入未发版；0.7.1 起 BB 只读本学期并从说明里识别截止时间，0.7.2 起同步后移除 BB 上已经没有的作业，0.7.3 起 BB 任务以 BB 为准 | 真实账号验证考试安排；后台定时同步；BB 公告；邮箱日程（见 [调研](../third%20party%20techniques/mail-schedule.md)） |
| 助教管理 | [teaching-assistant.md](teaching-assistant.md) | 0.6.0：复用统一身份认证，读取已录用课程、岗位要求、周/月汇报和未读通知，生成待办与明确期限提醒；0.6.1 在小米手机上用真实账号跑通独立同步 | 逐项核对课程与工作状态，验证提醒送达 |
| 数据与存储 | [data-storage.md](data-storage.md) | 手写 SQLite，schema 3 | Room，原始消息和判断记录，Keystore 加密 |
| 应用内更新 | [app-update.md](app-update.md) | 0.7.0：启动检查、签名清单、可跳过和强制更新、PackageInstaller 安装；服务器已部署，已发布 0.7.0 到 0.7.3，公网 11391（TCP 直通，自己的证书）用桌面端核对通过，真机未验证 | 真机验证；后台检查并发通知 |
| 情绪支持与压力疏导 | [wellbeing.md](wellbeing.md) | 2026-10-16 完成调研和设计；第一批（求助入口、不带自责的逾期、心情签到、一分钟放松、晚间复盘的问题）、第二批（本周负荷、先做一小步、担心清单）和第三批（去向规划）代码写完，未编译、未测试 | 编译并跑单元测试；真机走查；请心理中心老师看文案和危险信号流程 |

## 模块之间怎么连

```mermaid
flowchart LR
    NL["通知监听"] --> TR["智能分诊"]
    SRC["校园数据源"] --> DS[("数据与存储")]
    TR --> DS
    DS --> RP["提醒与弹窗"]
    DS --> CAL["系统日历"]
    DS --> HOME["首页与每日安排"]
    CHAT["聊天辅助"] -.-> TR
    UI["界面与设计系统"] --- HOME
    UI --- CHAT
    DS --> WB["情绪支持"]
    WB --> DS
    UI --- WB
```

通知监听和校园数据源负责把信息拿进来；智能分诊决定它有多重要、该做什么；数据与存储保存结果；提醒、日历和首页把结果交给用户。聊天辅助和分诊共用 Jev 客户端。情绪支持读任务和课表来算本周负荷，心情记录和担心清单另存一个数据库，其中变成任务的部分写回任务表。

## 每篇文档的结构

1. 负责什么，不负责什么
2. 现在的实现（对应的类）
3. 设计：接口、数据、流程
4. 权限和限制
5. 测试和验收
6. 待定问题
