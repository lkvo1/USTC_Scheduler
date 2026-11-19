# 应用内更新

0.7.0 起，release 版每次打开都会检查有没有新版本。有的话弹窗列出新增内容，用户可以更新、以后再说或跳过这个版本；安全更新和大版本必须更新才能继续用。

## 负责什么，不负责什么

负责：检查新版本、展示更新说明、下载并校验安装包、交给系统安装器；发布端的签名、打包和上传；服务器上的静态站点。

不负责：静默安装（系统一定会让用户确认）、增量更新、多渠道（只有一个正式渠道）、debug 包的更新（debug 默认不检查，见“调试”）。

## 现在的实现

| 位置 | 类 / 文件 | 作用 |
| --- | --- | --- |
| `:core:update`（纯 JVM） | `UpdateManifest`、`ReleaseNotes` | 清单的数据和解析，拒绝不安全的安装包路径 |
| | `ManifestSignature`、`SignedManifest` | ECDSA P-256 签名和验签；`update.json` 信封 |
| | `UpdatePolicy`、`UpdateOffer` | 是否有新版本、要不要强制、启动时要不要弹窗 |
| | `UpdateClient` | 拉取 `update.json`，下载安装包并核对大小和 SHA-256 |
| `:app` `feature/update/` | `AppUpdater` | 进程级状态（`StateFlow<UpdateUi?>`）和整个流程；`MainActivity.onCreate` 调 `attach` |
| | `UpdateDialogHost`、`UpdateCard` | 独立窗口的 Compose 弹窗（`ComponentDialog`），`MainActivity` 重建内容不影响它 |
| | `UpdateInstaller`、`UpdateInstallReceiver` | PackageInstaller 会话安装，接收安装状态 |
| | `UpdateStore` | SharedPreferences `update`：上次验签通过的信封、跳过的版本号 |
| | `res/xml/network_security_config.xml`、`res/raw/update_cert_*.pem` | 只对 `frp-end.com` 额外信任两张固定的自签名证书，见“隧道和证书” |
| `:tools:update-publisher` | `Publisher.kt` | 桌面工具：`keygen`、`package`、`check`，不进 APK |
| 脚本 | `scripts/publish-update.sh` | 构建 release、核对签名、生成并上传 |
| | `scripts/update-server/` | 服务器的 nginx 配置和建容器脚本 |
| 数据 | `release/releases.json` | 每个版本的更新说明，发布时必须先写好 |

设置页“关于”里多了“检查更新”一行（只在开启了更新的构建里出现），手动检查会提示结果，并且会再次显示已跳过的版本。

## 设计

### 服务器上的文件

```
https://frp-end.com:11391/
├── update.json                       每次发布整体替换，Cache-Control: no-cache
└── apk/ustc-scheduler-0.7.0-13.apk   文件名带版本，发布后不再变；保留最近 3 个
```

`update.json` 是一个信封，`manifest` 是清单 JSON 的原文字符串，`signature` 是对它 UTF-8 字节的签名：

```json
{
  "manifest": "{\n  \"schema\": 1,\n  \"packageName\": \"cn.edu.ustc.scheduler\", ... }",
  "signature": "MEUCIA2D...（Base64，DER 格式的 ECDSA 签名）"
}
```

清单本身：

```json
{
  "schema": 1,
  "packageName": "cn.edu.ustc.scheduler",
  "versionCode": 13,
  "versionName": "0.7.0",
  "apk": {"path": "apk/ustc-scheduler-0.7.0-13.apk", "size": 7400000, "sha256": "（64 位十六进制）"},
  "releases": [
    {"versionCode": 13, "versionName": "0.7.0", "date": "2026-10-13", "major": false, "security": false,
     "notes": ["打开应用时自动检查更新……"]}
  ]
}
```

清单和签名放在一个文件里，发布时一次 `mv` 换掉，不会出现新清单配旧签名。清单以字符串存放，签名的字节不受 JSON 重新排版影响。`releases` 带最近 20 个版本的说明，跨了几个版本的用户能看到全部。

### 什么时候强制

`UpdatePolicy.offer` 只看比已安装版本新的那几个版本（`pending`）：

- 其中任何一个 `security: true` → 安全更新，强制；
- 其中任何一个 `major: true`，或版本名第一段变大（0.x → 1.0）→ 大版本，强制；
- 否则可以拒绝。

已经越过那个安全版本的用户，之后的普通更新又可以拒绝。0.x 阶段想把某个次版本当大版本，在 `releases.json` 里给它写 `"major": true`。

可以拒绝的更新：“以后再说”只关掉这一次，下次打开还会弹；“跳过此版本”记下版本号，之后启动不再为它弹窗，更新的版本出来照常弹。强制更新的弹窗不能返回关闭，只有“立即更新”和“退出应用”。

上次验签通过的信封存在 `UpdateStore`。启动时先用它判断：如果它说有强制更新，离线也直接弹窗，断网不能绕过强制更新。

### 启动流程

```mermaid
sequenceDiagram
    participant M as MainActivity
    participant U as AppUpdater
    participant S as 更新服务器
    participant I as 系统安装器
    M->>U: attach(activity, 新启动?)
    U->>U: 缓存的清单要求强制？→ 直接弹窗
    U->>S: GET update.json
    S-->>U: 信封
    U->>U: 验签、核对包名、UpdatePolicy
    U-->>M: 弹窗（未跳过或强制时）
    M->>U: 立即更新
    U->>S: GET apk/…apk（核对大小和 SHA-256）
    U->>I: PackageInstaller 会话提交
    I-->>U: 需要用户确认
    U-->>M: 打开系统确认界面
    I->>I: 签名不一致则拒绝
```

只有新启动（`savedInstanceState == null`）才发请求；旋转屏幕等重建只重新挂上弹窗。下载和安装状态在进程级的 `AppUpdater` 里，重建期间不中断。“以后再说”会取消进行中的下载；强制更新的下载不能取消。

下载完成后：已允许“安装未知应用”就直接交给安装器；没允许时弹窗显示“去开启”，点了打开系统设置，回来再点“安装”。安装器的确认界面由 `UpdateDialogHost` 从 Activity 打开（`UpdateInstallReceiver` 只把 Intent 存进状态），避开后台启动 Activity 的限制。用户在确认界面取消后回到“安装”按钮。安装成功后系统结束进程，`BootReceiver` 收到 `MY_PACKAGE_REPLACED` 重排提醒。

### 三层校验

1. 传输：只接受 HTTPS（`UpdateClient` 校验地址，release 也禁止明文），不跟随重定向，`update.json` 最大 256 KB。
2. 清单：ECDSA P-256 签名，公钥编译进 App（`BuildConfig.UPDATE_PUBLIC_KEY`）。服务器被入侵也伪造不了更新说明或强制更新。用 P-256 而不是 Ed25519，是因为 Android 到 API 33 才支持 Ed25519，minSdk 是 26。
3. 安装包：大小和 SHA-256 必须和签名清单一致，下载到 `.part` 文件，核对通过才改名；系统安装器另外要求 APK 签名和已安装的一致。

### 密钥

| 文件（都在仓库外 `D:\DevTools\keys\`） | 用途 |
| --- | --- |
| `ustc-scheduler-release.jks` | APK 的 release 签名（RSA 3072，PKCS12，别名 `ustc-scheduler`，有效期 10000 天） |
| `ustc-scheduler-update.pem` | 清单签名私钥（EC P-256，PKCS#8 PEM） |
| `ustc-scheduler-release.properties` | 上面两个文件的路径和 keystore 密码 |

`local.properties` 里的 `releaseSigning=` 指向那个 properties 文件；没有它时 release 包和以前一样不签名，也发布不了。公钥写在 `gradle.properties` 的 `updatePublicKey`。

这个目录要另外备份。丢了 release keystore，已安装的用户就再也收不到更新，只能卸载重装；丢了清单私钥，可以用 `keygen` 生成新的，但要先用旧私钥发布一个带新公钥的版本。

0.6.1 及以前都是 debug 签名，和 release 签名不同，所以从这些版本升到 0.7.0 要先卸载（本地任务会丢）。之后的版本都能在应用内更新。

### 构建配置

| Gradle 属性 | 位置 | 作用 |
| --- | --- | --- |
| `updateBaseUrl` | `gradle.properties` | release 的更新地址，现在是 `https://frp-end.com:11391/` |
| `updatePublicKey` | `gradle.properties` | 清单公钥 |
| `updateDebugBaseUrl` | 命令行 `-P` | debug 的更新地址，默认空，即 debug 不检查更新 |

地址或公钥为空时 `AppUpdater.enabled` 为假：不发请求，设置页也不显示“检查更新”。debug 默认关掉，真机检查（`ui` 等阶段）不会被更新弹窗挡住。

## 发布一个新版本

完整流程（同步远端、和用户确认版本号与是否强制、测试、提交、发布、打 tag、记日志）写成了项目 skill：`.claude/skills/publish-release/SKILL.md`，在 Claude Code 里用 `/publish-release`。下面是最核心的几步。

1. 改 `app/build.gradle.kts` 的 `versionCode`（必须变大）和 `versionName`。
2. 在 `release/releases.json` 最前面加一条：版本号、日期、`notes`，要强制就写 `"security": true` 或 `"major": true`。
3. 在 Git Bash 里运行：

```bash
bash scripts/publish-update.sh --dry-run   # 只构建和签名，产物在 build/update-site/
bash scripts/publish-update.sh             # 上传并从公网地址核对
```

脚本会拒绝 debug 签名的包、`releases.json` 里没写说明的版本、私钥和 `updatePublicKey` 不匹配的情况，以及不比服务器上新的版本号。上传顺序是先 APK、后 `update.json`。最后用 `update-publisher check` 从公网地址像 App 一样拉一遍；公网访问不到时只提示、不算失败。

SSH 目标默认是 `bingzi@frp-end.com`、端口 12121、目录 `ustc-scheduler-update/site`，可以用环境变量 `UPDATE_SSH_HOST`、`UPDATE_SSH_PORT`、`UPDATE_REMOTE_DIR` 改。

### 在没有签名密钥的电脑发版

`@wingtings` 可通过 GitHub 草稿 Release 发起应用内发布。先把本次版本号、更新说明和代码合入 `main`，并在该提交运行发版测试。在本机生成未签名安装包后提交给签名机。

```powershell
.\gradlew.bat :app:assembleRelease
python scripts/submit-release.py app/build/outputs/apk/release/app-release-unsigned.apk
```

脚本使用本机登录的 `gh` 创建草稿并附上 APK 与完整提交 SHA。发布机核对草稿作者和附件上传者的 GitHub 用户 ID，检查提交属于 `main`、版本号高于线上版本、包名和版本与提交一致，再签名和上传。提交页面的 `ota-release` 状态显示结果。网络故障会自动重试，验证失败可修正后重新提交。应用内发布完成后，将正式的 `v<版本名>` 标签打在已发布的提交上。

发布任务由签名机上的 Windows 任务计划运行。签名机需保持开机并登录运行发布任务的 Windows 账号。密钥和部署凭据由签名机持有，授权人负责提交的 APK 内容。停止任务或修改签名机配置中的 `operator_id` 可以撤回触发权限。

## 服务器

frp-end 上的 Docker 容器 `ustc-scheduler-update`：`nginx:1.28-alpine`（从 `m.daocloud.io` 镜像拉取），根文件系统和网站目录都只读，内存上限 64 MB，`--restart unless-stopped`。文件在 `~/ustc-scheduler-update/`：`site/` 是网站根目录，`nginx.conf` 是配置，`tls/` 是自己的证书和私钥（私钥 0600，只在这台机器上）。两个端口都只监听本机：

| 端口 | 协议 | 给谁用 |
| --- | --- | --- |
| `127.0.0.1:18443` | HTTPS，自己的证书 | SakuraFrp 的 TCP 直通隧道（不开自动 HTTPS）。现在用的是这个 |
| `127.0.0.1:18480` | HTTP | 开了“自动 HTTPS”的隧道（frpc 负责 TLS）时用；现在只用于 SSH 端口转发调试 |

重建（证书已存在时不会重新生成）：

```bash
scp -P 12121 scripts/update-server/nginx.conf bingzi@frp-end.com:ustc-scheduler-update/nginx.conf
ssh -p 12121 bingzi@frp-end.com 'bash -s' < scripts/update-server/setup.sh
```

### 隧道和证书

外网地址是 `https://frp-end.com:11391/`：SakuraFrp 的 TCP 隧道，**不开**自动 HTTPS，本地指向 `127.0.0.1:18443`。frpc 只转发字节，TLS 由 nginx 用我们自己的证书完成。

这张证书和 SakuraFrp 自动 HTTPS 的证书都是自签名的，手机默认不信任。所以 `res/xml/network_security_config.xml` 只对 `frp-end.com` 额外信任两张固定的证书，其他域名照旧只信系统 CA：

| 文件 | 证书 | SHA-256 指纹 |
| --- | --- | --- |
| `res/raw/update_cert_self.pem` | 服务器 `tls/cert.pem`，EC P-256，2026-10-13 到 2046 年。**现在用的是这张** | `B2:45:74:DC:…:BE:DD:20:2D` |
| `res/raw/update_cert_sakurafrp.pem` | SakuraFrp 自动 HTTPS 的证书（2026-09-23 到 2027-09-23），留作退路：隧道临时改回自动 HTTPS、指向 18480 也能用 | `E0:35:29:3C:…:32:11:0B:32` |

两张指纹在电脑上（经本机代理）和服务器上各取一次，结果一致。debug 的 `debug_network_security.xml` 里有同样的一段。TLS 在这里只管连接，不是安全边界：清单签名和 APK 哈希都在 TLS 之外另行校验。

`tls/` 目录要和签名密钥一样对待：私钥丢了或者换了，已安装的 App 就连不上，只能先发一个信任新证书的版本，再换服务器上的证书。不要删掉 `tls/` 后重跑 `setup.sh`。

最早用的是 SakuraFrp 自动 HTTPS。它续期时如果换了密钥，App 里固定的那张就对不上，所有手机都会查不到更新；改成 TCP 直通后不再依赖它。

核对隧道（`--trust` 让桌面端只信任这两张证书，和手机一致）：

```bash
tools/update-publisher/build/install/update-publisher/bin/update-publisher check \
  --base-url https://frp-end.com:11391/ --package cn.edu.ustc.scheduler \
  --public-key "$(grep ^updatePublicKey= gradle.properties | cut -d= -f2-)" \
  --trust "$(ls app/src/main/res/raw/update_cert_*.pem | paste -sd, -)"
```

（先 `./gradlew :tools:update-publisher:installDist`。）`publish-update.sh` 最后也会跑这一步。

## 权限和限制

- 新增 `REQUEST_INSTALL_PACKAGES`。用户第一次更新时要在系统里允许蜗壳日程“安装未知应用”。
- 系统一定会弹安装确认，不能静默更新。
- 安装包在 `cache/updates/`，系统清理缓存后要重新下载。只缓存当前要装的那个版本，其他的启动时删掉。
- 强制更新只拦住主界面。通知监听、提醒这些后台功能照常运行。
- 服务器和隧道都停了时，App 查不到更新，也不会弹窗（缓存里已有的强制更新除外）。
- 下载不支持断点续传，中断后从头下载。

## 测试和验收

- `:core:update:test` 15 条：签名往返、篡改和换钥拒绝、包名不符拒绝、不安全路径、强制规则（安全更新、大版本标记、版本名第一段）、跳过逻辑、本地假服务器上的拉取、404 和重定向、HTTPS 限制、下载校验（篡改、超长、截断、取消后不留文件、已下载的不重复下载）。
- `:tools:update-publisher:test` 2 条：打包结果能用公钥打开，未来版本的说明不进清单，引号和中文不走样；版本名不符、公钥不符、没写说明时拒绝。
- 2026-10-13 在 frp-end 上部署了容器，并发布了还没合并助教管理时编号为 0.6.0（versionCode 11）的测试版（合并后改为 0.7.0，见开发日志）；合并后发布了 0.7.0（versionCode 13），经公网 `check` 拉取、验签、下载核对通过。经 SSH 端口转发，以及经公网 `https://frp-end.com:11391/`（固定信任两张证书），用 `check` 拉取、验签、下载核对都通过。
- 隧道改成 TCP 直通、指向 18443 后，公网出示的是自己的证书（指纹和服务器上一致）。按手机的信任配置拉取、验签、下载 7,359,683 字节通过；只信任自己的证书时也通过；只信任 SakuraFrp 旧证书时按预期失败。
- 真机上的证书信任、弹窗、下载、权限引导和系统安装都**未验证**（当天没有连接手机）。

真机验证可以直接用公网地址装 release 包；也可以不经公网：把服务器的 18480 转发到电脑，再 `adb reverse` 给手机，用 `-PupdateDebugBaseUrl=http://127.0.0.1:18480/` 构建 debug 包。debug 签名和 release 不同，所以要测安装这一步，得在服务器上放一个 debug 签名、versionCode 更大的包，或者直接用两个 release 版本测。

## 待定问题

- 更新地址用的是 SakuraFrp 的节点域名，节点下线或换节点时地址会变，旧版本就找不到更新了。有自己的域名后可以换过去（同时让 App 信任系统 CA 签发的证书）。
- 要不要在后台（不打开应用时）检查更新并发通知。
- 强制更新在离线时也会挡住主界面，是否需要给离线用户留只读入口。
