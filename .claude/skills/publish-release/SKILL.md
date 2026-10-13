---
name: publish-release
description: 发布蜗壳日程的新版本（应用内更新）：定版本号、写更新说明、跑测试、提交、构建签名并上传到 frp-end 更新服务器、从公网核对、打 tag、记开发日志。用户说“发布”“发版”“发新版本”“推送更新”“publish a release”时使用。
---

# 发布新版本

整套机制见 `docs/modules/app-update.md`。发布的核心是 `bash scripts/publish-update.sh`，它构建 release 包、核对签名、给 `update.json` 签名、上传，最后像手机一样从公网拉一遍。本 skill 负责它前后的步骤和确认点。

所有命令在 Git Bash 里、仓库根目录下运行。JDK 在 `D:/DevTools/jdk-17`，不在 PATH 上，脚本默认会用它。

## 前提

- `local.properties` 有 `releaseSigning=`，指向 `D:/DevTools/keys/ustc-scheduler-release.properties`。那个目录里是 release keystore、清单签名私钥和密码：**不要打印、复制或提交其中任何内容**，只检查文件存在。
- SSH 能连上服务器：`ssh -o BatchMode=yes -p 12121 bingzi@frp-end.com true`。

## 步骤

### 1. 同步，确认工作区

```bash
git fetch origin
git log --oneline main..origin/main   # 有输出就先合并：另一位贡献者 hbd 也直接推 main
git status --short                    # 应当只有这次要发布的改动
```

远端有新提交时先合进来再定版本号，否则版本号可能撞车（2026-10-13 就因此把 0.6.0 改成了 0.7.0）。

### 2. 查当前版本

- 代码里的：`grep -n "versionCode\|versionName" app/build.gradle.kts`
- 服务器上已发布的：

```bash
export JAVA_HOME=D:/DevTools/jdk-17
./gradlew :tools:update-publisher:installDist --console=plain -q
tools/update-publisher/build/install/update-publisher/bin/update-publisher check \
  --base-url "$(grep ^updateBaseUrl= gradle.properties | cut -d= -f2-)" \
  --package cn.edu.ustc.scheduler \
  --public-key "$(grep ^updatePublicKey= gradle.properties | cut -d= -f2-)" \
  --trust "$(ls app/src/main/res/raw/update_cert_*.pem | paste -sd, -)" --download false
```

### 3. 起草更新说明

列出上次发布以来的提交：`git log --oneline v<上个版本>..HEAD`（每次发布都打了 `v<版本名>` 的 tag，`git tag -l 'v*'` 可以查）。按用户能看懂的话写 2–5 条，不写类名和内部细节。

### 4. 和用户确认（必须）

向用户确认三件事，得到答复再继续：

- **版本号**：`versionCode` 必须比服务器上的大（通常 +1）；`versionName` 小修改第三位（0.7.1），新功能改第二位（0.8.0）。第一位变大（0.x → 1.0）会自动强制更新。
- **更新说明**：给出草稿让用户改。
- **是否强制**：`"security": true` 是安全更新，`"major": true` 是大版本，两者都会让弹窗无法关闭，只能更新或退出应用。默认都是 `false`，只有用户明确要求才改。

### 5. 改版本号和更新说明

- `app/build.gradle.kts` 的 `versionCode`、`versionName`。
- `release/releases.json` 数组的**最前面**加一条（注意后面的逗号）：

```json
  {
    "versionCode": 14,
    "versionName": "0.7.1",
    "date": "YYYY-MM-DD",
    "major": false,
    "security": false,
    "notes": ["……", "……"]
  },
```

### 6. 测试

```bash
./gradlew :core:rules:test :core:campus:test :core:triage:test :core:update:test :tools:update-publisher:test :app:testDebugUnitTest :app:lintDebug :app:assembleRelease
```

失败就停下，修好再来。lint 只允许原有的警告（基线见 `docs/testing/acceptance.md`）。

### 7. 提交并推送

发布脚本用的是工作区里的代码，先提交，这样 tag 和安装包对得上。按仓库习惯：在本地分支上提交，再快进 `main` 推送。提交信息如 `Release 0.7.1`，正文写更新说明和测试结果，末尾带 Co-Authored-By。

```bash
git checkout -b release/0.7.1
git add app/build.gradle.kts release/releases.json   # 以及这次发布包含的其他改动
git commit
git checkout main && git merge --ff-only release/0.7.1 && git push origin main
```

### 8. 发布

```bash
bash scripts/publish-update.sh --dry-run   # 只构建和签名，产物在 build/update-site/
bash scripts/publish-update.sh
```

不带 `--dry-run` 的这一步会让所有用户收到更新，是对外发布：用户在这次对话里没有明确说“发布”时，先问。

成功的输出最后是：

```
== 已发布 0.7.1，从公网地址核对
https://frp-end.com:11391/update.json：签名有效，0.7.1（versionCode 14）
https://frp-end.com:11391/apk/ustc-scheduler-0.7.1-14.apk：……字节，SHA-256 一致
```

记下脚本打印的 SHA-256 和字节数。

### 9. 打 tag

```bash
git tag -a v0.7.1 -m "0.7.1" <第 7 步的提交>
git push origin v0.7.1
```

### 10. 记录

- `docs/log/<今天>.md`：按版本分节，写发布的版本、提交、安装包大小和 SHA-256、公网核对结果；没在手机上测的写“未验证”。
- `docs/log/README.md`：日期表加一行；“各版本 APK”表加一行并标“当前”，去掉上一版的“当前”。
- 功能有验收项的，更新 `docs/testing/acceptance.md`。
- 提交并推送这些文档。

## 脚本报错时

| 报错 | 处理 |
| --- | --- |
| `服务器上已经是 versionCode N，不能发布 …` | 回到第 5 步，把 `versionCode` 提到 N 以上 |
| `releases.json 里没有 versionCode N 的更新说明`、`版本名是 …，安装包是 …` | `releases.json` 和 `build.gradle.kts` 对不上，改到一致 |
| `release 包是 debug 签名`、`没有 releaseSigning=` | `local.properties` 的 `releaseSigning=` 缺失或指错 |
| `签名私钥和 gradle.properties 里的 updatePublicKey 不匹配` | `manifestKey` 指错了文件。**不要**为此重新生成密钥：换公钥后已安装的手机会拒绝新清单 |
| 最后的公网核对失败（证书校验失败、无法连接） | 文件已上传，但手机暂时收不到。查 SakuraFrp 隧道（TCP 直通 → `127.0.0.1:18443`，不开自动 HTTPS）和容器：`ssh -p 12121 bingzi@frp-end.com 'docker ps --filter name=ustc-scheduler-update'`；需要重建就按 `docs/modules/app-update.md` 跑 `scripts/update-server/setup.sh` |

## 发错了

- 已经装上的手机不能降级。修好后发一个更高的版本；问题严重就把那一版标 `"security": true` 强制更新。
- 要立刻让手机停止收到坏版本：`ssh -p 12121 bingzi@frp-end.com 'mv ustc-scheduler-update/site/update.json ustc-scheduler-update/site/update.json.bad'`，手机会查不到新版本（不报错、不弹窗）。修好后正常发布更高版本即可。

## 不要做

- 不要打印、复制或提交 `D:\DevTools\keys\` 里的任何内容，也不要重新生成那里的密钥。
- 不要删服务器上的 `~/ustc-scheduler-update/tls/`：App 固定信任这张证书。
- 不要用 debug 包发布，也不要跳过第 4 步的确认。
