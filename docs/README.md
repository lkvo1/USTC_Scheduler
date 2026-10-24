# 文档目录

```
docs/
├── architecture/                架构
│   ├── current-architecture.md  已实现的代码：模块、数据、流程、规则、平台集成
│   ├── target-architecture.md   下一阶段的分层设计和技术选型
│   ├── kotlin-migration.md      从纯 Java 改成 Kotlin 为主的方案和步骤
│   └── diagrams/                架构图源文件（.mmd）和渲染好的 SVG
├── modules/                     各功能模块的设计
│   ├── README.md                模块总览和相互关系
│   ├── ui-design.md             界面与设计系统
│   ├── home-and-daily-plan.md   首页与每日安排
│   ├── notification-listener.md 通知监听与群白名单
│   ├── smart-triage.md          智能分诊：通知任务识别（关键词 / AI / Jev）
│   ├── reminders-and-popups.md  提醒与弹窗
│   ├── calendar.md              系统日历
│   ├── ustc-sources.md          校园账号与数据源
│   ├── mail.md                  邮箱日程：IMAP 只读科大邮箱，邮件交给任务识别
│   ├── data-storage.md          数据与存储
│   ├── teaching-assistant.md    助教管理
│   ├── app-update.md            应用内更新
│   ├── recurring-tasks.md       重复任务和导入去重
│   └── wellbeing.md             情绪支持与压力疏导
├── third party techniques/      第三方技术调研
│   ├── jev-decision-model.md    Jev 判断模型和 Jev Chat Jarvis，接入设计
│   ├── pyustc-ustc-services.md  pyustc 与统一身份认证、教务系统接口
│   ├── bb-assignments.md        BB 平台作业截止时间的获取方法
│   ├── muted-group-messages.md  免打扰的 QQ/微信群怎么拿到消息：端上方案、官方机器人、第三方框架
│   └── mail-schedule.md         从科大邮箱收取日程，和 mail-calendar-bridge 的对照与融合方案
├── presentations/               余庆杯答辩幻灯片（LaTeX Beamer）：midterm/ 中期汇报，final/ 决赛模板
├── testing/
│   ├── acceptance.md            每项需求验证到了哪一步
│   └── device-checks.md         单元测试、真机检查脚本的用法和故障恢复
└── log/                         按日期的开发日志，含各版本 APK 校验值
```

从哪里读起：

- 想了解项目：仓库根目录的 [README](../README.md)，然后看 [plan.md](../plan.md)。
- 要改代码：[当前架构](architecture/current-architecture.md) 和 [Kotlin 迁移方案](architecture/kotlin-migration.md)。
- 要做新功能：先看对应的 [模块文档](modules/README.md)，再看 [目标架构](architecture/target-architecture.md) 和 `third party techniques/` 里的调研。
- 要测试或验收：[测试手册](testing/device-checks.md) 和 [验收状态](testing/acceptance.md)。
- 想知道某个版本发生了什么：[开发日志](log/README.md)。

## 旧文档去了哪里

| 原文件 | 现在 |
| --- | --- |
| `architecture.md`、`core-rules.md`、`platform-integration.md`、`chat-assistant.md` | 合并进 `architecture/current-architecture.md` |
| `development-log.md`，以及 README 里按版本写的记录 | 拆到 `log/` 下按日期的文件 |
| `acceptance.md` | 需求状态改写为 `testing/acceptance.md`，逐条证据并入 `log/` |
| `background-validation.md`、`extended-validation.md` | 测试过程并入 `log/`，运行方法和故障恢复并入 `testing/device-checks.md` |
| `notification-device-test.md`、`overlay-device-checks.md`、`ui-device-checks.md` | 合并进 `testing/device-checks.md` |

## 写文档的约定

- 只写真正做过、测过的事。没测的明确写“未验证”，放进验收表，不要在每段里反复声明。
- 证据文件写文件名（如 `artifacts/device-0.1.3.log`），不要写链接，因为 `artifacts/` 不进版本库。
- 不记录真实群号、群名、成员、聊天原文和密钥。
- 新的开发记录写进 `log/` 里当天的文件；架构变化同步更新 `architecture/`，模块接口变化同步更新 `modules/` 里对应的文档。
