import assert from "node:assert/strict";
import { test } from "node:test";
import { createHash } from "node:crypto";
import { readFile } from "node:fs/promises";
import { drive, listing, directory } from "../extension/drive.js";
import { replica, workspace } from "../extension/replica.js";

const phone = "11111111-1111-4111-8111-111111111111";
const browser = "22222222-2222-4222-8222-222222222222";
const id = "33333333-3333-4333-8333-333333333333";
const file = "woke-v1-" + phone + ".json";
const base = directory("蜗壳日程");
function document(title = "实验", live = true) {
  return {
    version: 1,
    records: {
      ["event/" + id]: {
        "@live": [1, phone, live],
        title: [2, phone, title],
        priority: [1, phone, 2],
        minutes: [1, phone, 30],
        repeat: [1, phone, "none"],
        start: [1, phone, "2026-11-28T12:30"],
      },
    },
  };
}
test("only direct DAV response hrefs in the configured library are read", () => {
  const names = [
    base + file,
    "./" + file,
    "../" + file,
    "https://example.org/" + file,
  ];
  const xml =
    '<D:multistatus xmlns:D="DAV:">' +
    names
      .map((h) => "<D:response><D:href>" + h + "</D:href></D:response>")
      .join("") +
    "</D:multistatus>";
  assert.deepEqual(listing(xml, base), [file]);
  assert.throws(() => listing("<html/>", base));
  for (const s of [".", "..", "a/b", "a\\b", ""])
    assert.throws(() => directory(s));
});
test("directory, reads and uploads send credentials exclusively to the fixed DAV endpoint", async (t) => {
  const calls = [];
  t.mock.method(globalThis, "fetch", async (url, opts) => {
    calls.push([url, opts]);
    if (opts.method === "PROPFIND")
      return new Response('<d:multistatus xmlns:d="DAV:"/>', { status: 207 });
    return new Response("{}");
  });
  const dav = drive({
    library: "蜗壳日程",
    user: "测试",
    password: "synthetic",
  });
  await dav.files();
  await dav.get(file);
  await dav.put(browser, {});
  assert.deepEqual(
    calls.map((c) => c[1].method),
    ["PROPFIND", "GET", "PUT"],
  );
  for (const [url, opts] of calls) {
    assert.ok(url.startsWith(base));
    assert.equal(opts.redirect, "error");
    assert.equal(opts.cache, "no-store");
    assert.equal(
      opts.headers.Authorization,
      "Basic " + Buffer.from("测试:synthetic").toString("base64"),
    );
    assert.ok(!url.includes("synthetic") && !opts.body?.includes("synthetic"));
  }
  await assert.rejects(dav.get("https://example.org"), /文件名/);
});
test("field merges follow Android clocks and delete wins a tie", () => {
  const r = replica();
  r.merge(document());
  r.merge({
    version: 1,
    records: {
      ["event/" + id]: {
        "@live": [1, browser, true],
        title: [2, browser, "网页标题"],
        location: [1, browser, "东区"],
      },
    },
  });
  assert.equal(r.project().events[0].title, "网页标题");
  assert.equal(r.project().events[0].priority, 2);
  r.merge(document("实验", false));
  assert.equal(r.project().events.length, 0);
});
test("mutations reread peers and own copy, preserve other fields and surface failed uploads", async () => {
  const docs = new Map([[file, document()]]);
  const dav = {
    files: async () => [...docs.keys()],
    get: async (n) => structuredClone(docs.get(n)),
    put: async (d, r) =>
      docs.set(
        "woke-v1-" + d + ".json",
        structuredClone({ version: 1, records: r }),
      ),
  };
  await workspace(dav, browser, {
    type: "event",
    id,
    changes: { title: "新标题" },
  });
  await workspace(dav, browser, {
    type: "mark",
    id,
    date: "2026-11-28",
    state: "done",
  });
  const s = await workspace(dav, browser);
  assert.equal(s.events[0].priority, 2);
  assert.equal(s.events[0].title, "新标题");
  assert.equal(s.states[0].state, "done");
  await assert.rejects(
    workspace(
      {
        ...dav,
        put: async () => {
          throw Error("offline");
        },
      },
      browser,
      { type: "delete", id },
    ),
    /offline/,
  );
  assert.equal((await workspace(dav, browser)).events.length, 1);
  await workspace(dav, browser, { type: "delete", id });
  assert.deepEqual((await workspace(dav, browser)).states, []);
  await assert.rejects(
    workspace(dav, browser, {
      type: "event",
      id,
      changes: { title: "旧窗口" },
    }),
    /删除/,
  );
});
test("a corrupt peer aborts the operation before writing", async () => {
  const dav = {
    files: async () => [file],
    get: async () => ({ version: 2, records: {} }),
    put: async () => assert.fail("unexpected PUT"),
  };
  await assert.rejects(workspace(dav, browser, { type: "delete", id }), /格式/);
});
test("manifest ID matches the website and only the drive has permanent host access", async () => {
  const manifest = JSON.parse(
    await readFile(new URL("../extension/manifest.json", import.meta.url)),
  );
  const id = createHash("sha256")
    .update(Buffer.from(manifest.key, "base64"))
    .digest("hex")
    .slice(0, 32)
    .replace(/./g, (c) => String.fromCharCode(97 + parseInt(c, 16)));
  const bridge = await readFile(
    new URL("../src/extension.ts", import.meta.url),
    "utf8",
  );
  assert.ok(bridge.includes(id));
  assert.deepEqual(manifest.permissions, ["storage"]);
  assert.deepEqual(manifest.host_permissions, ["https://pan.ustc.edu.cn/*"]);
  assert.deepEqual(manifest.optional_host_permissions, ["https://*/*"]);
});
