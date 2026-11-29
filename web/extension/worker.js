import { drive, directory } from "./drive.js";
import { workspace } from "./replica.js";
import { hostPermission } from "./ai-endpoint.js";
import { recognize } from "./recognize.js";

const origins = new Set([
  "https://day.openlujiang.top",
  "https://frp-end.com:11391",
]);
const watchers = new Set();
let queue = Promise.resolve();

function trusted(sender) {
  if (!sender.url || sender.frameId !== 0 || sender.id) return false;
  const page = new URL(sender.url);
  return (
    origins.has(page.origin) &&
    ["/web/", "/web/index.html"].includes(page.pathname)
  );
}
function changed(message = "connection-changed", sourceTab) {
  for (const port of watchers) {
    if (sourceTab !== undefined && port.sender?.tab?.id === sourceTab) continue;
    try {
      port.postMessage(message);
    } catch {
      watchers.delete(port);
    }
  }
}
function respond(work, send, serialized = true) {
  const task = serialized ? queue.then(work) : work();
  if (serialized) queue = task.catch(() => {});
  task.then(
    (value) => send({ value }),
    (error) =>
      send({
        error:
          serialized &&
          (error instanceof TypeError || error.name === "TimeoutError")
            ? "无法连接科大云盘，请检查网络后重试。"
            : error.message || "云盘操作失败。",
      }),
  );
  return true;
}
async function forget() {
  await chrome.storage.local.remove("connection");
  changed();
}
chrome.runtime.onConnectExternal.addListener((port) => {
  if (!trusted(port.sender) || port.name !== "workspace")
    return port.disconnect();
  watchers.add(port);
  port.onDisconnect.addListener(() => watchers.delete(port));
});
chrome.runtime.onMessageExternal.addListener((msg, sender, send) => {
  if (!trusted(sender)) return false;
  if (["aiSettings", "aiStatus", "recognize"].includes(msg.type)) {
    return respond(
      async () => {
        if (msg.type === "aiSettings") {
          await chrome.tabs.create({
            url: chrome.runtime.getURL("ai-settings.html"),
          });
          return true;
        }
        const { ai } = await chrome.storage.local.get("ai");
        const url = ai && new URL(ai.endpoint);
        const ready =
          ai && (await chrome.permissions.contains(hostPermission(url)));
        if (msg.type === "aiStatus")
          return ready
            ? { origin: url.origin, model: ai.model, revision: ai.revision }
            : null;
        if (!ready || msg.revision !== ai.revision)
          throw Error("API 配置已变更，请核对当前模型后重试。");
        return recognize(ai, msg);
      },
      send,
      false,
    );
  }
  return respond(async () => {
    const { connection } = await chrome.storage.local.get("connection");
    if (msg.type === "options") {
      await chrome.runtime.openOptionsPage();
      return true;
    }
    if (msg.type === "status") return connection?.device ?? null;
    if (!connection || msg.device !== connection.device)
      throw Error("云盘连接已更改，请刷新网页。");
    if (msg.type === "forget") {
      await forget();
      return true;
    }
    if (!["load", "event", "delete", "mark", "import"].includes(msg.type))
      throw Error("未知操作。");
    const data = await workspace(
      drive(connection),
      connection.device,
      msg.type === "load" ? null : msg,
    );
    if (msg.type !== "load") changed("data-changed", sender.tab?.id);
    return data;
  }, send);
});
chrome.runtime.onMessage.addListener((msg, sender, send) => {
  if (
    sender.id !== chrome.runtime.id ||
    sender.url !== chrome.runtime.getURL("options.html")
  )
    return false;
  return respond(async () => {
    const { connection } = await chrome.storage.local.get("connection");
    if (msg.type === "info")
      return connection
        ? { user: connection.user, library: connection.library }
        : null;
    if (msg.type === "forget") {
      await forget();
      return true;
    }
    if (msg.type !== "save") throw Error("未知操作。");
    const user = msg.user.trim(),
      library = msg.library.trim();
    directory(library);
    const same = connection?.user === user && connection.library === library;
    const password = msg.password || (same && connection.password);
    if (!user || user.includes(":") || !password)
      throw Error("请填写 WebDAV 账号和专用密码。");
    const next = {
      user,
      library,
      password,
      device: same ? connection.device : crypto.randomUUID(),
    };
    await drive(next).files();
    await chrome.storage.local.set({ connection: next });
    changed();
    return true;
  }, send);
});
chrome.action.onClicked.addListener(() => chrome.runtime.openOptionsPage());
