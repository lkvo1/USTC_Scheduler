import { hostPermission, modelEndpoint } from "./ai-endpoint.js";

const form = document.querySelector("form");
const endpoint = document.querySelector("#endpoint");
const model = document.querySelector("#model");
const key = document.querySelector("#key");
const clear = document.querySelector("#clear");
const status = document.querySelector("[role=status]");
let saved;

async function refresh() {
  ({ ai: saved } = await chrome.storage.local.get("ai"));
  endpoint.value = saved?.endpoint || "";
  model.value = saved?.model || "";
  key.value = "";
  key.placeholder = saved ? "接口地址未变时可留空沿用" : "";
  clear.hidden = !saved;
}

async function releaseHost(previous, next) {
  if (
    previous &&
    previous.hostname !== next?.hostname &&
    previous.hostname !== "pan.ustc.edu.cn"
  )
    await chrome.permissions.remove(hostPermission(previous));
}

async function update(work) {
  for (const button of form.querySelectorAll("button")) button.disabled = true;
  try {
    await work();
    await refresh();
  } catch (err) {
    status.textContent = err.message || "无法更新配置，请重试。";
  } finally {
    for (const button of form.querySelectorAll("button"))
      button.disabled = false;
  }
}

form.addEventListener("submit", (event) => {
  event.preventDefault();
  void update(async () => {
    const url = modelEndpoint(endpoint.value);
    const name = model.value.trim();
    const token =
      key.value.trim() || (saved?.endpoint === url.href && saved.key);
    if (!name || !token) throw Error("请填写模型名称和此接口的 API 密钥。");
    if (!(await chrome.permissions.request(hostPermission(url))))
      throw Error("需要允许扩展访问所填接口才能保存配置。");
    const previous = saved && new URL(saved.endpoint);
    await chrome.storage.local.set({
      ai: {
        endpoint: url.href,
        model: name,
        key: token,
        revision: crypto.randomUUID(),
      },
    });
    await releaseHost(previous, url);
    status.textContent = "已保存。回到网页版即可识别日程。";
  });
});

clear.addEventListener("click", () => {
  if (!confirm("清除此浏览器中的 API 地址、模型和密钥？")) return;
  void update(async () => {
    const previous = saved && new URL(saved.endpoint);
    await chrome.storage.local.remove("ai");
    await releaseHost(previous);
    status.textContent = "已清除本浏览器的 API 配置。";
  });
});
chrome.storage.onChanged.addListener((changes, area) => {
  if (area === "local" && changes.ai) void refresh();
});
void refresh().catch(() => {
  status.textContent = "无法读取本地配置，请刷新后重试。";
});
