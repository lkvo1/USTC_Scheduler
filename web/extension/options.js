const form = document.querySelector("form");
const status = document.querySelector("[role=status]");
const library = document.querySelector("#library"),
  user = document.querySelector("#user"),
  password = document.querySelector("#password");
async function message(msg) {
  const result = await chrome.runtime.sendMessage(msg);
  if (result.error) throw Error(result.error);
  return result.value;
}
async function refresh() {
  const saved = await message({ type: "info" });
  library.value = saved?.library || "";
  user.value = saved?.user || "";
  password.value = "";
  password.placeholder = saved ? "留空沿用当前账号的专用密码" : "";
}
async function action(work) {
  for (const button of form.querySelectorAll("button")) button.disabled = true;
  try {
    await work();
  } catch (e) {
    status.textContent = e.message;
  } finally {
    for (const button of form.querySelectorAll("button"))
      button.disabled = false;
  }
}
form.addEventListener("submit", (e) => {
  e.preventDefault();
  void action(async () => {
    status.textContent = "正在验证资料库…";
    await message({
      type: "save",
      library: library.value,
      user: user.value,
      password: password.value,
    });
    await refresh();
    status.textContent = "已保存。回到网页版即可查看日程。";
  });
});
document.querySelector("#forget").addEventListener("click", () => {
  if (
    !confirm("清空此浏览器中的账号、专用密码和资料库名称？云盘中的日程会保留。")
  )
    return;
  void action(async () => {
    await message({ type: "forget" });
    await refresh();
    status.textContent = "已清空此浏览器的连接信息。";
  });
});
chrome.storage.onChanged.addListener((changes, area) => {
  if (area === "local" && changes.connection) void refresh();
});
void action(refresh);
