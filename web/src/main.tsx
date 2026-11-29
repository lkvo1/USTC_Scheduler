import { useCallback, useEffect, useMemo, useRef, useState } from "react";
import { createRoot } from "react-dom/client";
import {
  BookOpen,
  CalendarDays,
  ChevronRight,
  Cloud,
  Landmark,
  MessagesSquare,
  Palette,
  ScanText,
  Plus,
  X,
} from "lucide-react";
import {
  Data,
  emptyData,
  emptyEntry,
  Entry,
  Occurrence,
  Run,
  today,
} from "./data";
import { campusClock, dueLabel, sampleDay, scheduleItems } from "./agenda";
import { Editor, Modal } from "./dialogs";
import { AiSettings } from "./ai";
import { request, watch, MissingExtension } from "./extension";
import { exportCalendar } from "./calendar";
import { currentTheme, setTheme, Theme } from "./theme";
import { Navigation, type Page } from "./navigation";
import { Today, Schedule, Day, PageHeader } from "./planner";
import { Courses } from "./courses";
import "./style.css";

type LinkState =
  | "checking"
  | "missing"
  | "unconfigured"
  | "connected"
  | "failed";

function InstallExtension() {
  return (
    <>
      <ol>
        <li>
          <a href="./woke-drive.zip" download>
            下载云盘扩展 ZIP
          </a>
          ，解压到要保留的文件夹。
        </li>
        <li>
          在 Chrome 或 Edge
          的扩展管理页打开「开发者模式」，选择「加载已解压的扩展程序」，选中含
          manifest.json 的文件夹。
        </li>
        <li>
          已有旧版时，将新版解压到原扩展目录，在扩展管理页点「重新加载」。
        </li>
      </ol>
      <button className="tonal" onClick={() => window.location.reload()}>
        已安装，刷新网页
      </button>
    </>
  );
}

function Connection({
  state,
  settings,
  check,
  clear,
  configured,
}: {
  state: LinkState;
  settings: () => void;
  check: () => void;
  clear: () => void;
  configured: boolean;
}) {
  return (
    <section className="panel connection">
      <h3>
        <Cloud size={20} />{" "}
        {state === "connected" ? "已连接科大云盘" : "科大云盘"}
      </h3>
      <p>
        日程保存在你的个人资料库。扩展在浏览器中直接读写云盘，用同一资料库即可与手机共享。
      </p>
      {state === "missing" && <InstallExtension />}
      {state !== "missing" && state !== "checking" && (
        <div className="actions left">
          <button className="primary" onClick={settings}>
            打开连接设置
          </button>
          {configured && <button onClick={clear}>清空本浏览器连接信息</button>}
          <button onClick={check}>重新读取</button>
        </div>
      )}
      <p className="muted">
        连接信息保留在本浏览器的扩展中。清空后，云盘中的日程仍然保留。
      </p>
    </section>
  );
}

function App() {
  const [data, setData] = useState<Data>(emptyData),
    [state, setState] = useState<LinkState>("checking");
  const [message, tell] = useState(""),
    [busy, working] = useState(false);
  const [installDismissed, dismissInstall] = useState(false);
  const [page, navigate] = useState<Page>("今天"),
    [demo, setDemo] = useState(false);
  const [editor, edit] = useState<{
    value: Entry;
    occ?: Occurrence;
    library: string | null;
  } | null>(null);
  const [day, setDay] = useState<string | null>(null),
    [preview, setPreview] = useState<Occurrence | null>(null);
  const [view, setView] = useState("清单"),
    [filter, setFilter] = useState("待完成"),
    [month, setMonth] = useState(() => today().slice(0, 7));
  const [group, setGroup] = useState(""),
    [theme, chooseTheme] = useState(currentTheme());
  const [now, setNow] = useState(() => new Date());
  useEffect(() => {
    const tick = () => setNow(new Date());
    const timer = setInterval(tick, 30000);
    window.addEventListener("focus", tick);
    return () => {
      clearInterval(timer);
      window.removeEventListener("focus", tick);
    };
  }, []);
  const date = today(),
    time = campusClock(now);
  const display = useMemo(
    () => (demo ? sampleDay(date) : data),
    [demo, data, date],
  );
  const items = useMemo(() => scheduleItems(display, date), [display, date]);
  const device = useRef<string | null>(null),
    version = useRef(0),
    reloadAfterWrite = useRef(false),
    saving = useRef(false);
  const reload = useCallback(async () => {
    const seq = ++version.current;
    let reachedExtension = false;
    try {
      const current = await request<string | null>({ type: "status" });
      reachedExtension = true;
      if (seq !== version.current) return;
      if (device.current !== current) {
        setData(emptyData);
        edit((draft) =>
          draft && draft.library === null
            ? { ...draft, library: current }
            : null,
        );
        setDay(null);
        setPreview(null);
        setDemo(false);
      }
      device.current = current;
      if (!current) {
        setState("unconfigured");
        return;
      }
      const next = await request<Data>({ type: "load", device: current });
      if (seq === version.current) {
        setData(next);
        setState("connected");
      }
    } catch (err) {
      if (seq !== version.current) return;
      setData(emptyData);
      if (!reachedExtension && err instanceof MissingExtension) {
        device.current = null;
        edit((draft) => (draft?.library ? null : draft));
        setState("missing");
      } else {
        setState("failed");
        tell(err instanceof Error ? err.message : "云盘读取失败。");
      }
    }
  }, []);
  useEffect(() => {
    let unwatch = () => {};
    const subscribe = () => {
      unwatch();
      unwatch = watch((message) => {
        if (message === "data-changed") {
          if (saving.current) reloadAfterWrite.current = true;
          else void reload();
          return;
        }
        device.current = null;
        setData(emptyData);
        edit((draft) => (draft?.library ? null : draft));
        setDay(null);
        setPreview(null);
        setDemo(false);
        tell("");
        void reload();
      });
    };
    const update = () => {
      if (!document.hidden && !saving.current) void reload();
    };
    const focus = () => {
      subscribe();
      update();
    };
    subscribe();
    void reload();
    const timer = setInterval(update, 60000);
    window.addEventListener("focus", focus);
    window.addEventListener("pageshow", update);
    window.addEventListener("online", update);
    document.addEventListener("visibilitychange", update);
    return () => {
      unwatch();
      clearInterval(timer);
      window.removeEventListener("focus", focus);
      window.removeEventListener("pageshow", update);
      window.removeEventListener("online", update);
      document.removeEventListener("visibilitychange", update);
      ++version.current;
    };
  }, [reload]);
  const run: Run = async (work, success) => {
    if (!device.current || saving.current) return false;
    const current = device.current;
    const seq = ++version.current;
    saving.current = true;
    working(true);
    try {
      const next = await work(current);
      if (seq !== version.current || current !== device.current) return false;
      setData(next);
      setState("connected");
      tell(success || "已写入科大云盘。");
      return true;
    } catch (err) {
      const reason =
        err instanceof Error ? err.message : "保存失败，请刷新后重试。";
      tell(reason);
      window.dispatchEvent(new CustomEvent("woke:error", { detail: reason }));
      return false;
    } finally {
      saving.current = false;
      working(false);
      if (reloadAfterWrite.current) {
        reloadAfterWrite.current = false;
        void reload();
      }
    }
  };
  async function clear() {
    if (
      !window.confirm(
        "清空此浏览器中的 WebDAV 账号、专用密码和资料库名称？云盘中的日程会保留。",
      )
    )
      return;
    try {
      await request({ type: "forget", device: device.current });
      ++version.current;
      device.current = null;
      setData(emptyData);
      edit(null);
      setDay(null);
      setPreview(null);
      setDemo(false);
      setState("unconfigured");
      tell("已清空本浏览器的云盘连接信息。");
    } catch (err) {
      tell(String(err));
    }
  }
  function selectPage(next: Page) {
    navigate(next);
    setDay(null);
    setPreview(null);
    edit(null);
    tell("");
    if (next === "设置" && state !== "connected") setGroup("账号");
    window.scrollTo(0, 0);
  }
  function connect() {
    selectPage("设置");
    setGroup("账号");
  }
  function open(item: Occurrence) {
    if (demo) setPreview(item);
    else edit({ value: item, occ: item, library: device.current });
  }
  function mark(item: Occurrence) {
    if (!demo)
      void run((device) =>
        request({
          type: "mark",
          device,
          id: item.id,
          date: item.date,
          state: item.status === "done" ? "open" : "done",
        }),
      );
  }
  function add() {
    if (demo) return;
    edit({ value: emptyEntry(day || date), library: device.current });
  }
  function list() {
    setView("清单");
    setFilter("待完成");
    selectPage("日程");
  }
  function leaveDemo() {
    setDemo(false);
    setPreview(null);
    setDay(null);
  }
  const actions = { open, mark, demo };
  const refresh = () => {
    if (!saving.current) void reload();
  };
  const setup =
    !demo && state !== "connected" && state !== "checking" ? (
      <section className="noticeCard">
        <h3>{state === "failed" ? "云盘暂时无法读取" : "连接科大云盘"}</h3>
        <div className="setupRow">
          <p>
            {state === "missing"
              ? "安装浏览器扩展后，即可查看手机同步的日程。"
              : state === "failed"
                ? "检查连接后，可以重新读取日程。"
                : "选择与手机相同的个人资料库，即可查看和编辑日程。"}
          </p>
          <button className="link" onClick={connect}>
            去设置
          </button>
        </div>
      </section>
    ) : null;
  const settingRows = [
    ["账号", Landmark],
    ["AI 识别", ScanText],
    ["通知与网页", MessagesSquare],
    ["日程与日历", CalendarDays],
    ["外观", Palette],
    ["关于", BookOpen],
  ] as const;
  return (
    <div className="app">
      <Navigation page={page} select={selectPage} />
      <main>
        {state === "missing" && !installDismissed && (
          <Modal title="安装浏览器扩展" close={() => dismissInstall(true)}>
            <p>
              网页版通过扩展连接科大云盘和 AI 接口。请使用桌面版 Chrome 或 Edge
              安装。
            </p>
            <InstallExtension />
            <button
              type="button"
              className="link"
              onClick={() => dismissInstall(true)}
            >
              稍后安装
            </button>
          </Modal>
        )}
        {demo && page !== "今天" && (
          <div className="demoStrip">
            示例日程
            <button className="link" onClick={leaveDemo}>
              退出示例
            </button>
          </div>
        )}
        {page === "今天" && (
          <Today
            {...actions}
            data={display}
            date={date}
            time={time}
            items={items}
            setup={setup}
            showDay={setDay}
            showList={list}
            startDemo={() => setDemo(true)}
            leaveDemo={leaveDemo}
          />
        )}
        {page === "日程" && (
          <Schedule
            {...actions}
            {...{
              date,
              time,
              items,
              view,
              setView,
              filter,
              setFilter,
              month,
              setMonth,
            }}
            data={display}
            showDay={setDay}
          />
        )}
        {page === "课程" && (
          <Courses
            key={demo ? "demo" : device.current || "empty"}
            data={display}
            date={date}
            demo={demo}
            connected={state === "connected"}
            reload={refresh}
            connect={connect}
          />
        )}
        {page === "设置" && (
          <>
            <PageHeader title="设置" />
            <div className="inner content settings">
              {settingRows.map(([name, Icon]) => (
                <section key={name}>
                  <button
                    className="settingRow"
                    aria-expanded={group === name}
                    onClick={() => setGroup(group === name ? "" : name)}
                  >
                    <Icon size={26} />
                    <b>{name}</b>
                    <ChevronRight
                      size={20}
                      className={group === name ? "turn" : ""}
                    />
                  </button>
                  {group === name && (
                    <div className="settingDetail">
                      {name === "账号" && (
                        <Connection
                          state={state}
                          configured={!!device.current}
                          settings={() =>
                            void request({ type: "options" }).catch((e) =>
                              tell(e.message),
                            )
                          }
                          check={refresh}
                          clear={() => void clear()}
                        />
                      )}
                      {name === "AI 识别" && <AiSettings />}
                      {name === "通知与网页" && (
                        <>
                          <h3>已同步的来源</h3>
                          {data.sources.length ? (
                            data.sources.map((s) => (
                              <p key={s.id}>
                                <b>{s.name || s.type}</b>
                                <small>{s.address}</small>
                              </p>
                            ))
                          ) : (
                            <p>云盘中尚无订阅来源。</p>
                          )}
                        </>
                      )}
                      {name === "日程与日历" && (
                        <>
                          <h3>导出到日历</h3>
                          <p>将云盘日程和重复规则下载为 ICS 文件。</p>
                          <button
                            className="tonal"
                            disabled={state !== "connected"}
                            onClick={() => exportCalendar(data)}
                          >
                            导出 ICS
                          </button>
                        </>
                      )}
                      {name === "外观" && (
                        <label>
                          主题
                          <select
                            value={theme}
                            onChange={(e) => {
                              const v = e.target.value as Theme;
                              setTheme(v);
                              chooseTheme(v);
                            }}
                          >
                            <option value="light">浅色</option>
                            <option value="dark">深色</option>
                            <option value="system">跟随系统</option>
                          </select>
                        </label>
                      )}
                      {name === "关于" && (
                        <>
                          <h3>蜗壳日程网页版</h3>
                          <p>
                            日程保存在个人科大云盘，WebDAV
                            连接信息保存在当前浏览器的扩展中。
                          </p>
                          <button
                            className="tonal"
                            onClick={() => {
                              selectPage("今天");
                              setDemo(true);
                            }}
                          >
                            体验示例
                          </button>
                        </>
                      )}
                    </div>
                  )}
                </section>
              ))}
            </div>
          </>
        )}
        {!demo && (page === "今天" || page === "日程") && (
          <button
            className="fab"
            aria-label="添加任务"
            title="添加任务"
            onClick={add}
          >
            <Plus />
          </button>
        )}
        {(message || busy) && (
          <div className="feedback" role="status">
            <span>{busy ? "正在写入云盘…" : message}</span>
            {!busy && (
              <button aria-label="关闭提示" onClick={() => tell("")}>
                <X size={18} />
              </button>
            )}
          </div>
        )}
        {day && (
          <Day
            data={display}
            day={day}
            setDay={setDay}
            open={open}
            close={() => setDay(null)}
            add={demo ? undefined : add}
          />
        )}
        {preview && demo && (
          <Modal title={preview.title} close={() => setPreview(null)}>
            <div className="detailBody">
              <p>
                {preview.kind} · {dueLabel(preview, date)}
              </p>
              {preview.location && <p>{preview.location}</p>}
              <small>示例日程</small>
            </div>
          </Modal>
        )}
        {editor && (
          <Editor
            {...editor}
            run={run}
            close={() => edit(null)}
            connection={
              state !== "connected" && !editor.value.id ? (
                <div className="editorConnection">
                  <p>连接科大云盘后即可保存日程。</p>
                  {state === "missing" ? (
                    <a href="./woke-drive.zip" download>
                      下载云盘扩展
                    </a>
                  ) : (
                    <button
                      type="button"
                      className="link"
                      onClick={() =>
                        void request({ type: "options" }).catch((e) =>
                          tell(e.message),
                        )
                      }
                    >
                      云盘连接设置
                    </button>
                  )}
                </div>
              ) : undefined
            }
          />
        )}
      </main>
    </div>
  );
}
createRoot(document.getElementById("root")!).render(<App />);
