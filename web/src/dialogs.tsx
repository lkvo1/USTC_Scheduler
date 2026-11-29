import React, { useEffect, useRef, useState } from "react";
import { X } from "lucide-react";
import { Entry, Run, Occurrence } from "./data";
import { request } from "./extension";
import { AiImport } from "./ai";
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
      aria-label={title}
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
  connection,
}: {
  value: Entry;
  occ?: Occurrence;
  close: () => void;
  run: Run;
  connection?: React.ReactNode;
}) {
  const [v, set] = useState(value);
  const [newId] = useState(() => crypto.randomUUID());
  const [del, confirm] = useState(false);
  const [ai, chooseAi] = useState(false);
  function field<K extends keyof Entry>(key: K, val: Entry[K]) {
    set({ ...v, [key]: val });
  }
  async function save() {
    const changes = Object.fromEntries(
      (
        [
          "title",
          "start",
          "minutes",
          "kind",
          "location",
          "source",
          "notes",
          "repeat",
        ] as const
      )
        .filter((key) => !value.id || value[key] !== v[key])
        .map((key) => [key, v[key]]),
    );
    if (
      await run(
        (device) =>
          request({
            type: "event",
            device,
            id: value.id || newId,
            create: !value.id,
            changes,
          }),
        "日程已保存到科大云盘",
      )
    )
      close();
  }
  async function mark(state: string) {
    if (
      occ &&
      (await run(
        (device) =>
          request({ type: "mark", device, id: v.id, date: occ.date, state }),
        "日程已更新",
      ))
    )
      close();
  }
  return (
    <Modal title={v.id ? "日程详情" : "新建日程"} close={close}>
      {!value.id && (
        <>
          <div className="segments editorModes" aria-label="添加日程方式">
            <button
              type="button"
              aria-pressed={!ai}
              onClick={() => chooseAi(false)}
            >
              手动日程
            </button>
            <button
              type="button"
              aria-pressed={ai}
              onClick={() => chooseAi(true)}
            >
              AI 识别日程
            </button>
          </div>
          {connection}
          <div hidden={!ai}>
            <AiImport run={run} close={close} connected={!connection} />
          </div>
        </>
      )}
      <form
        hidden={ai}
        onSubmit={(e) => {
          e.preventDefault();
          if (!connection) void save();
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
                if (
                  await run(
                    (device) => request({ type: "delete", device, id: v.id }),
                    "日程已删除",
                  )
                )
                  close();
              }}
            >
              {del ? "确认删除整项" : "删除"}
            </button>
          )}
          <button className="primary" type="submit" disabled={!!connection}>
            保存日程
          </button>
        </div>
      </form>
    </Modal>
  );
}
