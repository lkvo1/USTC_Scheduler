import { useState, type ReactNode } from "react";
import {
  Check,
  ChevronLeft,
  ChevronRight,
  Circle,
  CircleCheck,
  Search,
} from "lucide-react";
import {
  clock,
  Data,
  dateOf,
  days,
  monday,
  Occurrence,
  onDate,
  shift,
} from "./data";
import {
  dayTitle,
  dayLoad,
  dueLabel,
  endTime,
  groupOf,
  groups,
  minutesOf,
  summary,
} from "./agenda";
import { Modal } from "./dialogs";

type Actions = {
  open: (item: Occurrence) => void;
  mark: (item: Occurrence) => void;
  demo: boolean;
};
export function PageHeader({
  title,
  children,
  wide = false,
  action,
}: {
  title: string;
  children?: ReactNode;
  wide?: boolean;
  action?: ReactNode;
}) {
  return (
    <header className="pageHeader">
      <div className={"inner " + (wide ? "wide" : "")}>
        <div className="headerLine">
          {wide && (
            <span className="shellMark mobileMark">
              <img src="./shell.png" alt="" />
            </span>
          )}
          <h1>{title}</h1>
          {action}
        </div>
        {children}
      </div>
    </header>
  );
}
function SectionTitle({
  title,
  children,
}: {
  title: string;
  children?: ReactNode;
}) {
  return (
    <div className="sectionTitle">
      <h2>{title}</h2>
      {children}
    </div>
  );
}
function TaskRow({
  item,
  date,
  time,
  open,
  mark,
  demo,
}: Actions & { item: Occurrence; date: string; time: string }) {
  const done = item.status === "done",
    overdue = groupOf(item, date, time) === "已逾期";
  return (
    <div
      className={
        "taskRow" + (done ? " done" : "") + (overdue ? " overdue" : "")
      }
    >
      <button
        className="checkButton"
        disabled={demo}
        aria-label={(done ? "恢复任务：" : "完成任务：") + item.title}
        onClick={() => mark(item)}
      >
        {done ? <CircleCheck size={22} /> : <Circle size={22} />}
      </button>
      <button className="taskDetail" onClick={() => open(item)}>
        <span>
          <b>{item.title}</b>
          <small>{item.source || "手动记录"}</small>
        </span>
        <span className="due">{dueLabel(item, date)}</span>
      </button>
    </div>
  );
}
function Timeline({
  rows,
  open,
  time,
  full = false,
}: {
  rows: Occurrence[];
  open: Actions["open"];
  time?: string;
  full?: boolean;
}) {
  if (!rows.length)
    return (
      <p className="secondary">
        {full ? "这一天没有安排。" : "今天没有课程、活动和截止。"}
      </p>
    );
  const now = time ? minutesOf(time) : -1;
  const nodes: ReactNode[] = [];
  let previousEnd = 0,
    marker = false;
  function nowMarker() {
    return (
      <div key="now" className="axisNow">
        <time>{time}</time>
        <i />
        <b>现在</b>
      </div>
    );
  }
  rows.forEach((e, i) => {
    const start = minutesOf(clock(e.start)),
      duration = e.kind === "截止" ? 0 : e.minutes,
      end = start + duration;
    if (full && i && start - previousEnd >= 60) {
      const prev =
        String(Math.floor(previousEnd / 60)).padStart(2, "0") +
        ":" +
        String(previousEnd % 60).padStart(2, "0");
      nodes.push(
        <div key={"gap" + i} className="axisGap">
          {prev} – {clock(e.start)} 空档
        </div>,
      );
    }
    if (time && !marker && now < start) {
      nodes.push(nowMarker());
      marker = true;
    }
    const ongoing = !!time && start <= now && end > now,
      past = !!time && end <= now;
    if (ongoing) marker = true;
    const status =
      e.status === "done"
        ? "已完成"
        : ongoing
          ? "进行中"
          : past && e.kind === "截止"
            ? "已逾期"
            : "";
    nodes.push(
      <button
        key={e.id}
        onClick={() => open(e)}
        className={
          "axisRow" +
          (past ? " past" : "") +
          (ongoing ? " ongoing" : "") +
          (e.status === "done" ? " done" : "")
        }
      >
        <span className="axisTime">
          <time>{clock(e.start)}</time>
          {duration > 0 && <small>{endTime(e)}</small>}
        </span>
        <span className="axisDot">
          <i data-kind={e.kind} />
        </span>
        <span className="axisText">
          <b>{e.title}</b>
          <small>
            {[e.location || e.source, e.kind].filter(Boolean).join(" · ")}
          </small>
        </span>
        {status && (
          <span className={"status " + (status === "已逾期" ? "urgent" : "")}>
            {status}
          </span>
        )}
      </button>,
    );
    previousEnd = Math.max(previousEnd, end);
  });
  if (time && !marker) nodes.push(nowMarker());
  return <div className="timeline">{nodes}</div>;
}
export function Today({
  data,
  date,
  time,
  items,
  open,
  mark,
  demo,
  setup,
  showDay,
  showList,
  startDemo,
  leaveDemo,
}: Actions & {
  data: Data;
  date: string;
  time: string;
  items: Occurrence[];
  setup: ReactNode;
  showDay: (day: string) => void;
  showList: () => void;
  startDemo: () => void;
  leaveDemo: () => void;
}) {
  const rows = onDate(data, date),
    tomorrow = shift(date, 1),
    nextDay = onDate(data, tomorrow);
  const pending = items.filter(
    (e) => e.status !== "done" && e.kind !== "课程" && e.kind !== "考试",
  );
  const todos = pending.filter((e) => e.date && e.date !== date),
    undated = pending.filter((e) => !e.date);
  const minute = minutesOf(time);
  const next = rows.find(
    (e) =>
      e.status !== "done" &&
      (minutesOf(clock(e.start)) > minute ||
        (e.kind !== "截止" && minutesOf(clock(e.start)) + e.minutes > minute)),
  );
  const overdue = pending.filter((e) => e.date && e.date < date).length;
  return (
    <>
      <PageHeader
        title={dayTitle(date)}
        wide
        action={
          demo ? (
            <button className="headerAction" onClick={leaveDemo}>
              退出示例
            </button>
          ) : undefined
        }
      >
        <p>
          {summary(rows, "今天")}
          {overdue ? "，" + overdue + " 项已逾期" : ""}
        </p>
        {next ? (
          <div className="nextEntry">
            <time>{clock(next.start)}</time>
            <div>
              <b>
                {next.title}
                {next.kind === "截止" ? " 截止" : ""}
              </b>
              <p>
                {[
                  next.location,
                  minutesOf(clock(next.start)) <= minute
                    ? "进行中，" + endTime(next) + " 结束"
                    : "还有 " +
                      (minutesOf(clock(next.start)) - minute) +
                      " 分钟",
                ]
                  .filter(Boolean)
                  .join(" · ")}
              </p>
            </div>
          </div>
        ) : (
          rows.length > 0 && <p className="ended">今天的安排都结束了</p>
        )}
      </PageHeader>
      <div className="inner wide homeContent">
        <div className="homeCol">
          {setup}
          <section>
            <SectionTitle title="时间线">
              <button className="link" onClick={() => showDay(date)}>
                查看全天
              </button>
            </SectionTitle>
            <Timeline rows={rows} open={open} time={time} />
          </section>
        </div>
        <div className="homeCol">
          {undated.length > 0 && (
            <section className="noticeCard">
              <SectionTitle title="待确认">
                <small>{undated.length} 项</small>
              </SectionTitle>
              {undated.slice(0, 2).map((e) => (
                <div className="confirmRow" key={e.id}>
                  <span>{e.title}</span>
                  <button className="link" onClick={() => open(e)}>
                    {demo ? "查看" : "设置时间"}
                  </button>
                </div>
              ))}
              {undated.length > 2 && (
                <button className="link" onClick={showList}>
                  查看清单
                </button>
              )}
            </section>
          )}
          <section>
            <SectionTitle title="待办">
              {todos.length > 4 && (
                <button className="link" onClick={showList}>
                  全部 {todos.length} 项
                </button>
              )}
            </SectionTitle>
            {todos.slice(0, 4).map((e) => (
              <TaskRow
                key={e.id}
                item={e}
                {...{ date, time, open, mark, demo }}
              />
            ))}
            {!todos.length && (
              <>
                <p className="secondary">
                  {data.events.length
                    ? "今天以外没有待完成的任务。"
                    : "还没有待办。点右下角的加号记一项任务，或者先看看示例。"}
                </p>
                {!data.events.length && (
                  <button className="tonal" onClick={startDemo}>
                    体验示例
                  </button>
                )}
              </>
            )}
          </section>
          <section>
            <SectionTitle title="明天">
              <button className="link" onClick={() => showDay(tomorrow)}>
                查看
              </button>
            </SectionTitle>
            <p>{summary(nextDay, "明天")}</p>
            {time >= "18:00" &&
              nextDay.slice(0, 5).map((e) => (
                <button
                  className="tomorrowItem"
                  key={e.id}
                  onClick={() => open(e)}
                >
                  <time>{clock(e.start)}</time>
                  {e.title}
                  {e.kind === "截止" ? " 截止" : ""}
                </button>
              ))}
          </section>
        </div>
      </div>
    </>
  );
}
function Month({
  data,
  month,
  setMonth,
  date,
  time,
  showDay,
}: {
  data: Data;
  month: string;
  setMonth: (m: string) => void;
  date: string;
  time: string;
  showDay: (d: string) => void;
}) {
  const first = monday(month + "-01"),
    last = dateOf(month + "-01");
  last.setUTCMonth(last.getUTCMonth() + 1, 0);
  const cells =
    Math.ceil(
      (Math.round((last.valueOf() - dateOf(first).valueOf()) / 86400000) + 1) /
        7,
    ) * 7;
  function step(n: number) {
    const next = dateOf(month + "-01");
    next.setUTCMonth(next.getUTCMonth() + n);
    setMonth(next.toISOString().slice(0, 7));
  }
  return (
    <section>
      <SectionTitle title="校园日历" />
      <div className="monthBar">
        <h3>
          {month.slice(0, 4)}年{Number(month.slice(5))}月
        </h3>
        <button className="tonal" onClick={() => setMonth(date.slice(0, 7))}>
          今天
        </button>
        <button
          aria-label="上个月"
          className="tonal round"
          onClick={() => step(-1)}
        >
          <ChevronLeft />
        </button>
        <button
          aria-label="下个月"
          className="tonal round"
          onClick={() => step(1)}
        >
          <ChevronRight />
        </button>
      </div>
      <div className="monthGrid">
        {days.map((d) => (
          <small key={d}>{d}</small>
        ))}
        {Array.from({ length: cells }, (_, i) => shift(first, i)).map((d) => {
          const events = onDate(data, d);
          const deadlines = events.filter(
            (e) => e.kind === "截止" && e.status !== "done",
          ).length;
          const load = dayLoad(events, date, time);
          return (
            <button
              key={d}
              className={
                (d.startsWith(month) ? "" : "otherMonth") +
                (d === date ? " currentDate" : "")
              }
              aria-label={d + "，" + load + "，" + events.length + " 项安排"}
              onClick={() => showDay(d)}
            >
              <span>{Number(d.slice(-2))}</span>
              {events.length > 0 && (
                <>
                  <i className="loadMark" data-load={load} />
                  <small
                    className={deadlines ? "monthCount urgent" : "monthCount"}
                  >
                    {events.length}
                    {deadlines ? "·截" + deadlines : ""}
                  </small>
                </>
              )}
            </button>
          );
        })}
      </div>
      <div className="loadLegend">
        {["轻松", "较忙", "紧张"].map((label) => (
          <span key={label}>
            <i className="loadMark" data-load={label} />
            {label}
          </span>
        ))}
        <span>“截”为未完成的截止</span>
      </div>
    </section>
  );
}
export function Schedule({
  data,
  items,
  date,
  time,
  view,
  setView,
  filter,
  setFilter,
  open,
  mark,
  demo,
  showDay,
  month,
  setMonth,
}: Actions & {
  data: Data;
  items: Occurrence[];
  date: string;
  time: string;
  view: string;
  setView: (v: string) => void;
  filter: string;
  setFilter: (f: string) => void;
  showDay: (d: string) => void;
  month: string;
  setMonth: (m: string) => void;
}) {
  const [searching, setSearching] = useState(false),
    [query, setQuery] = useState("");
  const visible = items.filter(
    (e) =>
      (filter === "全部" || (filter === "已完成") === (e.status === "done")) &&
      (!searching ||
        [e.title, e.location, e.source]
          .join(" ")
          .toLowerCase()
          .includes(query.trim().toLowerCase())),
  );
  return (
    <>
      <PageHeader title="日程" />
      <div className="inner content">
        <div className="segments" aria-label="日程视图">
          {["清单", "月历"].map((v) => (
            <button
              aria-pressed={v === view}
              key={v}
              onClick={() => setView(v)}
            >
              {v === view && <Check />}
              {v}
            </button>
          ))}
        </div>
        {view === "月历" ? (
          <Month {...{ data, month, setMonth, date, time, showDay }} />
        ) : (
          <>
            <div className="filterBar">
              <div className="filters">
                {["待完成", "已完成", "全部"].map((f) => (
                  <button
                    key={f}
                    aria-pressed={f === filter}
                    onClick={() => setFilter(f)}
                  >
                    {f === filter && <Check />}
                    {f}
                  </button>
                ))}
              </div>
              <button
                className="icon"
                aria-label="搜索日程"
                aria-expanded={searching}
                onClick={() => setSearching(!searching)}
              >
                <Search size={19} />
              </button>
            </div>
            {searching && (
              <input
                autoFocus
                type="search"
                aria-label="搜索日程或地点"
                placeholder="搜索日程或地点"
                value={query}
                onChange={(e) => setQuery(e.target.value)}
              />
            )}
            {groups.map((group) => {
              const entries = visible.filter(
                (e) => groupOf(e, date, time) === group,
              );
              return (
                entries.length > 0 && (
                  <section key={group}>
                    <SectionTitle title={group}>
                      <small>{entries.length} 项</small>
                    </SectionTitle>
                    {entries.map((e) => (
                      <TaskRow
                        key={e.id + "@" + e.date}
                        item={e}
                        {...{ date, time, open, mark, demo }}
                      />
                    ))}
                  </section>
                )
              );
            })}
            {!visible.length && (
              <section>
                <h2>
                  {searching && query
                    ? "没有匹配的日程"
                    : filter === "已完成"
                      ? "还没有完成的任务"
                      : "这里还是空的"}
                </h2>
                <p className="secondary">
                  {searching && query
                    ? "换一个标题、地点或来源试试。"
                    : filter === "已完成"
                      ? "完成一项任务后，它会出现在这里。"
                      : "点右下角的加号记录第一项任务。"}
                </p>
              </section>
            )}
          </>
        )}
      </div>
    </>
  );
}
export function Day({
  data,
  day,
  setDay,
  close,
  open,
  add,
}: {
  data: Data;
  day: string;
  setDay: (d: string) => void;
  close: () => void;
  open: Actions["open"];
  add?: () => void;
}) {
  return (
    <Modal title={dayTitle(day)} close={close}>
      <div className="dayBody">
        <div className="dayBar">
          <button
            className="tonal round"
            aria-label="前一天"
            onClick={() => setDay(shift(day, -1))}
          >
            <ChevronLeft />
          </button>
          <b>全天安排</b>
          <button
            className="tonal round"
            aria-label="后一天"
            onClick={() => setDay(shift(day, 1))}
          >
            <ChevronRight />
          </button>
        </div>
        <Timeline rows={onDate(data, day)} open={open} full />
        {add && (
          <div className="actions">
            <button className="primary" onClick={add}>
              添加任务
            </button>
          </div>
        )}
      </div>
    </Modal>
  );
}
