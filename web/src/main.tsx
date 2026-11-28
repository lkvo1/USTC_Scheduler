import React, { useCallback, useEffect, useRef, useState } from "react";
import { createRoot } from "react-dom/client";
import {
  AlignLeft,
  ArrowDownToLine,
  ArrowUpRight,
  BookOpen,
  CalendarDays,
  Check,
  ChevronLeft,
  ChevronRight,
  ChevronsLeft,
  ChevronsRight,
  Circle,
  Clock3,
  Flag,
  RefreshCw,
  Inbox,
  ListChecks,
  MapPin,
  Cloud,
  Plus,
  Radio,
  Settings2,
  Wifi,
} from "lucide-react";
import {
  emptyData,
  clock,
  Data,
  dateOf,
  days,
  emptyEntry,
  Entry,
  md,
  monday,
  nextDeadline,
  Occurrence,
  occurrence,
  onDate,
  Run,
  shift,
  today,
} from "./data";
import { Editor } from "./dialogs";
import { request, watch, MissingExtension } from "./extension";
import { exportCalendar } from "./calendar";
import { currentTheme, setTheme, Theme } from "./theme";
import "./style.css";

const nav = [
  ["本周", CalendarDays],
  ["日程", ListChecks],
  ["课程", BookOpen],
  ["来源", Radio],
  ["设置", Settings2],
] as const;
type Page = (typeof nav)[number][0];
function MiniMonth({
  selected,
  week,
  select,
}: {
  selected: string;
  week: string;
  select: (s: string) => void;
}) {
  const [month, show] = useState(selected.slice(0, 7));
  useEffect(() => show(selected.slice(0, 7)), [selected]);
  function step(n: number) {
    const d = dateOf(month + "-01");
    d.setUTCMonth(d.getUTCMonth() + n);
    show(d.toISOString().slice(0, 7));
  }
  const first = monday(month + "-01");
  return (
    <section className="mini">
      <header>
        <b>
          {month.slice(0, 4)} 年 {+month.slice(5)} 月
        </b>
        <span>
          <button aria-label="上个月" onClick={() => step(-1)}>
            <ChevronLeft />
          </button>
          <button aria-label="下个月" onClick={() => step(1)}>
            <ChevronRight />
          </button>
        </span>
      </header>
      <div className="month">
        {days.map((d) => (
          <small key={d}>{d}</small>
        ))}
        {Array.from({ length: 42 }, (_, i) => shift(first, i)).map((d) => (
          <button
            aria-label={d}
            key={d}
            onClick={() => select(d)}
            className={
              (d.startsWith(month) ? "" : "off ") +
              (d >= week && d < shift(week, 7) ? "inWeek " : "") +
              (d === selected ? "chosen" : "")
            }
          >
            {+d.slice(-2)}
          </button>
        ))}
      </div>
    </section>
  );
}
function Week({
  data,
  week,
  selected,
  select,
  edit,
  add,
  change,
  demo,
  setDemo,
}: {
  data: Data;
  week: string;
  selected: string;
  select: (s: string) => void;
  edit: (e: Occurrence) => void;
  add: () => void;
  change: (n: number) => void;
  demo: boolean;
  setDemo: (b: boolean) => void;
}) {
  const dates = days.map((_, i) => shift(week, i)),
    daily = dates.map((d) => onDate(data, d)),
    picked = onDate(data, selected);
  const deadline = nextDeadline(data, today());
  const bands = [
    { title: "上午", from: 0, to: 12 },
    { title: "下午", from: 12, to: 18 },
    { title: "晚上", from: 18, to: 24 },
  ];
  return (
    <>
      <div className="weekSummary">
        <div>
          <h1>一周日程</h1>
          <span className="range">
            {md(week)} <span>—</span> {md(shift(week, 6))}
          </span>
        </div>
        <div className="weekControls">
          <button
            className="icon"
            aria-label="上一周"
            onClick={() => change(-1)}
          >
            <ChevronLeft />
          </button>
          <button onClick={() => select(today())}>回到本周</button>
          <button
            className="icon"
            aria-label="下一周"
            onClick={() => change(1)}
          >
            <ChevronRight />
          </button>
        </div>
      </div>
      <div className="weekLayout">
        <div className="calendarPanel">
          <div className="calendarHead">
            <h2>
              <CalendarDays />
              周历
            </h2>
            <span>
              {demo ? "合成示例 · " : ""}
              {daily.flat().length} 项安排
            </span>
          </div>
          <div className="weekScroll">
            <div className="weekGrid">
              <div className="dayLabels">
                <span className="bandName">时段</span>
                {dates.map((d, i) => (
                  <button
                    className={
                      (d === selected ? "selected " : "") +
                      (d === today() ? "isToday" : "")
                    }
                    key={d}
                    onClick={() => select(d)}
                  >
                    <small>{d === today() ? "今天" : "周" + days[i]}</small>
                    <b>{d.slice(-2)}</b>
                  </button>
                ))}
              </div>
              {bands.map((b) => (
                <div
                  className={
                    "band " +
                    (daily
                      .flat()
                      .some(
                        (e) =>
                          +clock(e.start).slice(0, 2) >= b.from &&
                          +clock(e.start).slice(0, 2) < b.to,
                      )
                      ? ""
                      : "quietBand")
                  }
                  key={b.title}
                >
                  <span className="bandName">{b.title}</span>
                  {daily.map((items, i) => (
                    <div
                      className={"cell " + (dates[i] === selected ? "sel" : "")}
                      key={i}
                    >
                      {items
                        .filter(
                          (e) =>
                            +clock(e.start).slice(0, 2) >= b.from &&
                            +clock(e.start).slice(0, 2) < b.to,
                        )
                        .map((e) => (
                          <div
                            className={
                              "event kind" +
                              e.kind +
                              (e.status === "done" ? " done" : "")
                            }
                            key={e.id}
                          >
                            <time>{clock(e.start)}</time>
                            <small className="eventKind">{e.kind}</small>
                            <b>{e.title}</b>
                            {e.location && <small>{e.location}</small>}
                          </div>
                        ))}
                    </div>
                  ))}
                </div>
              ))}
            </div>
          </div>
          <div className="calendarFoot">
            <span>
              <i />
              课程与活动
            </span>
            <span>
              <i />
              截止与考试
            </span>
            <button className="link" onClick={() => setDemo(!demo)}>
              {demo ? "退出示例" : "查看示例周历"}
            </button>
          </div>
        </div>
        <aside className="dayAside">
          <section className="deadline">
            <Flag size={18} />
            <small>下一个截止</small>
            <h3>{deadline?.title || "暂无待截止事项"}</h3>
            <p>
              {deadline
                ? md(deadline.date) + " · " + clock(deadline.start)
                : "有截止时间的待办会显示在这里。"}
            </p>
          </section>
          <section className="agenda">
            <div className="agendaTitle">
              <h2>{selected === today() ? "今天" : md(selected)}</h2>
              <small>{picked.length} 项安排</small>
            </div>
            {picked.length ? (
              picked.map((e) => (
                <button
                  className="agendaItem"
                  key={e.id}
                  onClick={() => edit(e)}
                >
                  <time>{clock(e.start)}</time>
                  <span>
                    <b>{e.title}</b>
                    <small>
                      {e.location || e.kind}
                      {e.status === "done" ? " · 已完成" : ""}
                    </small>
                  </span>
                </button>
              ))
            ) : (
              <div className="emptyAgenda">
                <Clock3 />
                <p>这一天还没有安排</p>
                <button className="link" onClick={add}>
                  添加日程 <Plus size={14} />
                </button>
              </div>
            )}
          </section>
        </aside>
      </div>
    </>
  );
}
function List({
  data,
  date,
  setDate,
  edit,
  run,
}: {
  data: Data;
  date: string;
  setDate: (v: string) => void;
  edit: (o: Occurrence) => void;
  run: Run;
}) {
  const [scope, filter] = useState("当天"),
    [q, search] = useState("");
  const items =
    scope === "当天"
      ? onDate(data, date)
      : data.events
          .filter((e) => scope !== "时间待确认" || !e.start)
          .map((e) => occurrence(data, e, e.start.slice(0, 10)))
          .sort((a, b) => a.start.localeCompare(b.start));
  const visible = items.filter((e) =>
    (e.title + e.location + e.source).includes(q),
  );
  return (
    <>
      <div className="bar">
        <div className="tabs">
          {["当天", "全部", "时间待确认"].map((s) => (
            <button
              className={scope === s ? "active" : ""}
              key={s}
              onClick={() => filter(s)}
            >
              {s}
            </button>
          ))}
        </div>
        {scope === "当天" && (
          <input
            type="date"
            aria-label="查看日期"
            value={date}
            onChange={(e) => e.target.value && setDate(e.target.value)}
          />
        )}
        <input
          aria-label="搜索日程"
          placeholder="搜索日程或地点"
          value={q}
          onChange={(e) => search(e.target.value)}
        />
      </div>
      <section className="panel">
        {visible.length === 0 && (
          <div className="blank">
            <Inbox />
            <p>没有符合条件的日程</p>
          </div>
        )}
        {visible.map((e) => (
          <div className="listItem" key={e.id}>
            <button
              className="icon"
              aria-label={(e.status === "done" ? "恢复" : "完成") + e.title}
              onClick={() =>
                run((device) =>
                  request({
                    type: "mark",
                    device,
                    id: e.id,
                    state: e.status === "done" ? "open" : "done",
                    date: e.date,
                  }),
                )
              }
            >
              {e.status === "done" ? <Check /> : <Circle />}
            </button>
            <button
              className={"entryLine " + (e.status === "done" ? "done" : "")}
              onClick={() => edit(e)}
            >
              <span>
                <b>{e.title}</b>
                <small>
                  {e.kind} · {e.location || e.source}
                </small>
              </span>
              <time>
                {e.date ? md(e.date) + " " + clock(e.start) : "时间待确认"}
              </time>
              <ChevronRight size={15} />
            </button>
          </div>
        ))}
      </section>
    </>
  );
}
function samples(data: Data, week: string): Data {
  const rows: [number, string, string, string, string][] = [
    [0, "08:00", "示例课程 A", "课程", "教学楼 101"],
    [0, "15:30", "阅读讨论", "活动", "研讨室"],
    [1, "10:00", "示例课程 B", "课程", "教学楼 203"],
    [2, "09:45", "课程实验", "课程", "实验室"],
    [3, "14:00", "小组讨论", "活动", "研讨室"],
    [4, "17:00", "实验报告截止", "截止", ""],
    [5, "19:30", "整理下周计划", "活动", ""],
    [6, "21:00", "提交课程作业", "截止", ""],
  ];
  return {
    ...data,
    events: rows.map(([day, t, title, kind, location], i) => ({
      ...emptyEntry(week),
      id: "sample" + i,
      start: shift(week, day) + "T" + t,
      title,
      kind,
      location,
      source: "合成示例",
    })),
    states: [],
  };
}
type LinkState =
  | "checking"
  | "missing"
  | "unconfigured"
  | "connected"
  | "failed";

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
      <h2>
        <Cloud size={20} /> 科大云盘
      </h2>
      <p>
        日程保存在你的个人资料库。扩展在浏览器中直接读写云盘，用同一资料库即可与手机共享。
      </p>
      {state === "missing" && (
        <>
          <ol>
            <li>
              <a href="./woke-drive.zip" download>
                下载云盘扩展 ZIP
              </a>
              ，解压到要保留的文件夹。
            </li>
            <li>
              在 Chrome 的 <code>chrome://extensions</code> 或 Edge 的{" "}
              <code>edge://extensions</code>{" "}
              打开开发者模式，选择「加载已解压的扩展程序」，选中含 manifest.json
              的文件夹。
            </li>
            <li>刷新本页，打开连接设置，填写个人资料库和 WebDAV 专用密码。</li>
          </ol>
          <button onClick={() => window.location.reload()}>
            已安装，刷新网页
          </button>
        </>
      )}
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
  const [page, navigate] = useState<Page>("本周"),
    [selected, select] = useState(today());
  const [collapsed, collapse] = useState(localStorage.getItem("rail") === "1");
  const [demo, setDemo] = useState(false),
    [editor, edit] = useState<{ value: Entry; occ?: Occurrence } | null>(null);
  const [theme, chooseTheme] = useState(currentTheme());
  const device = useRef<string | null>(null),
    version = useRef(0),
    saving = useRef(false);
  const week = monday(selected);
  const reload = useCallback(async () => {
    const seq = ++version.current;
    try {
      const current = await request<string | null>({ type: "status" });
      if (seq !== version.current) return;
      if (device.current !== current) {
        setData(emptyData);
        edit(null);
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
      if (err instanceof MissingExtension) {
        device.current = null;
        edit(null);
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
      unwatch = watch(() => {
        device.current = null;
        setData(emptyData);
        edit(null);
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
    document.addEventListener("visibilitychange", update);
    return () => {
      unwatch();
      clearInterval(timer);
      window.removeEventListener("focus", focus);
      window.removeEventListener("pageshow", update);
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
      setDemo(false);
      setState("unconfigured");
      tell("已清空本浏览器的云盘连接信息。");
    } catch (err) {
      tell(String(err));
    }
  }
  const add = () => {
    if (state !== "connected") {
      navigate("设置");
      return;
    }
    setDemo(false);
    edit({ value: emptyEntry(selected) });
  };
  const openEntry = (o: Occurrence) => {
    if (demo) {
      tell("示例仅供浏览。");
      return;
    }
    edit({ value: o, occ: o });
  };
  const connection = (
    <Connection
      state={state}
      configured={!!device.current}
      settings={() =>
        void request({ type: "options" }).catch((e) => tell(e.message))
      }
      check={() => void reload()}
      clear={() => void clear()}
    />
  );
  return (
    <div className={"app " + (collapsed ? "collapsed" : "")}>
      <aside className="rail">
        <div className="brand">
          <span>
            <img src="./shell.png" alt="" />
          </span>
          <strong>蜗壳日程</strong>
        </div>
        <button
          className="collapse"
          aria-label={collapsed ? "展开侧栏" : "收起侧栏"}
          onClick={() => {
            collapse(!collapsed);
            localStorage.setItem("rail", collapsed ? "0" : "1");
          }}
        >
          {collapsed ? <ChevronsRight /> : <ChevronsLeft />}
        </button>
        <nav>
          {nav.map(([name, Icon]) => (
            <button
              key={name}
              aria-label={name}
              title={name}
              aria-current={page === name ? "page" : undefined}
              onClick={() => {
                navigate(name);
                setDemo(false);
              }}
            >
              <Icon />
              <span>{name}</span>
              {name === page && <i />}
            </button>
          ))}
        </nav>
        <div className="railFoot">
          <Cloud />
          <span>云盘工作区</span>
        </div>
      </aside>
      <main>
        <header className="toolbar">
          <div className="breadcrumb">
            <AlignLeft size={16} />
            工作区
            <ChevronRight size={13} />
            <b>{page}</b>
          </div>
          <div className="tools">
            <button
              aria-label="刷新云盘"
              disabled={busy}
              onClick={() => void reload()}
            >
              <RefreshCw size={16} />
              刷新
            </button>
            <button className="primary" onClick={add} disabled={busy}>
              <Plus size={17} />
              新建日程
            </button>
          </div>
        </header>
        <div className="body">
          {busy && (
            <div role="status" className="busy">
              正在写入云盘…
            </div>
          )}
          {message && (
            <div className="notice" role="status">
              {message}
              <button aria-label="关闭提示" onClick={() => tell("")}>
                ×
              </button>
            </div>
          )}
          {state !== "connected" && page !== "设置" && (
            <div className="notice" role="status">
              {
                {
                  checking: "正在检查云盘连接…",
                  missing: "安装云盘扩展后，可以在这里打开自己的周历。",
                  unconfigured: "连接科大云盘后即可读取日程。",
                  failed: "本次读取失败，请检查云盘连接。",
                }[state]
              }
              <button onClick={() => navigate("设置")}>连接设置</button>
            </div>
          )}
          {page === "本周" && (
            <>
              <Week
                data={demo ? samples(data, week) : data}
                week={week}
                selected={selected}
                select={select}
                edit={openEntry}
                add={add}
                change={(n) => select(shift(selected, n * 7))}
                demo={demo}
                setDemo={setDemo}
              />
              <div className="below">
                <MiniMonth selected={selected} week={week} select={select} />
                <section className="quick">
                  <h2>整理日程</h2>
                  <button
                    onClick={() => {
                      navigate("日程");
                      setDemo(false);
                    }}
                  >
                    <ListChecks />
                    <span>
                      <b>查看全部日程</b>
                      <small>搜索日程、修改时间或标记完成</small>
                    </span>
                    <ArrowUpRight />
                  </button>
                  <button
                    disabled={state !== "connected"}
                    onClick={() => exportCalendar(data)}
                  >
                    <ArrowDownToLine />
                    <span>
                      <b>导出到日历</b>
                      <small>下载 ICS 日历文件</small>
                    </span>
                    <ArrowUpRight />
                  </button>
                </section>
              </div>
            </>
          )}
          {page === "日程" && (
            <>
              <h1>日程清单</h1>
              <List
                data={data}
                date={selected}
                setDate={select}
                edit={openEntry}
                run={run}
              />
            </>
          )}
          {page === "课程" && (
            <>
              <h1>我的课程</h1>
              <section className="panel">
                {!data.courses.length && (
                  <p>云盘中尚无课程，可在手机端刷新课程并同步。</p>
                )}
                {data.courses.map((c) => (
                  <details key={c.id}>
                    <summary>
                      {c.name} · {c.term || c.code}
                    </summary>
                    {data.sections
                      .filter((s) => s.id.startsWith(c.id + "/"))
                      .map((s) => (
                        <section key={s.id}>
                          <h3>{s.id.slice(c.id.length + 1)}</h3>
                          {s.rows.map((row, i) => (
                            <p key={i}>
                              <b>{row.title}</b> {row.meta}
                              <br />
                              {row.text}
                            </p>
                          ))}
                        </section>
                      ))}
                  </details>
                ))}
              </section>
            </>
          )}
          {page === "来源" && (
            <>
              <h1>已同步的来源</h1>
              <section className="panel">
                {!data.sources.length && <p>云盘中尚无订阅来源。</p>}
                {data.sources.map((s) => (
                  <p key={s.id}>
                    <b>{s.name || s.type}</b>
                    <br />
                    {s.address}
                  </p>
                ))}
              </section>
            </>
          )}
          {page === "设置" && (
            <>
              <h1>网页设置</h1>
              {connection}
              <section className="panel">
                <label>
                  外观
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
              </section>
            </>
          )}
          <footer>
            <span>
              <Wifi size={14} />
              {state === "connected" ? "已连接科大云盘" : "云盘未连接"}
            </span>
            <span>
              <MapPin size={14} />
              上海时间
            </span>
          </footer>
          {editor && <Editor {...editor} close={() => edit(null)} run={run} />}
        </div>
      </main>
    </div>
  );
}
createRoot(document.getElementById("root")!).render(<App />);
