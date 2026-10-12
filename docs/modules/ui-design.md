# 界面与设计系统

## 负责什么

四个主页面、次级页面、导航、原生对话框和共享组件的视觉与交互约定。正式设计系统和令牌见根目录 [DESIGN.md](../../DESIGN.md)，面板扩展见 [.impeccable/design.json](../../.impeccable/design.json)。产品边界见 [PRODUCT.md](../../PRODUCT.md)。本页说明实现与验收，避免复制一份易过时的令牌表。

聊天辅助旧 View 浮层尚未迁入这次视觉体系，是明确的遗留例外；它的行为见 [聊天辅助](jev-chat.md)。

## 当前交付：0.7.0 清晰时序

2026-10-12，用户选择蓝调“清晰时序”，替换此前的绿色 iOS 式分组卡片视觉。页面以蓝调纸面、标题带、开放分区、细线和时间列组织信息，主要交互采用 Material 3。既有任务操作、校园连接、同步逻辑与用户数据保留。

| 页面 | 当前结构与行为 |
| --- | --- |
| 今天 | 下一件事、临近截止、今天的安排、明天、日期待确认、可展开的完善设置；详见 [首页与每日安排](home-and-daily-plan.md) |
| 日程 | Material“清单 / 月历”分段；清单保留日期分组与待完成/已完成/全部筛选，月历打开全天日程；独立底部添加区 |
| 收件箱 | 文字输入和“提取日程”优先；沟通辅助默认可折叠，展开后有本地/云模型分析与复制；下方显示最近识别记录 |
| 设置 | 账号、通知收集、提醒、聊天辅助、后台与通知排查、关于；权限跟所属功能放置，例如通知读取在通知收集、系统日历与提醒权限在提醒、无障碍在聊天辅助 |
| 助教管理 | 共用次级工具栏与蓝调主题，工作按状态展示，可展开说明并查看对应待办；没有明确截止时间时显示待确认，汇报日不冒充截止日 |

`MainActivity` 负责页签选择、窗口 inset、分享入口、权限和保留的 View 对话框；导航绘制已迁到 `feature/navigation/AdaptiveNavigation.kt`。记录/编辑任务、详情、删除确认、粘贴提取、模型配置、日期和时间选择仍是原生平台对话框，通过 `AppDialogTheme` 跟随浅深色。

## 布局与适配

- `TabPage` 的标题色带满宽，标题和正文各自以 720dp 为最大宽度居中；页面左右边距 24dp。常规正文分区间距为 24dp。
- 小于 600dp 宽使用 Material 底部导航，达到 600dp 改为宽 96dp 的左侧导航轨道。入口和顺序均为今天、日程、收件箱、设置。
- 首页高度小于 700dp 时，标题和日期改为一行，标题带上下与分区间距收为 8dp。短屏且字体缩放至少 1.2 时，下一件事标题最多两行、详情一行；点条目仍可打开全天页。
- 今天和日程使用 `TaskPage`：滚动区与底部 FAB 操作区分别占位，默认约 72dp 的操作区不会遮挡条目勾选或文字动作。FAB 使用 tonal 配色，点击选择“记录任务”或“粘贴通知”。
- 次级页使用 Material `TopAppBar` 与 Android 返回，正文仍有限宽。主窗口统一消费系统和键盘 inset，嵌入导航不重复添加。

## 令牌与组件

令牌源在 `core/designsystem/src/main/kotlin/cn/edu/ustc/scheduler/ui/theme/`：`Color.kt` 提供 14 组浅深配对角色，`Type.kt` 提供 7 级系统字体样式，`Theme.kt` 映射到 Material 3。布局用 dp，字号和行高用 sp。View 使用 `values/colors.xml`、`values-night/colors.xml` 和对应平台主题。精确值以 [DESIGN.md](../../DESIGN.md) 的 YAML 与源码为准。

| 组件 | 实现约定 |
| --- | --- |
| `TabPage` / `TaskPage` | 标题带、有界滚动正文；需要添加任务的页面另留底部操作区 |
| `LargeTitleScaffold` | 名称沿用，实际是原生 Material 顶栏、返回和有界懒加载列表 |
| `GroupedSection` | 开放式分组，标题、行间细分隔线和组底说明，无圆角卡片背景 |
| `NavigationRow` / `ToggleRow` | 至少 48dp 的行，允许多行主内容；整行点击/切换；尾值有宽度上限 |
| `SurfaceCard` / `CardHeader` | 需要独立容器时使用：16dp 圆角、14dp 内距，无自定义阴影；标题与文字动作 |
| `PillButton` | Material 实心/tonal 按钮，至少 48dp 高 |
| `CheckCircle` | 历史命名保留，实际已是 Material Checkbox，48dp 操作区与任务动作语义 |
| `SegmentedControl` / `FilterChips` | Material 单选分段与可换行筛选芯片 |
| `FloatingAddButton` | Material tonal FAB，绘制加号，语义“添加任务” |
| `AdaptiveNavigation` | Material 底栏/轨道，矢量图标、中文标签和选中状态 |

首页时间线保持形状编码：课程实心圆、活动空心圆、考试红圆、截止菱形。当前时刻横线使用主色蓝；逾期、完成与待确认同时有文字表达。没有单独的“完成绿”。

## 实现约定与范围

页面保留无状态 `XxxScreen(state, actions)` 与持有状态的外层分工。使用系统字体、Material 原生状态反馈和有意义的语义，不为视觉效果新增网络资源、定制字体或动画系统。共享令牌变化要同步核对 Compose、View、系统栏与两种主题。

本次没有新增运行时位图，原有贝壳图标保留。`artifacts/ui-redesign/` 下截图为实际 QA 证据；`.impeccable/mocks/` 是决策草图，sidecar 的 HTML/CSS 是面板预览，均不作为 App 运行时资源。

## 验收记录

- 最终版本单元测试：app 35 项、campus 84 项，共 119 项通过；lint 与构建通过。
- API 35 模拟器原生 UI 检查通过，涵盖任务生命周期、分享导入、文字处理与收件箱分析等既有流程；最终独立 FAB 区版本再次通过。
- 手机/平板布局、浅深主题和 1.3 字体缩放有截图核对，见 `artifacts/ui-redesign/`；独立设计评审结论为 ship。
- Xiaomi 23127PN0CC（API 36）已覆盖升级至 0.7.0 / versionCode 13，保留原有应用数据。最终设备首页见 `artifacts/ui-redesign/phone-home-final.png`。
- 本轮没有宣称完成 TalkBack 人工走查或硬件动画表现测试。主题化原生对话框已验证，旧聊天浮层不在本次迁移范围。

早期绿色/iOS 方向、Compose 迁移和旧设备验收是历史记录，保留在 [2026-10-12 日志](../log/2026-10-12.md)，不再作为当前视觉规范。
