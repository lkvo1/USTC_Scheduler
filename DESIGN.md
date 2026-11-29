---
name: 蜗壳日程 (USTC Scheduler)
description: "蜗壳 · 生长纹: a moss-and-lichen Material 3 schedule where the day grows like a snail shell, past time as hairline growth lines and now as a honey lip."
colors:
  lichen-ground: "#EEF2EC"
  pale-surface: "#F8FAF6"
  raised-surface: "#FBFCF9"
  ink: "#18201C"
  ink-muted: "#45524A"
  ink-disabled: "#18201C61"
  hairline: "#C5D0C8"
  control-outline: "#6F7D75"
  tonal-mint: "#D5E5DB"
  on-tonal: "#0B2A20"
  brand-green: "#176B57"
  on-brand-green: "#FFFFFF"
  moss-shell: "#1E4A3B"
  on-shell: "#EEF4EF"
  on-shell-muted: "#B9CEC2"
  on-shell-honey: "#F3C66B"
  shell-indicator: "#2F6352"
  honey: "#B8780F"
  on-honey: "#1F1400"
  honey-text: "#8A5A00"
  honey-container: "#F6E3BC"
  on-honey-container: "#2E1F00"
  growth-line: "#9DB0A4"
  urgent: "#B3261E"
  urgent-container: "#F9DEDC"
  warning: "#9A4A00"
  warning-container: "#FBE3C7"
  moss-black-ground: "#0F1512"
  moss-black-surface: "#151C18"
  moss-black-raised: "#1D2621"
  ink-dark: "#DCE5DF"
  ink-muted-dark: "#AFBDB4"
  ink-disabled-dark: "#DCE5DF61"
  hairline-dark: "#2E3A33"
  control-outline-dark: "#84948A"
  tonal-mint-dark: "#26372F"
  on-tonal-dark: "#CDE8DB"
  brand-green-dark: "#86D4B6"
  on-brand-green-dark: "#00382A"
  moss-shell-dark: "#163329"
  on-shell-dark: "#DCEAE2"
  on-shell-muted-dark: "#A9C2B5"
  on-shell-honey-dark: "#F0BE62"
  shell-indicator-dark: "#2A4A3E"
  honey-dark: "#E5A93F"
  on-honey-dark: "#2A1A00"
  honey-text-dark: "#F0BE62"
  honey-container-dark: "#3D2E12"
  on-honey-container-dark: "#FFDDA6"
  growth-line-dark: "#3E4D45"
  urgent-dark: "#FFB4AB"
  urgent-container-dark: "#5C1A16"
  warning-dark: "#FFB86C"
  warning-container-dark: "#4F2E00"
typography:
  display:
    fontFamily: "Roboto, Noto Sans CJK SC, sans-serif"
    fontSize: "34sp"
    fontWeight: 700
    lineHeight: "42sp"
  headline-large:
    fontFamily: "Roboto, Noto Sans CJK SC, sans-serif"
    fontSize: "30sp"
    fontWeight: 700
    lineHeight: "38sp"
  headline:
    fontFamily: "Roboto, Noto Sans CJK SC, sans-serif"
    fontSize: "26sp"
    fontWeight: 700
    lineHeight: "34sp"
  headline-small:
    fontFamily: "Roboto, Noto Sans CJK SC, sans-serif"
    fontSize: "22sp"
    fontWeight: 600
    lineHeight: "30sp"
  title-large:
    fontFamily: "Roboto, Noto Sans CJK SC, sans-serif"
    fontSize: "21sp"
    fontWeight: 700
    lineHeight: "28sp"
  title:
    fontFamily: "Roboto, Noto Sans CJK SC, sans-serif"
    fontSize: "17sp"
    fontWeight: 600
    lineHeight: "24sp"
  title-small:
    fontFamily: "Roboto, Noto Sans CJK SC, sans-serif"
    fontSize: "15sp"
    fontWeight: 600
    lineHeight: "22sp"
  body-large:
    fontFamily: "Roboto, Noto Sans CJK SC, sans-serif"
    fontSize: "17sp"
    fontWeight: 400
    lineHeight: "24sp"
  body:
    fontFamily: "Roboto, Noto Sans CJK SC, sans-serif"
    fontSize: "15sp"
    fontWeight: 400
    lineHeight: "22sp"
  body-small:
    fontFamily: "Roboto, Noto Sans CJK SC, sans-serif"
    fontSize: "13sp"
    fontWeight: 400
    lineHeight: "18sp"
  label:
    fontFamily: "Roboto, Noto Sans CJK SC, sans-serif"
    fontSize: "15sp"
    fontWeight: 600
    lineHeight: "20sp"
  label-medium:
    fontFamily: "Roboto, Noto Sans CJK SC, sans-serif"
    fontSize: "13sp"
    fontWeight: 500
    lineHeight: "18sp"
  label-small:
    fontFamily: "Roboto, Noto Sans CJK SC, sans-serif"
    fontSize: "12sp"
    fontWeight: 500
    lineHeight: "16sp"
  numerals:
    fontFamily: "Roboto, Noto Sans CJK SC, sans-serif"
    fontSize: "15sp"
    fontWeight: 600
    lineHeight: "22sp"
    fontFeature: "tnum"
rounded:
  chip: "8dp"
  field: "8dp"
  block: "8dp"
  menu: "12dp"
  card: "16dp"
  fab: "16dp"
  segmented: "20dp"
  dialog: "28dp"
  pill: "9999dp"
spacing:
  hairline: "1dp"
  xs: "4dp"
  sm: "8dp"
  md: "12dp"
  lg: "16dp"
  section: "20dp"
  page-gutter: "16dp"
  page-gutter-wide: "24dp"
  section-gap: "28dp"
  touch-target: "48dp"
  row-min-height: "56dp"
components:
  button-primary:
    backgroundColor: "{colors.brand-green}"
    textColor: "{colors.on-brand-green}"
    typography: "{typography.label}"
    rounded: "{rounded.pill}"
    padding: "10dp 24dp"
    height: "44dp"
  button-tonal:
    backgroundColor: "{colors.tonal-mint}"
    textColor: "{colors.on-tonal}"
    typography: "{typography.label}"
    rounded: "{rounded.pill}"
    padding: "10dp 24dp"
    height: "44dp"
  button-compact:
    backgroundColor: "{colors.tonal-mint}"
    textColor: "{colors.on-tonal}"
    typography: "{typography.label}"
    rounded: "{rounded.pill}"
    padding: "8dp 16dp"
  button-link:
    textColor: "{colors.brand-green}"
    typography: "{typography.label}"
    padding: "10dp 4dp"
    height: "48dp"
  fab-add:
    backgroundColor: "{colors.honey}"
    textColor: "{colors.on-honey}"
    rounded: "{rounded.fab}"
    size: "56dp"
  chip-filter:
    textColor: "{colors.ink-muted}"
    typography: "{typography.label}"
    rounded: "{rounded.chip}"
    padding: "6dp 16dp"
    height: "32dp"
  chip-filter-selected:
    backgroundColor: "{colors.tonal-mint}"
    textColor: "{colors.on-tonal}"
    typography: "{typography.label}"
    rounded: "{rounded.chip}"
    padding: "6dp 16dp 6dp 8dp"
    height: "32dp"
  segmented-control:
    textColor: "{colors.ink}"
    typography: "{typography.label}"
    rounded: "{rounded.segmented}"
    height: "48dp"
  segmented-control-selected:
    backgroundColor: "{colors.tonal-mint}"
    textColor: "{colors.on-tonal}"
  shell-header:
    backgroundColor: "{colors.moss-shell}"
    textColor: "{colors.on-shell}"
    typography: "{typography.display}"
    padding: "20dp 16dp"
  shell-top-bar:
    backgroundColor: "{colors.moss-shell}"
    textColor: "{colors.on-shell}"
    typography: "{typography.title-large}"
    height: "64dp"
  nav-bar:
    backgroundColor: "{colors.pale-surface}"
    textColor: "{colors.ink-muted}"
    typography: "{typography.label-medium}"
  nav-bar-selected:
    backgroundColor: "{colors.tonal-mint}"
    textColor: "{colors.ink}"
  nav-rail:
    backgroundColor: "{colors.moss-shell}"
    textColor: "{colors.on-shell-muted}"
    typography: "{typography.label-medium}"
  nav-rail-selected:
    backgroundColor: "{colors.shell-indicator}"
    textColor: "{colors.on-shell}"
  list-row:
    textColor: "{colors.ink}"
    typography: "{typography.body-large}"
    padding: "12dp 16dp"
    height: "56dp"
  section-header:
    textColor: "{colors.brand-green}"
    typography: "{typography.title-small}"
    padding: "20dp 16dp 4dp 16dp"
  card-notice:
    backgroundColor: "{colors.honey-container}"
    textColor: "{colors.on-honey-container}"
    rounded: "{rounded.card}"
    padding: "16dp"
  card-alert:
    backgroundColor: "{colors.urgent-container}"
    textColor: "{colors.ink}"
    rounded: "{rounded.card}"
    padding: "16dp"
  check-circle:
    textColor: "{colors.on-brand-green}"
    backgroundColor: "{colors.brand-green}"
    rounded: "{rounded.pill}"
    size: "22dp"
  timeline-lip:
    backgroundColor: "{colors.honey}"
    rounded: "{rounded.pill}"
    width: "22dp"
    height: "5dp"
  task-sheet:
    backgroundColor: "{colors.raised-surface}"
    textColor: "{colors.ink}"
    rounded: "{rounded.dialog}"
    padding: "16dp 24dp"
  dialog:
    backgroundColor: "{colors.raised-surface}"
    textColor: "{colors.ink}"
    typography: "{typography.headline-small}"
    rounded: "{rounded.dialog}"
---

# Design System: 蜗壳日程 (USTC Scheduler)

## Overview

**Creative North Star: "蜗壳 · 生长纹 (The Growing Shell)"**

The day is a snail shell growing one ring at a time. What has already been lived is laid down as fine hairline growth lines, "now" is the shell's honey lip, and what is still ahead is one clean moss-green line. Everything else in the app exists to keep that reading quiet and exact: a moss shell owns the top of every page (and the navigation rail on tablets), the lichen-green ground carries lists directly with no card frames, and hierarchy comes from type size and space rather than containers.

This is an Operate surface for students: glanced at on the way to class, ticked one-handed between lectures, read in a dark dorm at night. Structure, navigation and controls are stock Material 3 (navigation bar on phones, navigation rail from 600dp, snackbars, segmented buttons, filter chips, bottom sheet, 28dp dialogs). The world contributes only four things on top: the palette, the Chinese-tuned type ramp, the density, and the growth-line signature. Light and dark are both first-class and follow the system; Material You dynamic color is deliberately not used, because the brand palette is the content of this direction.

The direction rejects the category default it was chosen against: a grey ground with one accent and a stack of identical white cards.

**Key Characteristics:**
- Moss shell (top region, top app bars, tablet rail) over a lichen ground (`#EEF2EC` light, `#0F1512` dark).
- Lists sit straight on the ground; only notice and alert cards are filled containers.
- One line weight in the whole app: 1dp, for separators, ticks, growth lines and strike-through.
- Honey is scarce: the "now" lip, the next item's time on the moss header, and the add button.
- Times are always tabular figures, so a column of times aligns.
- Urgency is never color alone: every urgency color travels with text ("还剩 2 小时", "已逾期").

### Launcher icon

The launcher uses a pale lichen spiral on the moss shell ground. Its muted sage inner face follows the growth line and a single short honey tip marks the present. Android applies its own mask to the 108dp layers. Keep the whole shell inside the central 66dp safe circle. Android 13 themed icons use the same spiral silhouette. The Today header and the tablet navigation rail reuse the full-color launcher foreground on their moss background. Scale out the Android safe-zone padding so the visible shell fills its 30–32dp mark.

## Colors

A cool moss-and-lichen family with one warm honey note, mirrored exactly in a moss-black dark theme. The frontmatter keys without a suffix are the light theme; `-dark` keys are the same roles in the dark theme.

### Primary
- **Brand Green** (`brand-green` / `brand-green-dark`): the color of controls: switches, selected checks, filled buttons, links ("查看全天"), settings group headings, the future part of the timeline axis, course nodes and "进行中".
- **Tonal Mint** (`tonal-mint`, with `on-tonal`): fill behind tonal buttons, selected chips and segments, and the selected item of the bottom navigation bar.

### Secondary
- **Moss Shell** (`moss-shell` / `moss-shell-dark`): the top region of every tab page, every top app bar, the tablet navigation rail, and the main window's status bar. Text on it uses `on-shell` and `on-shell-muted`; the selected rail item sits on `shell-indicator`.

### Tertiary
- **Honey** (`honey` / `honey-dark`, with `on-honey`): the timeline lip that marks now, the 24-hour view's now line and lip, and the floating add button. Nothing else.
- **Header Honey** (`on-shell-honey`): honey as text on moss: the next item's start time in the Today header. The shared icon artwork keeps its own honey tip.
- **Honey Text** (`honey-text`): honey-toned text on the ground for the "现在 09:20" now row.
- **Honey Container** (`honey-container`, with `on-honey-container`): the fill of notice cards (setup steps still missing, items waiting for confirmation). It is a pale container, not the honey accent.

### Neutral
- **Lichen Ground** (`lichen-ground`) / **Moss Black Ground** (`moss-black-ground`): the page ground; lists sit directly on it.
- **Pale Surface** (`pale-surface` / `moss-black-surface`): the bottom navigation bar and Material surface container roles.
- **Raised Surface** (`raised-surface` / `moss-black-raised`): dialogs, menus and task sheets.
- **Ink** (`ink`) and **Muted Ink** (`ink-muted`): primary and supporting text; past and done timeline text drops to muted ink.
- **Disabled Ink** (`ink-disabled`, ink at 38%): disabled controls only, never readable text.
- **Hairline** (`hairline`): the 1dp separators and hour lines.
- **Control Outline** (`control-outline`): edges that must stay visible: unchecked check rings, chip and segmented outlines, field borders, faded timeline nodes.
- **Growth Line** (`growth-line`): the growth hatching over past time. Decoration only; never carries text.
- **Urgent** / **Warning** (with containers): overdue and within two hours / within 24 hours, on deadline diamonds, check rings and countdown labels; the containers fill alert cards.

### Named Rules
**The Honey Is Now Rule.** Honey (`honey`, `on-shell-honey`, `honey-text`) marks only "now", the next time, and the one add button. A second honey element on a screen dilutes the lip; new emphasis uses brand green or type size instead.

**The Exact Ground Rule.** The grounds are `#EEF2EC` and `#0F1512`, exactly. Do not lighten the light ground to white or lift the dark ground to grey; the moss shell and the growth lines are tuned against these two values.

**The Measured Contrast Rule.** Every text color reaches 4.5:1 on the ground, the surface and the raised surface; `control-outline` and `honey` reach 3:1 as control edges and graphics; `growth-line` and `ink-disabled` are below that and never carry text. `ThemeColorsTest` enforces these ratios and keeps `res/values(-night)/colors.xml` in step with the Compose palette; a new color joins that test before it ships.

## Typography

**Display Font:** System sans (Roboto with Noto Sans CJK or the vendor CJK face)
**Body Font:** The same system sans
**Label/Mono Font:** The same face with tabular figures (`tnum`) for the `numerals` role

**Character:** One quiet system face, sized a step above Material's Latin defaults because dense Han characters read small at 14sp. Weight, not a second family, carries hierarchy: bold for dates and headings, semibold for titles and labels, regular for reading.

### Hierarchy
- **Display** (bold, 34/42sp): the Today header's date ("10月19日 周一"), only there.
- **Headline** (bold, 26/34sp): tab page titles on the moss header, and the next item's time (with `tnum`).
- **Headline Small** (semibold, 22/30sp): dialog titles.
- **Title Large** (bold, 21/28sp): section headings on the ground ("时间线", "待办", "明天"), and top app bar titles.
- **Title** (semibold, 17/24sp): emphasized list text, the class in progress, notice card titles.
- **Title Small** (semibold, 15/22sp): settings group headings in brand green, action rows.
- **Body Large** (17/24sp): list item headlines. **Body** (15/22sp): supporting text. **Body Small** (13/18sp): sources and footnotes.
- **Label** (semibold, 15/20sp): buttons, chips, segments. **Label Medium / Small** (medium, 13/18sp and 12/16sp): status words, countdowns, navigation labels, end times.
- **Numerals** (semibold, 15/22sp, `tnum`): every column of times.

### Named Rules
**The Tabular Time Rule.** Any time or date that sits in a column or beside another time uses tabular figures (`numerals`, or the role in use plus `tnum`), so 07:50 and 19:00 align digit for digit.

**The sp Rule.** All type is in sp and follows the system font scale; layouts that hold text (the timeline time column, timeline row minimums, 24-hour gutters) grow with the font scale rather than clipping.

## Layout

Single column on phones with a 16dp page gutter (24dp from 600dp). Page content is capped at 720dp and centered; the Today page widens its cap to 1080dp and, once its content is at least 760dp wide, splits into two columns 40dp apart: the timeline on the left (weight 1.15), notices, todos and tomorrow on the right (weight 1). Below 600dp window width navigation is a bottom bar; from 600dp it becomes the moss rail on the left, and the Today header drops its own shell mark because the rail carries it.

Spacing is on a 4dp grid. Blocks on a tab page are 12dp apart (20dp between Today's sections); settings groups open with 20dp above the heading and 4dp below; list rows are at least 56dp tall with 16dp horizontal and 12dp vertical padding; every touch target is at least 48dp even when the visual is slimmer (32dp chips, slim link text). Tab pages scroll as one plain vertical scroll (reported as a ScrollView for the device UI checks), and the moss header scrolls with the content. Tab pages leave 96dp of bottom room so the add button never covers the last row.

The timeline is laid on a 52dp-minimum time column (widened to fit "00:00" at the current font scale), a 28dp axis column, then the text. Class rows are as tall as they are long: 0.8dp per minute, clamped to 56dp (scaled up with font size) and 150dp.

## Elevation & Depth

Flat and tonal. Depth comes from the moss shell against the ground and from the three surface steps (ground, surface, raised surface); Material's surface tint overlay is turned off (`surfaceTint` transparent), so elevated Material components change tone, never hue. Section blocks on the ground have no shadow and no border.

### Shadow Vocabulary
- **Add button lift** (Material `shadowElevation` 6dp): the floating add button only, the one element that floats over scrolling content.
- Material defaults for the snackbar, bottom sheet and dialogs are left as the platform draws them; no custom shadows exist.

### Named Rules
**The No-Frame Rule.** Plain content blocks (`SurfaceCard` in its default tone) draw no container, no border and no shadow; the heading and type size group them. Only things that ask the user to act get a filled card.

## Shapes

Material 3 rounding with restrained radii: 8dp for chips, fields and the 24-hour view's event blocks; 16dp for notice and alert cards and the add button's rounded square; 20dp for the segmented control's outline; 28dp for dialogs and the bottom sheet; buttons are fully rounded pills. Circles are reserved for the task check ring and timeline nodes. Lines are always 1dp (hairline) except the 2dp future axis, the 2dp check ring stroke, and the 24-hour view's 2dp honey now line. Timeline nodes form a small vocabulary: a filled 12dp dot for a class, a 2dp ring for an activity, a red dot for an exam, a diamond (12dp square rotated 45° with 2dp corners) in its urgency color for a deadline, each set in a ground-colored halo so the axis never crosses it.

## Components

### Buttons
Standard Material buttons in the brand palette, quiet and few.
- **Shape:** fully rounded pills, at least 44dp tall.
- **Primary (`PillButton`):** brand green fill with white text (dark: mint with deep-green text), `label` type.
- **Tonal (`PillButton` primary = false):** tonal mint fill with on-tonal text, for the secondary choice beside a primary ("不需要" beside "设置时间").
- **Compact (`CompactButton`):** small tonal button, 16×8dp padding, or a tonal icon button with a 20dp icon; used for "今天", month arrows, "早间计划" / "晚间复盘".
- **Link (`LinkText`):** brand-green `label` text with a 48dp minimum touch area, for actions that open something ("查看全天", "登录统一身份认证").
- **Disabled:** dimmed and ignores taps (e.g. "正在保存…"); busy states change state, not just wording.

### Floating Add Button
The page's single floating action: a 56dp honey rounded square (16dp radius) with a 24dp add icon in `on-honey`, 16dp from the bottom-end corner, read as "添加任务". 加号直接打开“记录任务”。顶部切换「手动日程」和「AI 处理日程」。手动表单有「重复任务」开关。AI 页默认以「文字处理」粘贴或编辑通知并预览，也可切到「图片处理」选图并勾选日程。

### Chips
- **Style (`FilterChips`, `ToggleChip`):** 32dp tall, 8dp radius, `label` type; unselected is a 1dp `control-outline` border with muted ink text.
- **State:** selected fills with tonal mint, gains an 18dp check, and its text turns on-tonal. In single-choice filter rows the selected chip is reported as selected and not clickable.

### Segmented Control
Material segmented buttons: equal-width segments in one 20dp-radius outlined container, 1dp outline dividers, the selected segment filled tonal mint with a check ("清单 / 月历").

### Cards / Containers
- **Corner Style:** 16dp.
- **Background:** Plain blocks have none; Notice is `honey-container` (setup steps, "待确认"); Alert is `urgent-container` (overdue or broken).
- **Shadow Strategy:** none (see Elevation & Depth).
- **Border:** none.
- **Internal Padding:** 16dp for filled cards; plain blocks have only 4dp vertical padding.
- **Section heading (`CardHeader`):** `title-large` in ink with an optional brand-green link or muted note on the right; no small label above the heading.

### Lists
- **Grouped section (`GroupedSection`):** brand-green `title-small` heading, rows on the ground separated by 1dp hairlines inset 16dp, optional `body-small` footnote. No card.
- **Rows:** `ToggleRow` (whole row toggles a Material switch), `NavigationRow` (whole row opens, optional value and trailing chevron), `InfoRow` (read-only title and value), `ActionRow` (a content-width button with a minimum 48dp target). Use tonal mint for actions, solid brand green for the main save action, and the urgent palette for destructive actions. All at least 56dp tall.
- **Task row:** a 48dp `CheckCircle` (22dp visual; unchecked ring in its urgency color, checked fills brand green with a white check), title and source, trailing due label with tabular figures. A task ticked today stays in place with a 1dp strike-through and muted ink until the day ends.

### Inputs / Fields
Material outlined text fields (`OutlinedTextField`) with no fill, an 8dp radius (the theme's extraSmall shape) and a 1dp `control-outline` edge; focus thickens the edge in brand green, errors use urgent.

### Navigation
- **Phone (`NavigationBar`):** four destinations in order ("今天", "日程", "课程", "设置") on a pale surface. Use 24dp icons and `label-medium` labels. The selected item has a tonal mint indicator, an on-tonal icon and an ink label.
- **Tablet from 600dp (`NavigationRail`):** moss shell, the honey spiral shell mark (32dp) at the top, selected item on `shell-indicator` with on-shell icon and label, unselected in on-shell-muted.
- **Top app bars (`ShellTopBar`):** moss, at least 64dp, back arrow in a 48dp target read as "返回", `title-large` title in on-shell; it reaches under the status bar, whose icons are light in both themes. Pages that end with a text action ("完成") put it on the trailing side instead of the arrow.
- **Feedback:** Material snackbars (`Feedback` / `FeedbackHost`) for short confirmations, never toasts.
- **Close (`CloseButton`):** the close icon of full-screen dialogs in a 48dp target, `ShellTopBar(close = true)`.

### Courses and documents

The course header carries the course name and the sidebar toggle. The course index groups enrolments by term. Current courses are visible on entry. History expands on demand and during a matching search. Rows show the course name, term and class code. The sidebar lists 公告, 作业, 课程资源 and 成绩 with a tonal selection. It expands horizontally and collapses into the section menu above the grid. Narrow screens stack each sidebar icon over its label. Wide screens place them side by side.

The assignment detail has a visible submission button. The school’s form provides the editor, file picker and receipt. Returning to the detail refreshes the attempt status.

Grade rows pair the published value with its assessment title and possible points. Use the secondary text color for pending or exempt results.

Course files use flat icons in brand green and tonal mint. Distinguish PDF by its curved mark, Word by its typeset page and PowerPoint by its projection screen. The reader places file actions above the document and page and zoom controls below it.

### Moss Header (Today)
The Today header on moss: the spiral mark (30dp, header honey, phones only) beside the date in Display, a muted line with the teaching week and today's counts ("第 8 周 · 3 节课，…"), then the next item: its start time in Headline with tabular figures in header honey, its title in `title-large` on-shell, and where and how long until it starts or ends in muted on-shell.

### Growth-Line Timeline (Signature)
The Today timeline and the 24-hour event blocks are read-only. The day header opens the full-day view. Course announcements, assignments and files open from the Courses tab.

The Today page's vertical axis. Time already lived is hatched with 1dp `growth-line` ticks 14dp wide every 4dp; "now" is the honey lip, a 22×5dp fully rounded bar drawn over the rows; time still ahead is a solid 2dp brand-green line. During a class the lip sits inside that class's row at the elapsed share; between items a 32dp "现在 HH:mm" row in honey text holds it. Past and done rows fade to muted ink and outline-colored nodes. On the day's first open the lip slides once from the top of the day to now (900ms, `cubic-bezier(0.16, 1, 0.3, 1)`); with system animations off it is placed directly. The day opened from the month calendar uses a slim clock rail. Events at the same start time share one clock label and stack at their measured heights. Print each event’s own time and location on the card. A free interval of at least an hour takes one muted row with its exact bounds. Shorter breaks use a small space. Mark the current minute in honey, including inside a folded gap. Event blocks there are 8dp-radius tints of their urgency color (18% light, 32% dark, composited opaque over the ground) with no side stripe.

### Dialogs and Sheets (`feature.task`)
MainActivity's task surfaces are Compose, opened one at a time by `TaskDialogs` from a host view that survives the page rebuilds. The form follows how much the task interrupts:
- **Full-screen form (`FormWindow`):** recording a task ("手动日程" / "AI 处理日程") or editing an existing task. Below 600dp it fills the window: a moss top bar (close icon read as "关闭", `title-large` title, a "保存" text action in on-shell) over the ground, the form padded 16dp, scrolling above the keyboard. From 600dp it floats as a 28dp raised-surface dialog (max 560dp wide, `headline-small` title, "取消" / "保存" text buttons at the bottom end) and shrinks above the keyboard. A tap beside it does nothing, so typed text is never thrown away.
- **Form fields:** outlined text fields; group headings ("截止时间", "优先级") in brand-green `title-small`; date and time as two 56dp outlined picker fields (the time with tabular figures) with a "暂不设置截止时间" link; priority as the segmented control "高 / 中 / 低" with its meaning below in `body-small`.
- **Repeating task form:** the sentence field first, the understood result right under it in brand-green `title-small` ("共 11 次，下一次 10月26日 周一 09:45", urgent when something is missing), then name, seven 40dp round weekday toggles (tonal when chosen, outlined otherwise, 48dp touch), the 每周 / 每两周 / 单周 / 双周 segmented control, time and end. Text that repeats gets a notice card (`honey-container`) in the extraction form with a "记成重复任务" pill.
- **Pickers:** Material 3 `DatePickerDialog` ("选择截止日期") and a 24-hour `TimePicker` dialog ("选择截止时间", sized to the picker, with a keyboard / clock toggle). The dial and the unselected time box sit on the ground color and the selected box is tonal mint, so the three stay apart on the raised surface.
- **Bottom sheets (`TaskSheet`):** task details, the past-deadline choices, the morning plan / evening review and the reminder hour. Raised surface, skip the half-expanded state, `title-large` or `headline-small` heading, 56dp text rows; an action slides the sheet away before it runs. The hour sheet is a grid of 40dp chips (4 columns, 6 from 600dp), the chosen hour tonal, the others outlined.
- **Alert dialogs (`ConfirmDialog`):** only decisions that must interrupt: deleting a task and clearing the demo tasks. Raised surface, `headline-small` title, muted text, text buttons with the destructive action in urgent red.

The few View dialogs left in the wellbeing pages and their system date and time pickers still use the `AppDialog` theme: raised surface, brand-green accent, ink text, a 28dp-radius background inset 16dp, picker headers moss in light and mint in dark.

## Do's and Don'ts

### Do:
- **Do** keep the growth-line axis undiluted: hairline hatching for the past, the 22×5dp honey lip for now, a solid 2dp brand-green line for the future, class rows sized by duration (0.8dp per minute, 56–150dp).
- **Do** put the moss shell at the top of every page and in the tablet rail, with the status bar icons light over it.
- **Do** set lists straight on the ground with 1dp hairline separators and a brand-green or `title-large` heading.
- **Do** use tabular figures for every time in a column.
- **Do** pair every urgency color with words ("已逾期", "还剩 3 小时 52 分", "进行中").
- **Do** use stock Material 3 components and roles in this palette; add any new color to `UstcColors`, the View mirror and `ThemeColorsTest` together.
- **Do** keep every touch target at least 48dp and every list row at least 56dp.

### Don't:
- **Don't** use honey for anything beyond the now lip, the next time on the moss header, the add button and the now row's text; notices use the pale `honey-container`, not honey.
- **Don't** change the grounds `#EEF2EC` and `#0F1512`, or substitute Material You dynamic color for the brand palette.
- **Don't** wrap plain content in outlined or shadowed cards, or stack same-sized white cards; only notice and alert cards are filled.
- **Don't** introduce a second line weight for separators; the system has one 1dp hairline.
- **Don't** put readable text in `growth-line` or `ink-disabled`.
- **Don't** add colored side stripes to blocks or rows, small eyebrow labels above headings, text glyphs as icons, glass blur, or gradient text.
- **Don't** add a second floating action button or a custom shadow.
