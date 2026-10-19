---
version: 1
slug: "ustc-scheduler-feature-home-homescreen-kt-843e784e"
primary_target: "app/src/main/kotlin/cn/edu/ustc/scheduler/feature/home/HomeScreen.kt"
related_targets: ["app/src/main/java/cn/edu/ustc/scheduler/MainActivity.java","app/src/main/kotlin/cn/edu/ustc/scheduler/feature/schedule/ScheduleScreen.kt","app/src/main/kotlin/cn/edu/ustc/scheduler/feature/inbox/InboxScreen.kt","app/src/main/kotlin/cn/edu/ustc/scheduler/feature/settings/SettingsScreen.kt","core/designsystem"]
---

## Scope and mode

整个 Android 应用界面：四个页签（今天、日程、收件箱、设置）、导航壳、独立的设置子页面和 View 对话框。Operate：用户来完成事情。手机竖屏和平板横屏都要。

## Audience and job

科大本科生、研究生和助教（见 PRODUCT.md）。早上扫一眼今天、课间单手勾掉、平板上对着日程自习、睡前在暗处复盘。

## Constraints

- Material 3 结构、导航和控件：手机用底部导航栏，宽度 600dp 以上用侧边导航栏；系统返回键；Snackbar 代替 Toast 做即时反馈；M3 字号角色，sp 单位。
- 保留 `UiChecks` 依赖的无障碍文字（页签“今天”“日程”，加号“添加任务”，“日程详情：…”“完成任务：…”“恢复任务：…”，“从文字提取日程”）；页面用普通竖向滚动。
- 不编造数据；改期 / 取消状态要等 F12（旧任务更新识别）有数据后才显示，这一版不画。

## Direction contract

THESIS: 日程像一只蜗壳一圈圈长出来：过去的时间是细密的生长纹，现在是壳口，后面的事干净清楚。拒绝“灰底加一个强调色、一叠同样大小的白卡片”这个类别默认样子。

OWN-WORLD: 苔绿 #1E4A3B 占住顶区和平板侧边导航栏，地面是地衣浅绿 #EEF2EC（深色是苔黑 #0F1512），蜂蜜色 #C98A1B 只给“现在”和主操作，苔绿、蜂蜜、壳带巧克力色做来源数据色。控件全是 Material 3 标准件；没有卡片外框，层次靠字号对比；全应用一种一像素细线；时间一律等宽数字。

STORY: 打开就知道今天第几周、下一件事在哪、还有多久；扫一眼时间线知道过去了多少、空档在哪；勾掉一件，它划一道线留在原处直到当天结束；截止按紧急程度排，颜色之外总有文字。

FIRST VIEWPORT: 手机：苔绿顶区（螺旋壳图标，“10月21日 周三”大字，“第 8 周”和今天几节课几项截止，下一件事的时刻、名称、地点和还有多久）；下面是生长纹时间线（左列时刻，课程块高度等于时长，蜂蜜色壳口标出现在）；再下面是截止和待办；蜂蜜色加号在右下，底部是 Material 导航栏。平板横屏：左边苔绿侧边导航栏，右边两栏，左栏时间线，右栏截止和待办。

FORM: 蜗壳 · 生长纹，我排序列表的第 7 位；seed:4f19bd987268f39b。标志性交互：打开今天页时壳口从时间线顶端一次滑到“现在”（关闭动画时直接定位）；勾掉任务时一道一像素细线划过标题。

FINISH: unreviewed and undocumented is unfinished; this build ends with the finish review, the verdict, DESIGN.md, and every shipping raster carrying its provenance

## Unresolved

- 不用 Material You 动态取色：品牌配色就是这个方向的内容。
- View 对话框（记录、编辑、详情、粘贴提取）先按新配色重做样式，转 Compose 留到下一轮。
