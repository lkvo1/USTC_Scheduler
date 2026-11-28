import React, { useEffect, useRef, useState } from "react";
import {
  X,
  ImagePlus,
  ClipboardPaste,
  Upload,
  Check,
  RotateCw,
  Trash2,
} from "lucide-react";
import { api, Entry, Model, Job, Run, Occurrence } from "./data";
export function Modal({
  title,
  close,
  children,
}: {
  title: string;
  close: () => void;
  children: React.ReactNode;
}) {
  const ref = useRef<HTMLDialogElement>(null);
  const [failure, setFailure] = useState("");
  useEffect(() => {
    const show = (e: Event) => setFailure((e as CustomEvent<string>).detail);
    window.addEventListener("woke:error", show);
    return () => window.removeEventListener("woke:error", show);
  }, []);
  useEffect(() => {
    const el = ref.current!;
    el.showModal();
    return () => el.close();
  }, []);
  return (
    <dialog
      ref={ref}
      onCancel={(e) => {
        e.preventDefault();
        close();
      }}
    >
      <div className="dialogHead">
        <h2>{title}</h2>
        <button className="icon" aria-label="关闭" onClick={close}>
          <X />
        </button>
      </div>
      {children}
      {failure && <p role="alert">{failure}</p>}
    </dialog>
  );
}
export function Editor({
  value,
  occ,
  close,
  run,
}: {
  value: Entry;
  occ?: Occurrence;
  close: () => void;
  run: Run;
}) {
  const [v, set] = useState(value);
  const [del, confirm] = useState(false);
  function field<K extends keyof Entry>(key: K, val: Entry[K]) {
    set({ ...v, [key]: val });
  }
  async function save() {
    if (await run(() => api("event", v), "日程已保存")) close();
  }
  async function mark(state: string) {
    if (
      occ &&
      (await run(
        () => api("mark", { id: v.id, date: occ.date, state }),
        "日程已更新",
      ))
    )
      close();
  }
  return (
    <Modal title={v.id ? "日程详情" : "新建日程"} close={close}>
      <form
        onSubmit={(e) => {
          e.preventDefault();
          void save();
        }}
      >
        <label>
          标题
          <input
            autoFocus
            required
            maxLength={500}
            value={v.title}
            onChange={(e) => field("title", e.target.value)}
            placeholder="这项安排叫什么？"
          />
        </label>
        <div className="fields">
          <label>
            类型
            <select
              value={v.kind}
              onChange={(e) => field("kind", e.target.value)}
            >
              {["活动", "截止", "课程", "考试"].map((x) => (
                <option key={x}>{x}</option>
              ))}
            </select>
          </label>
          <label>
            重复
            <select
              value={v.repeat}
              onChange={(e) => field("repeat", e.target.value)}
            >
              {v.repeat === "custom" && (
                <option value="custom">按已同步的重复规则</option>
              )}
              <option value="none">不重复</option>
              <option value="daily">每天</option>
              <option value="weekly">每周</option>
            </select>
          </label>
        </div>
        <div className="fields">
          <label>
            {v.kind === "截止" ? "截止时间" : "开始时间"}
            <input
              type="datetime-local"
              value={v.start}
              onChange={(e) => field("start", e.target.value)}
            />
          </label>
          <label>
            时长（分钟）
            <input
              type="number"
              min="0"
              max="10080"
              value={v.minutes}
              onChange={(e) => field("minutes", +e.target.value)}
            />
          </label>
        </div>
        <label>
          地点
          <input
            value={v.location}
            onChange={(e) => field("location", e.target.value)}
            placeholder="教室或活动地点"
          />
        </label>
        <label>
          备注与原文
          <textarea
            value={v.notes}
            onChange={(e) => field("notes", e.target.value)}
            rows={3}
          />
        </label>
        {v.id && (
          <p className="muted">
            来源 ·{" "}
            {/^(https?:\/\/)/.test(v.source) ? (
              <a href={v.source} target="_blank" rel="noreferrer">
                {v.source}
              </a>
            ) : (
              v.source
            )}
            {v.repeat !== "none" ? " · 编辑将应用到整个重复系列" : ""}
          </p>
        )}
        <div className="actions">
          {occ && (
            <>
              <button
                type="button"
                onClick={() => mark(occ.status === "done" ? "open" : "done")}
              >
                {occ.status === "done" ? "恢复待办" : "标记完成"}
              </button>
              {v.repeat !== "none" && (
                <button type="button" onClick={() => mark("skip")}>
                  跳过本次
                </button>
              )}
            </>
          )}
          {v.id && (
            <button
              type="button"
              className="danger"
              onClick={async () => {
                if (!del) {
                  confirm(true);
                  return;
                }
                if (await run(() => api("delete", { id: v.id }), "日程已删除"))
                  close();
              }}
            >
              {del ? "确认删除整项" : "删除"}
            </button>
          )}
          <button className="primary" type="submit">
            保存日程
          </button>
        </div>
      </form>
    </Modal>
  );
}
async function jpeg(file: File) {
  if (file.size > 24 * 1024 * 1024) throw Error("请选择小于 24 MB 的图片");
  const bitmap = await createImageBitmap(file);
  const ratio = Math.min(1, 2000 / Math.max(bitmap.width, bitmap.height));
  const canvas = document.createElement("canvas");
  canvas.width = Math.max(1, Math.round(bitmap.width * ratio));
  canvas.height = Math.max(1, Math.round(bitmap.height * ratio));
  const ctx = canvas.getContext("2d")!;
  ctx.fillStyle = "white";
  ctx.fillRect(0, 0, canvas.width, canvas.height);
  ctx.drawImage(bitmap, 0, 0, canvas.width, canvas.height);
  bitmap.close();
  return canvas.toDataURL("image/jpeg", 0.82);
}
export type Picked = { file: File; at: number };
export function Importer({
  initial,
  model,
  jobs,
  close,
  run,
  settings,
}: {
  initial: Picked | null;
  model: Model;
  jobs: Job[];
  close: () => void;
  run: Run;
  settings: () => void;
}) {
  const [tab, setTab] = useState("图片"),
    [picked, pick] = useState(initial),
    [preview, setPreview] = useState(""),
    [text, setText] = useState(""),
    [rows, setRows] = useState<Entry[] | null>(null),
    [busy, setBusy] = useState(false),
    [err, error] = useState("");
  useEffect(() => {
    let live = true;
    setPreview("");
    if (picked)
      jpeg(picked.file)
        .then((s) => live && setPreview(s))
        .catch((e) => live && error(e.message));
    return () => {
      live = false;
    };
  }, [picked]);
  useEffect(() => {
    function paste(e: ClipboardEvent) {
      const file = e.clipboardData?.files[0];
      if (file) {
        e.preventDefault();
        setTab("图片");
        pick({ file, at: Date.now() });
      } else if (tab === "图片" && e.clipboardData?.getData("text")) {
        setText(e.clipboardData.getData("text"));
        setRows(null);
        setTab("文字");
      }
    }
    document.addEventListener("paste", paste);
    return () => document.removeEventListener("paste", paste);
  }, [tab]);
  return (
    <Modal title="导入日程" close={close}>
      <div className="tabs">
        {["图片", "文字", "导入记录"].map((t) => (
          <button
            key={t}
            className={tab === t ? "active" : ""}
            onClick={() => setTab(t)}
          >
            {t}
          </button>
        ))}
      </div>
      {tab === "图片" && (
        <>
          <label
            className="drop"
            onDragOver={(e) => e.preventDefault()}
            onDrop={(e) => {
              e.preventDefault();
              const file = e.dataTransfer.files[0];
              if (file) pick({ file, at: Date.now() });
            }}
          >
            {preview ? (
              <img src={preview} alt="待识别截图" />
            ) : (
              <ImagePlus size={32} />
            )}
            <strong>{picked?.file.name || "拖入或粘贴课程截图"}</strong>
            <span>点击选择图片</span>
            <input
              type="file"
              accept="image/*"
              onChange={(e) => {
                const file = e.target.files?.[0];
                if (file) pick({ file, at: Date.now() });
              }}
            />
          </label>
          <p className="muted">
            {model.model
              ? "图片将发送至 " + model.model + " · " + model.base
              : "先在设置中选择图片识别模型。"}
          </p>
          <div className="actions">
            <button onClick={settings}>模型设置</button>
            <button
              className="primary"
              disabled={!preview || !model.model || busy}
              onClick={async () => {
                setBusy(true);
                if (
                  await run(
                    () =>
                      api("image", {
                        jpeg: preview.split(",")[1],
                        selected: picked!.at,
                        base: model.base,
                        model: model.model,
                      }),
                    "已加入识别队列",
                  )
                )
                  setTab("导入记录");
                setBusy(false);
              }}
            >
              <Upload size={16} />
              识别并预览
            </button>
          </div>
        </>
      )}
      {tab === "文字" && (
        <>
          <label>
            通知原文
            <textarea
              rows={5}
              value={text}
              placeholder="粘贴老师发来的安排…"
              onChange={(e) => {
                setText(e.target.value);
                setRows(null);
              }}
            />
          </label>
          {rows !== null && (
            <div className="previewRows">
              {rows.length === 0
                ? "未识别到安排，请补充事项和时间。"
                : rows.map((r, i) => (
                    <p key={i}>
                      <Check size={15} /> {r.title} ·{" "}
                      {r.start.replace("T", " ") || "时间待确认"}
                    </p>
                  ))}
            </div>
          )}
          <div className="actions">
            <button
              disabled={!text.trim() || busy}
              onClick={async () => {
                setBusy(true);
                try {
                  setRows(await api<Entry[]>("preview", { text }));
                } catch (e) {
                  error(String(e));
                } finally {
                  setBusy(false);
                }
              }}
            >
              <ClipboardPaste size={16} />
              预览
            </button>
            <button
              className="primary"
              disabled={!rows?.length || busy}
              onClick={async () => {
                setBusy(true);
                await run(async () => {
                  const r = await api<{ added: number; skipped: number }>(
                    "import",
                    { rows },
                  );
                  setRows(null);
                  setText("");
                  error("新增 " + r.added + " 项，跳过 " + r.skipped + " 项");
                });
                setBusy(false);
              }}
            >
              保存安排
            </button>
          </div>
        </>
      )}
      {tab === "导入记录" && (
        <div className="rows">
          {jobs.length === 0 ? (
            <p>还没有图片识别记录。</p>
          ) : (
            jobs.map((j) => <ImageResult key={j.id} job={j} run={run} />)
          )}
        </div>
      )}
      {err && <p role="status">{err}</p>}
    </Modal>
  );
}

function ImageResult({ job, run }: { job: Job; run: Run }) {
  const [selected, select] = useState<number[]>([]);
  const [busy, setBusy] = useState(false);
  const rows = job.candidates;
  async function confirm() {
    setBusy(true);
    try {
      await run(() => api("job/confirm", { id: job.id, indices: selected }));
    } finally {
      setBusy(false);
    }
  }
  return (
    <section className="imageResult">
      <div className="row">
        <div>
          <b>{rows ? `识别到 ${rows.length} 项日程 · 待确认` : job.status}</b>
          <small>
            {new Date(job.selected).toLocaleString("zh-CN")} · {job.model}
          </small>
          {job.status === "已完成" && (
            <small>
              新增 {job.added} 项 · 跳过重复 {job.skipped} 项
            </small>
          )}
        </div>
        {["等待重试", "模型鉴权失败", "等待模型密钥"].includes(job.status) && (
          <button
            className="icon"
            aria-label="重试"
            onClick={() => run(() => api("job/retry", { id: job.id }))}
          >
            <RotateCw />
          </button>
        )}
        <button
          disabled={busy}
          className={rows ? undefined : "icon"}
          aria-label={rows ? "丢弃识别结果" : "移除记录"}
          onClick={() => run(() => api("job/delete", { id: job.id }))}
        >
          <Trash2 size={16} />
          {rows && "丢弃结果"}
        </button>
      </div>
      {rows && (
        <fieldset disabled={busy}>
          <legend>选择要添加的日程</legend>
          {rows.map((r, i) => (
            <label className="imageCandidate" key={i}>
              <input
                type="checkbox"
                checked={selected.includes(i)}
                onChange={(e) => {
                  const checked = e.target.checked;
                  select((prev) =>
                    checked ? [...prev, i] : prev.filter((j) => j !== i),
                  );
                }}
              />
              <span>
                <b>{r.title}</b>
                <small>
                  {[
                    r.start.replace("T", " ") || "时间待确认",
                    r.minutes > 0 ? r.minutes + " 分钟" : "",
                    r.location,
                  ]
                    .filter(Boolean)
                    .join(" · ")}
                </small>
              </span>
            </label>
          ))}
          <div className="actions">
            <button
              onClick={() =>
                select(
                  selected.length === rows.length ? [] : rows.map((_, i) => i),
                )
              }
            >
              {selected.length === rows.length ? "清空选择" : "全选"}
            </button>
            <button
              className="primary"
              disabled={!selected.length}
              onClick={confirm}
            >
              添加所选（{selected.length}）
            </button>
          </div>
        </fieldset>
      )}
    </section>
  );
}
