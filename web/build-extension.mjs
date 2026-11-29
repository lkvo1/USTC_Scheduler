import { build } from "vite";
import { cp, mkdir, mkdtemp, rm } from "node:fs/promises";
import { tmpdir } from "node:os";
import path from "node:path";
import { fileURLToPath } from "node:url";
import { execFileSync } from "node:child_process";

const web = path.dirname(fileURLToPath(import.meta.url));
const temp = await mkdtemp(path.join(tmpdir(), "woke-drive-"));
try {
  const out = path.join(temp, "woke-drive");
  await build({
    configFile: false,
    publicDir: false,
    build: {
      outDir: out,
      emptyOutDir: false,
      minify: false,
      lib: {
        entry: path.join(web, "extension/worker.js"),
        formats: ["es"],
        fileName: () => "worker.js",
      },
    },
  });
  for (const name of [
    "manifest.json",
    "options.html",
    "options.css",
    "options.js",
    "ai-settings.html",
    "ai-settings.js",
    "ai-endpoint.js",
  ])
    await cp(path.join(web, "extension", name), path.join(out, name));
  const dist = path.join(web, "dist");
  await mkdir(dist, { recursive: true });
  execFileSync(
    process.platform === "win32" ? "python" : "python3",
    ["-m", "zipfile", "-c", path.join(dist, "woke-drive.zip"), "woke-drive"],
    { cwd: temp },
  );
} finally {
  await rm(temp, { recursive: true, force: true });
}
