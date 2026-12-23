# 蜗壳日程 USTC&nbsp;Scheduler

<p>
  <a href="LICENSE"><img src="https://img.shields.io/badge/License-MIT-007EC6?style=plastic" alt="License MIT"></a>
  <a href="app/build.gradle.kts"><img src="https://img.shields.io/badge/Android-8.0%2B-268447?style=plastic" alt="Android 8.0+"></a>
  <a href="core/designsystem/"><img src="https://img.shields.io/badge/UI-Jetpack%20Compose-3478CB?style=plastic" alt="UI Jetpack Compose"></a>
  <a href="gradle/libs.versions.toml"><img src="https://img.shields.io/badge/Kotlin-2.1.21-7F52FF?style=plastic" alt="Kotlin 2.1.21"></a>
  <a href="app/build.gradle.kts"><img src="https://img.shields.io/badge/Java-17-DA7021?style=plastic" alt="Java 17"></a>
  <a href="web/"><img src="https://img.shields.io/badge/Web-React%20%2B%20TypeScript-087F91?style=plastic" alt="Web React + TypeScript"></a>
</p>

<p align="center">
  <img src="docs/assets/launcher-icon.png" width="112" height="112" alt="蜗壳日程图标">
</p>

<p align="center">为中国科学技术大学学生整合课表、作业、考试和校园通知。</p>

<p align="center">
  <strong><a href="https://github.com/lkvo1/USTC_Scheduler/releases/download/v0.19.4/ustc-scheduler-0.19.4-36.apk" title="Android 0.19.4">下载 APK</a></strong>
  · <a href="https://day.openlujiang.top/">网页版</a>
  · <a href="https://day.openlujiang.top/web/woke-drive.zip">云盘扩展</a>
  · <a href="https://github.com/lkvo1/USTC_Scheduler/releases/latest">最新版本</a>
</p>

## 🎯 核心功能

- **校园日程**　同步课表、考试和第二课堂活动，支持时间线、清单和月历。
- **课程作业**　查看 Blackboard 公告、课件和成绩，提交作业并跟踪状态。
- **任务提取**　从 QQ、微信通知和科大邮箱提取待办，按标题和截止时间去重。
- **日程识别**　本地解析中文日期和教学周，可选用 AI 识别截图和课程主页更新。
- **日程提醒**　可按周或单双周重复，写入系统日历，默认提前 15 分钟提醒。
- **跨端同步**　通过[科大云盘](docs/web/workspace.md)同步手机和网页版的日程、完成状态和课程摘要。

## 📱 界面预览

<p align="center">
  <img src="docs/assets/web-today.png" width="60%" alt="网页版的今日时间线、待确认和待办">
  <img src="docs/assets/day-agenda-0.18.2.png" width="37.7%" alt="Android 版单日时间线与空闲时段">
</p>

[项目文件树](docs/architecture/diagrams/project-tree.drawio.svg) · [项目文档](docs/README.md) · [问题反馈](https://github.com/lkvo1/USTC_Scheduler/issues)
