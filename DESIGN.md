---
name: 蜗壳日程 · 清晰时序
description: 以时间为阅读锚点的原生 Android 蓝调设计系统。
colors:
  light-background: '#EDF2FA'
  light-surface: '#F8FAFF'
  light-surface-elevated: '#E4EAFA'
  light-label: '#253348'
  light-secondary-label: '#59677D'
  light-tertiary-label: '#63718A'
  light-separator: '#C6D1E3'
  light-accent: '#4460BF'
  light-on-accent: '#FFFFFF'
  light-urgent: '#A23724'
  light-warning: '#835313'
  light-header: '#E1E9FA'
  light-accent-container: '#D3E0FF'
  light-on-accent-container: '#263C70'
  dark-background: '#111824'
  dark-surface: '#192338'
  dark-surface-elevated: '#25324A'
  dark-label: '#E4EAF6'
  dark-secondary-label: '#B3BFD4'
  dark-tertiary-label: '#9DAEC9'
  dark-separator: '#42516A'
  dark-accent: '#AFC2FF'
  dark-on-accent: '#122D75'
  dark-urgent: '#FFB4A6'
  dark-warning: '#F2C078'
  dark-header: '#1D2A46'
  dark-accent-container: '#304779'
  dark-on-accent-container: '#DBE5FF'
typography:
  large-title:
    fontFamily: sans-serif
    fontSize: 32sp
    fontWeight: 700
    lineHeight: 40sp
  title2:
    fontFamily: sans-serif
    fontSize: 22sp
    fontWeight: 600
    lineHeight: 28sp
  headline:
    fontFamily: sans-serif
    fontSize: 18sp
    fontWeight: 600
    lineHeight: 26sp
  body:
    fontFamily: sans-serif
    fontSize: 16sp
    fontWeight: 400
    lineHeight: 24sp
  subheadline:
    fontFamily: sans-serif
    fontSize: 14sp
    fontWeight: 400
    lineHeight: 20sp
  footnote:
    fontFamily: sans-serif
    fontSize: 13sp
    fontWeight: 400
    lineHeight: 20sp
  caption:
    fontFamily: sans-serif
    fontSize: 12sp
    fontWeight: 400
    lineHeight: 16sp
rounded:
  compact: 8dp
  field: 12dp
  card: 16dp
  day-label: 24dp
spacing:
  xs: 4dp
  sm: 8dp
  md: 12dp
  lg: 16dp
  xl: 20dp
  page-gutter: 24dp
  section-end: 32dp
components:
  button-primary:
    backgroundColor: '{colors.light-accent}'
    textColor: '{colors.light-on-accent}'
    typography: '{typography.subheadline}'
  button-tonal:
    backgroundColor: '{colors.light-accent-container}'
    textColor: '{colors.light-on-accent-container}'
    typography: '{typography.subheadline}'
  input-outlined:
    textColor: '{colors.light-label}'
    typography: '{typography.body}'
    rounded: '{rounded.field}'
  navigation:
    backgroundColor: '{colors.light-header}'
    textColor: '{colors.light-secondary-label}'
  chip-selected:
    backgroundColor: '{colors.light-accent-container}'
    textColor: '{colors.light-on-accent-container}'
  surface-card:
    backgroundColor: '{colors.light-surface}'
    rounded: '{rounded.card}'
    padding: 14dp
  next-event:
    textColor: '{colors.light-accent}'
    typography: '{typography.large-title}'
  deadline-row:
    textColor: '{colors.light-label}'
    typography: '{typography.subheadline}'
  fab:
    backgroundColor: '{colors.light-accent-container}'
    textColor: '{colors.light-on-accent-container}'
---

# Design System: 蜗壳日程

## Overview

**Creative North Star: "清晰时序"**

清晰时序以蓝调纸面、稳定的时间列和细分隔线组织信息。界面安静、直接，靠字号、对齐和少量色面建立层次；交互采用 Android 与 Material 3 的原生习惯。用户已明确选择以此替换此前的绿色 iOS 式分组卡片视觉。

保留“蜗壳日程”名称、现有贝壳图标和中文界面。页面不依赖装饰插画或新增位图；内容与动作本身构成视觉。此文记录 0.7.0 的已实现系统，页面业务排序另见模块文档。聊天辅助的旧 View 浮层是尚未迁移的遗留例外。

**Key Characteristics:**

- 蓝调背景和标题带，墨色正文与钴蓝动作。
- 开放分区、细线和对齐的时间信息。
- 系统无衬线字体、sp 字号与 dp 布局。
- 浅色和深色逐角色配对，保留 Material 控件与 Android 返回。

## Colors

冷蓝纸面承载墨色文字，钴蓝标记可行动信息；红与琥珀只承担明确的状态意义。前置 YAML 是令牌表，`light-*` / `dark-*` 是同一运行时角色在两种主题中的配对，不是可混用的两组配色。

### Primary

- `accent` / `onAccent`：主按钮、已选状态、当前时刻和重要时间，以及其前景色。
- `accentContainer` / `onAccentContainer`：FAB、导航选中指示和提示标签的色面与文字。
- Material 的 `primary`、`secondary` 都映射到 `accent`；当前系统没有另设第二品牌色。

### Neutral

- `background` 是连续页面底色；`header` 是标题带与主导航底色。
- `surface` 用于实际容器和原生弹窗；`surfaceElevated` 对应 Material 容器层。
- `label`、`secondaryLabel`、`tertiaryLabel` 分别承担正文、注释和较弱文字/轮廓。文字角色采用不透明配色，避免在不同底色上靠透明度碰运气。
- `separator` 用于细分隔线与时间轨道。

`urgent` 标记逾期、考试节点及紧急状态；`warning` 标记临近或待处理状态。各页面的业务阈值仍由自己的模型决定。没有单独的“完成绿”。完成任务通过复选框与“已完成”等文字表达。

**The Paired Roles Rule.** 新增颜色角色时同时定义浅色与深色值；不可在页面内以固定白底替代语义容器色。

令牌来源是 `core/designsystem/.../theme/Color.kt`。`Theme.kt` 将它们映射到 Material 3；`app/src/main/res/values/colors.xml` 与 `values-night/colors.xml` 向保留的 Android Views 和平台对话框提供对应角色。

## Typography

**Display Font:** Android 系统无衬线字体。  
**Body Font:** 同一系统字体，中文随设备提供的字体与系统设置渲染。  
**Label/Mono Font:** 没有独立等宽字体；重点时间使用 `tnum` 等宽数字特性。

字形清楚、层次紧凑，品牌感来自比例和对齐。YAML 中的字号与行高单位均为 **sp**，不得当成固定像素。`Type.kt` 中真实的样式名是 `largeTitle`、`title2`、`headline`、`body`、`subheadline`、`footnote`、`caption`；YAML 将 `largeTitle` 写为 `large-title`。

| 层级 | 使用位置 | Material 映射 |
| --- | --- | --- |
| `largeTitle` | 页签大标题、重点时间 | headlineLarge / headlineMedium |
| `title2` | 重点事项、较大分区标题、次级页工具栏 | headlineSmall / titleLarge |
| `headline` | 分区标题、强调的时间与条目 | titleMedium |
| `body` | 正文、设置列表 | bodyLarge |
| `subheadline` | 常规任务标题、按钮与次要信息 | bodyMedium / titleSmall / labelLarge |
| `footnote` | 解释、来源、状态说明 | bodySmall / labelMedium |
| `caption` | 时间线时间、小标签 | labelSmall |

保留系统字体缩放。长标题可换行或按明确的页面规则省略，完整内容通过条目详情获得；不要全局缩小文字以挤进固定高度。

## Layout

布局尺寸使用 **dp**。主页面 `TabPage` 为可滚动连续页面：满宽标题色带，带内文字和正文各限制在 `MaxContentWidth`（720dp）并居中；左右页面边距为 `pageGutter`（24dp）。常规标题带上下内距 20dp，正文顶部和分区间距 24dp；更小的内部节奏取前置 spacing 刻度。

窗口宽度小于 600dp 时使用 Material `NavigationBar`；达到 600dp 时改用宽 96dp 的左侧 `NavigationRail`。四个入口及顺序始终是“今天、日程、收件箱、设置”。宽屏扩展边缘留白，阅读列不横向拉满。系统/键盘 inset 由主窗口容器处理，嵌入的导航不重复添加。

首页在 `screenHeightDp < 700` 时启用短屏布局：标题与日期同一行，标题带上下 8dp，正文顶部和分区间距 8dp。短屏同时 `fontScale >= 1.2` 时，下一件事的标题最多两行、详情一行；条目仍可打开全天页。这是首页的局部适配，不要求每页压缩标题。

“今天”和“日程”由 `TaskPage` 承载。滚动区域下方有独立的 FAB 操作区：左右 24dp、上下 8dp，配合默认 56dp FAB 通常占 72dp 高度。它位于主导航上方，不覆盖滚动条目。次级页面用 `LargeTitleScaffold` 的 Material `TopAppBar`、返回按钮和有界 `LazyColumn`。

## Elevation & Depth

页面主体使用色面与细线分层。`SurfaceCard` 本身没有自定义阴影；普通分组也不再用卡片阴影表达层级。底部 `NavigationBar` 显式使用 0dp tonal elevation。FAB、弹窗与 Material 控件保留平台/库默认的交互反馈和必要的浮起感。

项目没有另外定义一套阴影、动画时长或缓动令牌；不要把早期文档里的“约 200ms”当作当前实现值。当前状态反馈依赖 Material 行为，未添加装饰性进场动效。

## Shapes

开放分区是主要结构。细分隔线通常为 0.5dp；时间轨道和下一件事的竖线为 1dp。圆角用于实际交互和容器：时间线条目与提示标签使用 `compact`，收件箱输入框使用 `field`，`SurfaceCard` 使用 `card`。日视图日期标签沿用 `day-label`。

Material 按钮、分段按钮、筛选芯片、复选框、开关、FAB 和导航指示器保留各自默认形状。不要把 `UstcDimens.buttonCorner` 误当作所有 Material 按钮的覆盖参数；它目前直接用于日视图日期标签。`groupCorner` 仍在源码中定义，但开放式 `GroupedSection` 不再绘制圆角背景。

## Components

前置 component 条目记录浅色默认展示的角色引用；深色运行时用同名 `dark-*` 角色替换。所有实际状态以 Compose/平台组件为准。`.impeccable/design.json` 的 HTML/CSS 只供设计面板预览：以 CSS px 表示 1× 逻辑尺寸，不是 Android 布局或行为实现。

### Buttons and task actions

`PillButton` 使用 Material `Button` 或 `FilledTonalButton`，主要操作最小高度 48dp。文字动作使用 `TextButton`；无内容或忙碌状态按业务禁用。`FloatingAddButton` 使用 tonal 角色，图标为绘制的加号，语义为“添加任务”。`CheckCircle` 的历史命名保留，实际控件已是 **Material Checkbox**，使用 48dp 区域、明确的任务动作描述和完成状态。

### Inputs and filters

收件箱使用 12dp 圆角的 `OutlinedTextField`，标签、占位与辅助说明分开，正文至少四行。“提取日程”为主按钮；沟通分析工具可展开，使用次要操作。`SegmentedControl` 是 Material `SingleChoiceSegmentedButtonRow`；`FilterChips` 使用可换行的 `FlowRow`，主要触控区至少 48dp。选中、聚焦、禁用与按压反馈由 Material 提供。

### Sections and containers

`GroupedSection` 为开放式分组：标题、行间细线、组底说明。`NavigationRow` 和 `ToggleRow` 可随内容增高；整行分别可点击或切换。`NavigationRow` 的尾值上限为 116dp 并省略，避免挤掉主标题。`SurfaceCard` 仍可用，圆角 16dp、内距 14dp；不要据此把每个分区包成卡片。`CardHeader` 已使用较大的标题层级与原生文字操作。

### Navigation and dialogs

主导航有矢量图标、中文标签和当前选中语义。次级页遵循 Android 系统返回。记录/编辑任务、详情、删除确认、粘贴提取、模型配置、日期和时间选择仍保留平台 View 对话框，并通过浅/深 `AppDialogTheme` 着色；不把它们误写成 Compose Dialog。

### Time-led rows

时间与文字有明确列关系：重点事项的大时间列至少 92dp，竖线之后留 20dp；截止列表时间列 76dp；首页普通时间线时间列 64dp、轨道列 20dp。课程为实心圆、活动为空心圆、考试为红圆、截止为菱形。当前时刻使用主色横线；内容状态同时配文字。具体首页选取规则见 `docs/modules/home-and-daily-plan.md`。

## Do's and Don'ts

### Do:

- Do 使用语义颜色角色，并同时检查浅色、深色及系统字体缩放。
- Do 让标题、说明和状态各有明确层级；期限与日期不确定性写成文字。
- Do 保持内容列上限、页面边距、原生控件和至少 48dp 的主要操作触控区。
- Do 用开放分区组织常规内容，只有需要独立容器时才使用 SurfaceCard。
- Do 将平台主题、Compose 主题和系统栏的对应颜色一起维护。

### Don't:

- Don't 恢复绿色 iOS 式卡片堆叠作为本次已替换的主视觉。
- Don't 把蓝色当作逾期警报，或只用颜色表达完成、逾期与待确认。
- Don't 为齐整版面虚构日期，或把学校的汇报日直接当作截止日。
- Don't 将 QA 截图、设计草图或 sidecar 的浏览器预览当作 App 运行时资源。
- Don't 用浮动动作覆盖可滚动内容中的任务操作。
