import assert from "node:assert/strict";
import test from "node:test";
import { hostPermission, modelEndpoint } from "../extension/ai-endpoint.js";
import { recognize } from "../extension/recognize.js";
import { workspace } from "../extension/replica.js";

const config = {
  endpoint: "https://example.org:8443/v1/",
  key: "test-only",
  model: "test-vision",
};
const text = { kind: "text", text: "明天下午三点在西区开会" };
const task = {
  title: "开会",
  kind: "活动",
  start: "2026-11-30T15:00",
  location: "西区",
};
const reply = (content) =>
  Response.json({ choices: [{ message: { content } }] });

test("model requests use the configured HTTPS endpoint and never follow redirects", async () => {
  const url = modelEndpoint(config.endpoint);
  assert.equal(url.href, "https://example.org:8443/v1/chat/completions");
  assert.equal(modelEndpoint(url.href).href, url.href);
  assert.deepEqual(hostPermission(url), { origins: ["https://example.org/*"] });
  for (const bad of [
    "http://example.org",
    "https://user@example.org/",
    "https://example.org/?key=x",
    "file:///tmp",
  ])
    assert.throws(() => modelEndpoint(bad));
  const rows = await recognize(
    config,
    text,
    async (destination, options) => {
      assert.equal(destination, url.href);
      assert.equal(options.redirect, "error");
      assert.equal(options.credentials, "omit");
      assert.equal(options.headers.Authorization, "Bearer test-only");
      const body = JSON.parse(options.body);
      assert.equal(body.model, config.model);
      assert.equal(body.messages[1].content, text.text);
      assert.match(body.messages[0].content, /2026.*11.*30/);
      assert.ok(!options.body.includes(config.key));
      return reply(JSON.stringify([task, { title: "整理笔记", start: null }]));
    },
    new Date("2026-11-29T17:00:00Z"),
  );
  assert.equal(rows[0].start, task.start);
  assert.equal(rows[1].start, "");
  assert.equal(rows[1].source, "AI 识别");
});

test("screenshots are inline images and an empty result stays empty", async () => {
  const image = "data:image/png;base64,dGVzdA==";
  const rows = await recognize(
    config,
    { kind: "image", image },
    async (_, options) => {
      assert.deepEqual(JSON.parse(options.body).messages[1].content, [
        { type: "image_url", image_url: { url: image } },
      ]);
      return reply("[]");
    },
  );
  assert.deepEqual(rows, []);
  for (const input of [
    { kind: "image", image: "https://other.invalid/pic" },
    { kind: "text", text: " " },
  ])
    await assert.rejects(
      recognize(config, input, () => assert.fail("unexpected fetch")),
      /请输入/,
    );
});

test("invalid AI results and service errors do not become schedules or echo response secrets", async () => {
  for (const content of [
    "not JSON",
    "{}",
    '[{"title":""}]',
    '[{"title":"x","start":"2026-02-30T08:00"}]',
  ])
    await assert.rejects(
      recognize(config, text, async () => reply(content)),
      /识别结果|模型没有返回/,
    );
  await assert.rejects(
    recognize(
      config,
      text,
      async () => new Response(config.key, { status: 401 }),
    ),
    /拒绝访问/,
  );
});

test("selected candidates are saved together, with duplicate and retry protection", async () => {
  const [changes] = await recognize(config, text, async () =>
    reply(JSON.stringify([task])),
  );
  const device = crypto.randomUUID();
  let records,
    writes = 0;
  const dav = {
    files: async () => (records ? ["mine"] : []),
    get: async () => ({ version: 1, records: structuredClone(records) }),
    put: async (_, next) => {
      writes++;
      records = structuredClone(next);
    },
  };
  const entries = [
    changes,
    { ...changes },
    { ...changes, title: "交报告" },
  ].map((item) => ({
    id: crypto.randomUUID(),
    changes: item,
  }));
  const op = { type: "import", entries };
  await assert.rejects(
    workspace(dav, device, {
      ...op,
      entries: [
        entries[0],
        {
          id: crypto.randomUUID(),
          changes: { ...changes, title: "无效项", minutes: -1 },
        },
      ],
    }),
  );
  assert.equal(writes, 0);
  assert.equal((await workspace(dav, device, op)).events.length, 2);
  assert.equal((await workspace(dav, device, op)).events.length, 2);
  assert.equal(writes, 1);
});
