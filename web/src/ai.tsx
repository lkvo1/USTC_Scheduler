import { useEffect, useState } from "react";
import type { Entry, Run } from "./data";
import { request } from "./extension";

type Config = { origin: string; model: string; revision: string };
type Candidate = Omit<Entry, "id" | "pattern">;
type Selection = { id: string; changes: Candidate; selected: boolean };

function useApi() {
  const [config, setConfig] = useState<Config | null>(null);
  const [available, setAvailable] = useState<boolean | null>(null);
  useEffect(() => {
    let sequence = 0;
    async function refresh() {
      const current = ++sequence;
      try {
        const result = await request<Config | null>({ type: "aiStatus" });
        if (current === sequence) {
          setConfig(result);
          setAvailable(true);
        }
      } catch {
        if (current === sequence) {
          setConfig(null);
          setAvailable(false);
        }
      }
    }
    void refresh();
    window.addEventListener("focus", refresh);
    return () => {
      sequence++;
      window.removeEventListener("focus", refresh);
    };
  }, []);
  return { config, available };
}

function ApiSetup({ config, available }: ReturnType<typeof useApi>) {
  const [error, setError] = useState("");
  return (
    <div className="apiSetup">
      {available === null ? (
        <p role="status">正在读取本地配置…</p>
      ) : available ? (
        <>
          <p>
            {config
              ? `已配置 ${config.model} · ${config.origin}`
              : "尚未配置 AI 接口。"}
          </p>
          <button
            type="button"
            className="tonal"
            onClick={() =>
              void request({ type: "aiSettings" }).catch(() =>
                setError("无法打开扩展设置，请刷新后重试。"),
              )
            }
          >
            配置 API
          </button>
        </>
      ) : (
        <>
          <p>
            此站点需要 1.2
            或更新版本的云盘扩展。解压后在扩展管理页加载或重新加载，再刷新网页。
          </p>
          <a href="./woke-drive.zip" download>
            下载最新版扩展
          </a>
        </>
      )}
      {error && <p role="alert">{error}</p>}
    </div>
  );
}

export function AiSettings() {
  const api = useApi();
  return (
    <>
      <p>
        使用自己的 Chat Completions 兼容接口。API
        地址、模型和密钥保存在当前浏览器的扩展里。
      </p>
      <ApiSetup {...api} />
    </>
  );
}

function readImage(file: File): Promise<string> {
  if (
    !["image/jpeg", "image/png", "image/webp"].includes(file.type) ||
    !file.size ||
    file.size > 4 * 1024 * 1024
  )
    throw Error("请选择 4 MiB 以内的 JPG、PNG 或 WebP 图片。");
  return new Promise((resolve, reject) => {
    const reader = new FileReader();
    reader.onload = () => resolve(String(reader.result));
    reader.onerror = () => reject(Error("图片读取失败，请重新选择。"));
    reader.readAsDataURL(file);
  });
}

export function AiImport({
  run,
  close,
  connected,
}: {
  run: Run;
  close: () => void;
  connected: boolean;
}) {
  const api = useApi();
  const [kind, setKind] = useState<"text" | "image">("text");
  const [text, setText] = useState("");
  const [file, setFile] = useState<File | null>(null);
  const [rows, setRows] = useState<Selection[]>([]);
  const [notice, setNotice] = useState("");
  const [pending, setPending] = useState(false);
  const selected = rows.filter((row) => row.selected);

  function resetResults() {
    setRows([]);
    setNotice("");
  }
  async function analyze() {
    if (!api.config || pending) return;
    resetResults();
    setPending(true);
    try {
      const input =
        kind === "text" ? { text } : { image: await readImage(file!) };
      const result = await request<Candidate[]>({
        type: "recognize",
        revision: api.config.revision,
        kind,
        ...input,
      });
      setRows(
        result.map((changes) => ({
          id: crypto.randomUUID(),
          changes,
          selected: true,
        })),
      );
      if (!result.length)
        setNotice("没有识别到日程，可以补充时间或换一张清晰的截图。");
    } catch (err) {
      setNotice(err instanceof Error ? err.message : "识别失败，请重试。");
    } finally {
      setPending(false);
    }
  }
  async function save() {
    if (pending || !connected || !selected.length) return;
    setPending(true);
    try {
      const entries = selected.map(({ id, changes }) => ({ id, changes }));
      if (
        await run(
          (device) => request({ type: "import", device, entries }),
          "已处理所选日程，同名同时间的已有项已跳过。",
        )
      )
        close();
    } finally {
      setPending(false);
    }
  }
  return (
    <div className="aiImport">
      <ApiSetup {...api} />
      <div className="filters" aria-label="识别内容">
        {(["text", "image"] as const).map((option) => (
          <button
            type="button"
            key={option}
            disabled={pending}
            aria-pressed={kind === option}
            onClick={() => {
              if (kind !== option) {
                setKind(option);
                resetResults();
              }
            }}
          >
            {option === "text" ? "文字处理" : "图片处理"}
          </button>
        ))}
      </div>
      <div hidden={kind !== "text"}>
        <label>
          通知原文
          <textarea
            rows={4}
            maxLength={32000}
            value={text}
            disabled={pending}
            placeholder="在这里粘贴通知或输入安排"
            onChange={(e) => {
              setText(e.target.value);
              resetResults();
            }}
          />
        </label>
      </div>
      <div hidden={kind !== "image"}>
        <label>
          日程截图（JPG、PNG、WebP，最多 4 MiB）
          <input
            type="file"
            accept="image/jpeg,image/png,image/webp"
            disabled={pending}
            onChange={(e) => {
              setFile(e.target.files?.[0] ?? null);
              resetResults();
            }}
          />
        </label>
      </div>
      {api.config && (
        <small>
          识别时会将{kind === "text" ? "通知原文" : "所选截图"}发送到{" "}
          {api.config.origin}。
        </small>
      )}
      <button
        className="tonal"
        type="button"
        disabled={
          !api.config || pending || !(kind === "text" ? text.trim() : file)
        }
        onClick={() => void analyze()}
      >
        {pending && !rows.length ? "正在识别…" : "识别并预览"}
      </button>
      {notice && <p role="status">{notice}</p>}
      {rows.length > 0 && (
        <section className="aiResults">
          <h3>识别到 {rows.length} 项日程</h3>
          {rows.map((row) => (
            <label key={row.id}>
              <input
                type="checkbox"
                checked={row.selected}
                disabled={pending}
                onChange={() =>
                  setRows(
                    rows.map((item) =>
                      item.id === row.id
                        ? { ...item, selected: !item.selected }
                        : item,
                    ),
                  )
                }
              />
              <span>
                <b>{row.changes.title}</b>
                <small>
                  {[
                    row.changes.kind,
                    row.changes.start.replace("T", " ") || "日期待确认",
                    row.changes.minutes ? row.changes.minutes + " 分钟" : "",
                    row.changes.location,
                  ]
                    .filter(Boolean)
                    .join(" · ")}
                </small>
                {row.changes.notes && <small>{row.changes.notes}</small>}
              </span>
            </label>
          ))}
          <button
            type="button"
            className="primary"
            disabled={!connected || pending || !selected.length}
            onClick={() => void save()}
          >
            添加所选（{selected.length}）
          </button>
        </section>
      )}
    </div>
  );
}
