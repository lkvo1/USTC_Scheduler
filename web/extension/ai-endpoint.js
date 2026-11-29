export function modelEndpoint(value) {
  let url;
  try {
    url = new URL(value.trim());
  } catch {
    throw Error("请填写完整的 HTTPS 接口地址。");
  }
  if (
    url.protocol !== "https:" ||
    url.username ||
    url.password ||
    url.search ||
    url.hash
  )
    throw Error("请使用不含账号、查询参数或片段的 HTTPS 接口地址。");
  const path = url.pathname.replace(/\/+$/, "");
  url.pathname = path.endsWith("/chat/completions")
    ? path
    : path + "/chat/completions";
  return url;
}

export function hostPermission(url) {
  return { origins: ["https://" + url.hostname + "/*"] };
}
