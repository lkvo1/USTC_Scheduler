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
  ImagePlus,
  Inbox,
  ListChecks,
  MapPin,
  Monitor,
  Plus,
  Radio,
  Settings2,
  Wifi,
} from "lucide-react";
import {
  api,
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
import { Editor, Importer, Picked } from "./dialogs";
import { Courses, Settings, Sources } from "./connections";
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
                run(() =>
                  api("mark", {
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
function App() {
  const [data, setData] = useState<Data | null>(null),
    [message, tell] = useState(""),
    [busy, working] = useState(0),
    [offline, setOffline] = useState(false);
  const [page, navigate] = useState<Page>("本周"),
    [selected, select] = useState(today()),
    [collapsed, collapse] = useState(localStorage.getItem("rail") === "1");
  const [demo, setDemo] = useState(false),
    [editor, edit] = useState<{ value: Entry; occ?: Occurrence } | null>(null),
    [importing, importFile] = useState<{ initial: Picked | null } | null>(null);
  const week = monday(selected),
    updated = useRef(0);
  const reload = useCallback(async () => {
    const id = ++updated.current;
    const s = await api<Data>("state");
    if (updated.current === id) {
      setData(s);
      setOffline(false);
    }
  }, []);
  useEffect(() => {
    const update = () =>
      reload().catch((e) => {
        tell(e.message);
        setOffline(true);
      });
    void update();
    const es = new EventSource("/api/updates");
    es.onmessage = update;
    const timer = setInterval(update, 60000);
    return () => {
      es.close();
      clearInterval(timer);
    };
  }, [reload]);
  const run: Run = async (work, success) => {
    working((n) => n + 1);
    try {
      await work();
      await reload();
      if (success) tell(success);
      return true;
    } catch (e) {
      const reason = e instanceof Error ? e.message : String(e);
      tell(reason);
      window.dispatchEvent(new CustomEvent("woke:error", { detail: reason }));
      return false;
    } finally {
      working((n) => n - 1);
    }
  };
  function image(p: Picked) {
    setDemo(false);
    importFile({ initial: p });
  }
  useEffect(() => {
    function paste(e: ClipboardEvent) {
      const file = e.clipboardData?.files[0];
      if (
        !document.querySelector("dialog[open]") &&
        file?.type.startsWith("image/")
      ) {
        e.preventDefault();
        image({ file, at: Date.now() });
      }
    }
    document.addEventListener("paste", paste);
    return () => document.removeEventListener("paste", paste);
  }, []);
  function openEntry(e: Occurrence) {
    if (demo) {
      tell("正在查看合成示例。退出示例后可编辑自己的日程。");
      return;
    }
    edit({ value: e, occ: e });
  }
  const add = () => {
    setDemo(false);
    edit({ value: emptyEntry(selected) });
  };
  const title = nav.find(([name]) => name === page)![0];
  return (
    <div
      className={"app " + (collapsed ? "collapsed" : "")}
      onDragOver={(e) => {
        if (e.dataTransfer.types.includes("Files")) e.preventDefault();
      }}
      onDrop={(e) => {
        if (document.querySelector("dialog[open]")) return;
        e.preventDefault();
        const f = e.dataTransfer.files[0];
        if (f?.type.startsWith("image/")) image({ file: f, at: Date.now() });
      }}
    >
      <aside className="rail">
        <div className="brand">
          <span>
            <img src="/shell.png" alt="" />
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
              {page === name && <i />}
            </button>
          ))}
        </nav>
        <div className="railFoot">
          <Monitor />
          <span>本机工作区</span>
        </div>
      </aside>
      <main>
        <header className="toolbar">
          <div className="breadcrumb">
            <AlignLeft size={16} />
            <span>工作区</span>
            <ChevronRight size={13} />
            <b>{title}</b>
          </div>
          <div className="tools">
            <button onClick={() => importFile({ initial: null })}>
              <ImagePlus size={17} />
              导入
            </button>
            <button className="primary" onClick={add}>
              <Plus size={18} />
              新建日程
            </button>
          </div>
        </header>
        <div className="body">
          {busy > 0 && (
            <div role="status" className="busy">
              正在处理…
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
          {!data ? (
            <section className="panel">
              <h2>{offline ? "需要打开本机服务" : "正在打开本机周历…"}</h2>
              {offline && (
                <button onClick={() => void run(reload)}>重新连接</button>
              )}
            </section>
          ) : (
            <>
              {page === "本周" ? (
                <>
                  <Week
                    data={demo ? samples(data, week) : data}
                    week={week}
                    selected={selected}
                    select={select}
                    edit={openEntry}
                    add={add}
                    change={(n) => select(shift(selected, 7 * n))}
                    demo={demo}
                    setDemo={setDemo}
                  />
                  <div className="below">
                    <MiniMonth
                      selected={selected}
                      week={week}
                      select={select}
                    />
                    <section className="quick">
                      <h2>整理日程</h2>
                      <button onClick={() => importFile({ initial: null })}>
                        <ImagePlus />
                        <span>
                          <b>从通知导入</b>
                          <small>拖入截图，或粘贴一段文字</small>
                        </span>
                        <ArrowUpRight />
                      </button>
                      <a href="/api/calendar.ics" download>
                        <ArrowDownToLine />
                        <span>
                          <b>导出到日历</b>
                          <small>将已有日程保存为 ICS 文件</small>
                        </span>
                        <ArrowUpRight />
                      </a>
                    </section>
                  </div>
                </>
              ) : (
                <>
                  <h1>
                    {page === "日程"
                      ? "日程清单"
                      : page === "课程"
                        ? "我的课程"
                        : page === "来源"
                          ? "日程来源"
                          : "桌面设置"}
                  </h1>
                  {page === "日程" ? (
                    <List
                      data={data}
                      date={selected}
                      setDate={select}
                      edit={openEntry}
                      run={run}
                    />
                  ) : page === "课程" ? (
                    <Courses data={data} run={run} />
                  ) : page === "来源" ? (
                    <Sources data={data} run={run} />
                  ) : (
                    <Settings data={data} run={run} />
                  )}
                </>
              )}
              <footer>
                <span>
                  <Wifi size={14} />
                  {offline ? "服务连接中断" : "本机服务已连接"}
                </span>
                <span>
                  <MapPin size={14} />
                  上海时间
                </span>
              </footer>
              {editor && (
                <Editor {...editor} close={() => edit(null)} run={run} />
              )}
              {importing && (
                <Importer
                  {...importing}
                  model={data.model}
                  jobs={data.jobs}
                  close={() => importFile(null)}
                  run={run}
                  settings={() => {
                    importFile(null);
                    navigate("设置");
                  }}
                />
              )}
            </>
          )}
        </div>
      </main>
    </div>
  );
}
createRoot(document.getElementById("root")!).render(<App />);
