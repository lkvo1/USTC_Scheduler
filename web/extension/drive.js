import { SaxesParser } from "saxes";

const base = "https://pan.ustc.edu.cn/seafdav/";
const limit = 32 * 1024 * 1024;
const filename = /^woke-v1-[0-9a-f-]{36}\.json$/;
const xml =
  '<d:propfind xmlns:d="DAV:"><d:prop><d:resourcetype/></d:prop></d:propfind>';

export function directory(library) {
  if (
    typeof library !== "string" ||
    !library.trim() ||
    /[/\\\x00-\x1f]/.test(library) ||
    [".", ".."].includes(library.trim())
  )
    throw Error("请填写个人资料库的完整名称。");
  return base + encodeURIComponent(library.trim()) + "/";
}

export function listing(body, dir) {
  const names = new Set();
  const directoryUrl = new URL(dir);
  const folder = decodeURIComponent(directoryUrl.pathname);
  const tags = [];
  let href = "",
    valid = false;
  const parser = new SaxesParser({ xmlns: true });
  parser.on("doctype", () => {
    throw Error("云盘目录格式异常。");
  });
  parser.on("opentag", (tag) => {
    tags.push(tag.uri === "DAV:" ? tag.local : "");
    if (tags.length === 1) valid = tags[0] === "multistatus";
    if (tags.at(-1) === "href") href = "";
  });
  parser.on("text", (value) => {
    if (tags.at(-1) === "href") href += value;
  });
  parser.on("closetag", () => {
    if (tags.join("/") === "multistatus/response/href") {
      const target = new URL(href.trim(), dir);
      const name = target.pathname.split("/").at(-1);
      if (
        filename.test(name) &&
        target.origin === directoryUrl.origin &&
        !target.search && !target.hash &&
        decodeURIComponent(target.pathname) === folder + name
      ) names.add(name);
    }
    tags.pop();
  });
  parser.write(body).close();
  if (!valid) throw Error("云盘未返回 WebDAV 目录。");
  return [...names];
}

async function readText(response) {
  if (!response.body) return "";
  const reader = response.body.getReader();
  const decoder = new TextDecoder("utf-8", { fatal: true });
  let length = 0,
    text = "";
  while (true) {
    const { done, value } = await reader.read();
    if (done) return text + decoder.decode();
    length += value.byteLength;
    if (length > limit) {
      await reader.cancel();
      throw Error("云盘文件超过 32 MiB。");
    }
    text += decoder.decode(value, { stream: true });
  }
}

export function drive(config) {
  const dir = directory(config.library);
  const credential = new TextEncoder().encode(
    config.user + ":" + config.password,
  );
  const auth =
    "Basic " +
    btoa(Array.from(credential, (b) => String.fromCharCode(b)).join(""));
  async function request(method, name, body) {
    if (name && !filename.test(name)) throw Error("无效的云盘文件名。");
    const headers = { Authorization: auth };
    if (method === "PROPFIND")
      Object.assign(headers, { Depth: "1", "Content-Type": "application/xml" });
    if (method === "PUT") {
      if (new TextEncoder().encode(body).length > limit)
        throw Error("同步文件超过 32 MiB，未上传。");
      headers["Content-Type"] = "application/json";
    }
    const response = await fetch(dir + name, {
      method,
      headers,
      body,
      redirect: "error",
      credentials: "omit",
      cache: "no-store",
      referrerPolicy: "no-referrer",
      signal: AbortSignal.timeout(25000),
    });
    if ([401, 403].includes(response.status))
      throw Error("云盘拒绝访问，请核对 WebDAV 账号和专用密码。");
    if (response.status === 404)
      throw Error("云盘目录或文件不存在，请核对资料库名称后刷新。");
    if (!response.ok)
      throw Error("云盘返回 HTTP " + response.status + "，请稍后刷新。");
    if (method === "PROPFIND" && response.status !== 207)
      throw Error("未收到有效的云盘目录。");
    return method === "PUT" ? undefined : readText(response);
  }
  return {
    files: async () => listing(await request("PROPFIND", "", xml), dir),
    get: async (name) => JSON.parse(await request("GET", name)),
    put: (device, records) =>
      request(
        "PUT",
        "woke-v1-" + device + ".json",
        JSON.stringify({ version: 1, records }),
      ),
  };
}
