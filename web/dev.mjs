// Run Vite behind the authenticated JVM service. A backend edit rebuilds and reopens the same database.
import { spawn } from "node:child_process";
import { watch } from "node:fs";
import { createServer as createPortProbe } from "node:net";
import { fileURLToPath } from "node:url";
import path from "node:path";
import os from "node:os";
import { createServer } from "vite";

const root = fileURLToPath(new URL("../", import.meta.url));
const windows = process.platform === "win32";
const gradle = path.join(root, windows ? "gradlew.bat" : "gradlew");
const launcher = path.join(
  root,
  "desktop/server/build/install/woke/bin",
  windows ? "woke.bat" : "woke",
);
const env = {
  ...process.env,
  WOKE_DATA_DIR:
    process.env.WOKE_DATA_DIR || path.join(os.homedir(), ".woke-scheduler-dev"),
};
function run(command, args) {
  return new Promise((resolve, reject) => {
    const child = spawn(
      windows ? path.relative(root, command) : command,
      args,
      {
        cwd: root,
        env,
        stdio: "inherit",
        shell: windows,
      },
    );
    child.once("error", reject);
    child.once("exit", (code) =>
      code === 0 ? resolve() : reject(Error("命令退出，状态 " + code)),
    );
  });
}
const port = await new Promise((resolve, reject) => {
  const probe = createPortProbe();
  probe.once("error", reject);
  probe.listen(0, "127.0.0.1", () => {
    const chosen = probe.address().port;
    probe.close(() => resolve(chosen));
  });
});
const vite = await createServer({
  root: path.join(root, "web"),
  server: {
    host: "127.0.0.1",
    port,
    strictPort: true,
    hmr: { host: "127.0.0.1", clientPort: port },
    fs: { strict: true, allow: [path.join(root, "web")] },
  },
});
await vite.listen();
env.WOKE_VITE_PORT = String(vite.httpServer.address().port);
let building = false,
  pending = false,
  stopping = false,
  timer;
async function rebuild(first) {
  if (building) {
    pending = true;
    return;
  }
  building = true;
  try {
    if (!first) await run(launcher, ["web", "stop"]);
    await run(gradle, ["-q", ":desktop:server:installDist"]);
    await run(launcher, [
      "web",
      "start",
      ...(process.argv.includes("--no-open") ? ["--no-open"] : []),
    ]);
    if (!first) vite.ws.send({ type: "full-reload" });
  } catch (e) {
    console.error(e.message);
  } finally {
    building = false;
    if (pending && !stopping) {
      pending = false;
      await rebuild(false);
    }
  }
}
await rebuild(true);
const watchers = [
  "desktop/server/src",
  "core/rules/src",
  "core/triage/src",
  "core/campus/src",
  "core/mail/src",
].map((dir) =>
  watch(path.join(root, dir), { recursive: true }, () => {
    clearTimeout(timer);
    timer = setTimeout(() => void rebuild(false), 350);
  }),
);
async function stop() {
  if (stopping) return;
  stopping = true;
  clearTimeout(timer);
  watchers.forEach((w) => w.close());
  try {
    await run(launcher, ["web", "stop"]);
  } finally {
    await vite.close();
    process.exit(0);
  }
}
process.on("SIGINT", stop);
process.on("SIGTERM", stop);
