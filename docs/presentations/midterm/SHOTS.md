# 中期汇报要补的截图

`main.tex` 里每个虚线框都对应下面一张图。把截图存成 `figures/shots/<文件名>.png`（或 `.jpg`），重新编译，占位框会自动换成图片，不用改 `main.tex`。图片按框的大小等比缩放，手机图用竖屏原图即可，平板图用横屏。

```bash
cd docs/presentations/midterm
latexmk -xelatex main.tex      # 或 make
```

## 拍之前

- 用 debug 包造演示数据，不要用真实的群和聊天记录：装好 debug 包后跑 `adb shell am instrument -w -e phase seed_screens cn.edu.ustc.scheduler/.DeviceChecks`，会建 7 个来源为“自动测试”的任务；没有校园登录时还会写一份合成课表。做法和清理方式见 `docs/testing/device-checks.md` 里的 `seed_screens` / `unseed_screens` 和 `cleanup`。
- 群通知那组图可以用 fixture 发合成通知：`adb shell am broadcast -n cn.edu.ustc.scheduler.fixture/.PostReceiver --es title '课程群' --es text '明天18:00前提交实验报告'`。想拍真实 QQ 的话，用队员自己建的测试群，截图里把群名、头像、昵称打码。
- 用真实账号拍校园账号页、邮箱页时，学号、姓名、邮箱地址、邮件发件人都要打码。项目文档约定不记录真实群号、群名、成员和聊天原文，截图也一样。
- 状态栏清掉无关通知；时间尽量在白天，让“今天”页有已过去和未来的课。
- 除了标明“深色”的那张，其他都用浅色模式，字体大小用系统默认。

## 清单

| 页 | 文件名 | 拍什么 | 设备和模式 |
| --- | --- | --- | --- |
| 设计语言 | `design-growth-lines` | 今天页时间线的局部特写：已过去时间的细纹、蜂蜜色“现在”线、课程块长短 | 平板或手机，浅色，可裁剪 |
| 今天页 | `today-phone-light` | 今天页全屏（苔绿顶区、提示卡、时间线） | 手机竖屏，浅色 |
| 今天页 | `today-phone-dark` | 同上 | 手机竖屏，深色 |
| 今天页 | `today-tablet` | 今天页两栏：左时间线，右待办和明天 | 平板横屏，浅色 |
| 日程与校园数据 | `schedule-list` | 日程页“清单” | 手机，浅色 |
| 日程与校园数据 | `schedule-month` | 日程页“月历”，能看到课程、考试和截止 | 手机，浅色 |
| 日程与校园数据 | `day-24h` | 点某天进入的 24 小时视图 | 手机，浅色 |
| 日程与校园数据 | `campus-account` | 设置 → 统一身份认证：同步结果（课表、考试、BB 作业列表） | 手机，浅色，学号打码 |
| 一条群通知变成日程 | `flow-qq-notification` | 通知栏里那条群通知 | 手机，下拉通知栏 |
| 一条群通知变成日程 | `flow-imported` | 蜗壳发出的“已导入”通知 | 手机，下拉通知栏 |
| 一条群通知变成日程 | `flow-task-detail` | 点开这条任务的详情面板：标题、截止、来源、原文 | 手机 |
| 一条群通知变成日程 | `flow-calendar` | 系统日历里“蜗壳日程”日历的这条事件，带提前 15 分钟提醒 | 手机，系统日历应用 |
| 文字提取等 | `extract-preview` | 分享或粘贴一段含两三项任务的文字后的“识别到 N 项日程”预览，最好有一项标着“日程里已经有了” | 手机 |
| 文字提取等 | `recurring-form` | 加号 → “记录重复任务”，输入“这学期每周一上午9:45交电磁学C作业”后的表单 | 手机 |
| 文字提取等 | `notify-morning` | 08:00 早间计划通知，展开 | 手机，通知栏 |
| 文字提取等 | `plan-sheet` | 点通知后打开的早间计划（或晚间复盘）面板 | 手机 |
| 设置等 | `settings-main` | 设置页，能看到“权限与系统”和“后台运行”分组 | 手机 |
| 设置等 | `triage-settings` | 设置 → 任务识别方式，最好在“试一试”里跑过一句 | 手机 |
| 设置等 | `mail-account` | 设置 → 科大邮箱，“最近处理的邮件”列表 | 手机，地址和发件人打码 |
| 设置等 | `wellbeing` | 设置 → 心情与休息主页 | 手机 |

一共 20 张。来不及全拍时，优先拍 `today-phone-light`、`today-tablet`、四张 `flow-*` 和 `extract-preview`，这几张撑得起“实际效果”这一节。
