import { useState } from "react";
import { CircleHelp } from "lucide-react";
import { Modal } from "./dialogs";
import { api, Data, Run } from "./data";

export function DriveSettings({ data, run }: { data: Data; run: Run }) {
  const [help, setHelp] = useState(false);
  const drive = data.drive || {};
  const [user, setUser] = useState(drive.user || ""),
    [library, setLibrary] = useState(drive.library || "蜗壳日程");
  const [password, setPassword] = useState(""),
    [busy, setBusy] = useState(false);
  async function submit(action: string, body: unknown) {
    setBusy(true);
    try {
      if (await run(() => api("drive/" + action, body))) setPassword("");
    } finally {
      setBusy(false);
    }
  }
  return (
    <section className="panel">
      <div className="driveTitle">
        <h2>跨设备同步</h2>
        <button
          type="button"
          className="icon"
          aria-label="云盘填写指引"
          title="云盘填写指引"
          onClick={() => setHelp(true)}
        >
          <CircleHelp size={20} />
        </button>
      </div>
      {help && (
        <Modal title="云盘填写指引" close={() => setHelp(false)}>
          <p>
            在科大云盘的「我的资料库」中新建个人资料库，例如「蜗壳日程」。把它的完整名称填到两端的「个人资料库名称」。再到云盘「设置 → WebDAV 账户」查看下图。
          </p>
          <img
            className="driveGuide"
            src={
              new URL(
                "../../app/src/main/res/drawable-nodpi/cloud_drive_guide.webp",
                import.meta.url,
              ).href
            }
            alt="科大云盘 WebDAV 访问页面，① 标出用户名，② 标出密码。"
          />
          <p>
            <b>① WebDAV 账号</b>　复制「用户名」一行的完整内容，包括 @
            后面的部分。
          </p>
          <p>
            <b>② WebDAV 专用密码</b>　填写你为 WebDAV
            设置的密码。「已设置」表示密码已经生效。忘记时可点「重置密码」，并更新所有使用它的设备。
          </p>
          <p>应用已内置 WebDAV 地址。两端填好后分别点「启用同步」。</p>
          <a
            href="https://pan.ustc.edu.cn/doc/zotero/"
            target="_blank"
            rel="noreferrer"
          >
            科大云盘官方说明 ↗
          </a>
        </Modal>
      )}
      <p>
        两端填写同一个科大云盘个人资料库，自动合并日程、完成状态、重复规则、订阅和课程缓存。附件保存在下载设备。
      </p>
      <form
        onSubmit={(e) => {
          e.preventDefault();
          void submit("setup", { enabled: true, user, library, password });
        }}
      >
        <label>
          个人资料库名称
          <input
            required
            value={library}
            onChange={(e) => setLibrary(e.target.value)}
          />
        </label>
        <label>
          WebDAV 账号
          <input
            required
            value={user}
            onChange={(e) => setUser(e.target.value)}
          />
        </label>
        <label>
          WebDAV 专用密码
          <input
            type="password"
            autoComplete="off"
            value={password}
            placeholder={drive.enabled ? "留空沿用已保存的密码" : ""}
            onChange={(e) => setPassword(e.target.value)}
          />
        </label>
        <div className="actions left">
          <button disabled={busy} className="primary">
            {drive.enabled ? "保存连接" : "启用同步"}
          </button>
          {drive.enabled && (
            <>
              <button
                type="button"
                disabled={busy}
                onClick={() => submit("sync", {})}
              >
                立即同步
              </button>
              <button
                type="button"
                disabled={busy}
                onClick={() => submit("setup", { enabled: false })}
              >
                暂停
              </button>
            </>
          )}
        </div>
      </form>
      <p role="status">
        {busy ? "正在连接科大云盘…" : drive.message || "尚未启用"}
        {drive.last
          ? " · 上次成功 " + new Date(drive.last).toLocaleString("zh-CN")
          : ""}
      </p>
    </section>
  );
}
