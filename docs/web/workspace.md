# 蜗壳日程网页版

用电脑上的 Chrome 或 Edge 打开[蜗壳日程](https://frp-end.com:11391/web/)。首次使用需要安装云盘扩展。在「设置」下载 ZIP、解压并保留这个文件夹。在浏览器的扩展管理页打开开发者模式，选择「加载已解压的扩展程序」，选中包含 `manifest.json` 的文件夹。安装后刷新网页。

现有 Sakura FRP 隧道使用发布服务器的自签名证书。浏览器提示证书不受信任时，先通过仓库中独立取得的[发布服务器证书](../../app/src/main/res/raw/update_cert_self.pem)核对并信任它。证书 SHA-256 指纹为 `B2:45:74:DC:1C:AA:8C:B1:CB:D5:10:68:4F:75:54:D7:3A:D8:3F:34:C5:4E:BD:C8:84:E1:E0:D9:BE:DD:20:2D`。

## 连接自己的资料库

1. 在科大云盘创建个人资料库，在云盘设置中开通 WebDAV 并设置专用密码。[科大云盘说明](https://pan.ustc.edu.cn/doc/zotero/)
2. 在网页的「设置 → 打开连接设置」进入扩展页，填写资料库名称、WebDAV 账号和专用密码，选择「验证并保存」。要与 Android 同步，请在手机上指定同一资料库。
3. 回到网页即可查看周历、编辑日程、标记完成或跳过一次、导出 ICS，以及阅读云盘中已有的课程摘要和订阅来源。网页每分钟重新读取一次，手动刷新也会读取。写入需要网络，界面在云盘确认后才显示已保存。
4. 关闭浏览器之后，扩展会保留连接信息。可在网页设置或扩展设置选择「清空连接信息」，云盘上的日程和其他设备保留。移除扩展或删除浏览器配置也会清空本机连接。

## 数据流

- 发布服务器通过 Sakura FRP 提供静态 HTML、脚本、字体和扩展下载。网页路由仅允许读取，关闭访问日志，内容安全策略禁止网页发起网络数据请求。
- 网页只与已安装的扩展交换日程操作和显示内容。扩展只接受正式站点顶层网页的消息；账号和密码只在扩展设置页填写。连接信息使用 `chrome.storage.local`，保留在当前浏览器配置中。网页数据保存在科大云盘，打开页面期间临时放在内存中。
- 扩展直接通过 HTTPS 向 `pan.ustc.edu.cn/seafdav/` 发出目录、读取和写入请求；使用 Android 的 `woke-v1-<设备 UUID>.json` 格式，按字段合并，同一时钟的删除优先。网页刷新会读取包括自身在内的所有设备文件，每次修改前也会重读。单文件上限为 32 MiB。
- 校园登录、邮箱采集、截图识别及 BB 附件下载使用 Android。网页展示手机已同步到云盘的课程栏目和订阅信息。旧桌面端已有的云盘日程会随同一资料库读取；仅在旧桌面 SQLite 中的记录，可使用原版先同步再打开网页。

## 维护部署

在 `web/` 运行 `npm ci`、`npm test`、`npm run build`（Node 22.12+ 或 24，Python 3 用于生成扩展 ZIP）。产物在 `web/dist/`。服务器只需现有的更新站点 Nginx。部署脚本会核对线上配置，先更新静态资源，再替换页面，测试配置后热加载 Nginx。

以下命令在仓库根目录的 PowerShell 中执行。SSH 使用发版机现有的连接方式。

```powershell
$stage = ssh -p 12121 bingzi@frp-end.com 'mktemp -d ustc-web.XXXXXXXX'
scp -P 12121 -r web/dist scripts/update-server/nginx.conf scripts/update-server/install-web.sh "bingzi@frp-end.com:${stage}/"
ssh -p 12121 bingzi@frp-end.com "bash $stage/install-web.sh"
```

公网路径为 `/web/`，更新清单和 APK 仍使用各自原有路径。扩展只接受 `https://frp-end.com:11391/web/` 及其 `index.html`。更换域名或端口时，需同步修改扩展的消息来源校验、清单和入口链接，重新构建并让浏览器重新加载扩展。
