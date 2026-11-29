import {
  clock,
  type Data,
  dateOf,
  emptyData,
  emptyEntry,
  type Entry,
  md,
  nextDate,
  type Occurrence,
  shift,
} from "./data.ts";

const weekDays = ["日", "一", "二", "三", "四", "五", "六"];
export const weekday = (date: string) =>
  "周" + weekDays[dateOf(date).getUTCDay()];
export const dayTitle = (date: string) => md(date) + " " + weekday(date);
export const campusClock = (now: Date) =>
  now.toLocaleTimeString("en-GB", {
    timeZone: "Asia/Shanghai",
    hour: "2-digit",
    minute: "2-digit",
    hourCycle: "h23",
  });
export const minutesOf = (time: string) =>
  Number(time.slice(0, 2)) * 60 + Number(time.slice(3, 5));
export const endTime = (e: Entry) => {
  const total = (minutesOf(clock(e.start)) + e.minutes) % 1440;
  return (
    String(Math.floor(total / 60)).padStart(2, "0") +
    ":" +
    String(total % 60).padStart(2, "0")
  );
};
export function scheduleItems(data: Data, today: string): Occurrence[] {
  const items: Occurrence[] = [];
  const statesByEvent = new Map<string, Map<string, string>>();
  for (const s of data.states) {
    let dates = statesByEvent.get(s.event);
    if (!dates) {
      dates = new Map();
      statesByEvent.set(s.event, dates);
    }
    dates.set(s.date, s.state);
  }
  for (const event of data.events) {
    const states = statesByEvent.get(event.id);
    if (!event.start || event.repeat === "none" || !event.repeat) {
      const date = event.start.slice(0, 10),
        status = states?.get(date) || "open";
      if (status !== "skip") items.push({ ...event, date, status });
      continue;
    }
    for (const [date, state] of states ?? [])
      if (state === "done") items.push({ ...event, date, status: state });
    let date = nextDate(event, today);
    while (date && ["done", "skip"].includes(states?.get(date) || ""))
      date = nextDate(event, shift(date, 1));
    if (date) items.push({ ...event, date, status: "open" });
  }
  return items.sort(
    (a, b) =>
      (a.date + clock(a.start)).localeCompare(b.date + clock(b.start)) ||
      a.title.localeCompare(b.title, "zh-CN"),
  );
}
export const groups = [
  "已逾期",
  "今天",
  "明天",
  "7 天内",
  "以后",
  "日期待确认",
  "已完成",
];
export function groupOf(item: Occurrence, date: string, time: string) {
  if (item.status === "done") return "已完成";
  if (!item.date) return "日期待确认";
  if (item.date + "T" + clock(item.start) <= date + "T" + time) return "已逾期";
  if (item.date === date) return "今天";
  if (item.date === shift(date, 1)) return "明天";
  return item.date < shift(date, 7) ? "7 天内" : "以后";
}
export function dueLabel(e: Occurrence, date: string) {
  if (!e.date) return "时间待确认";
  const day =
    e.date === date
      ? "今天"
      : e.date === shift(date, 1)
        ? "明天"
        : e.date > date && e.date < shift(date, 7)
          ? weekday(e.date)
          : md(e.date);
  return day + " " + clock(e.start);
}
export function dayLoad(rows: Occurrence[], date: string, time: string) {
  if (!rows.length) return "空闲";
  const open = rows.filter((e) => e.kind === "截止" && e.status !== "done");
  const untilUrgent =
    new Date(date + "T" + time + ":00+08:00").getTime() + 120 * 60000;
  const urgent = open.some(
    (e) =>
      new Date(e.date + "T" + clock(e.start) + ":00+08:00").getTime() <=
      untilUrgent,
  );
  if (urgent || open.length >= 3 || rows.some((e) => e.kind === "考试"))
    return "紧张";
  let busy = 0,
    lastEnd = 0;
  // onDate returns rows ordered by start time. Count overlapping classes only once.
  for (const e of rows) {
    if (e.kind === "截止" || e.minutes >= 12 * 60) continue;
    const start = minutesOf(clock(e.start)),
      end = start + e.minutes;
    busy += Math.max(0, end - Math.max(start, lastEnd));
    lastEnd = Math.max(lastEnd, end);
  }
  if (busy >= 360) return "紧张";
  return busy >= 180 || open.length ? "较忙" : "轻松";
}
export function summary(rows: Occurrence[], prefix: string) {
  const counts = [
    ["课程", "节课"],
    ["考试", "场考试"],
    ["活动", "项活动"],
    ["截止", "项截止"],
  ].flatMap(([kind, label]) => {
    const n = rows.filter(
      (r) => r.kind === kind && (kind !== "截止" || r.status !== "done"),
    ).length;
    return n ? [n + " " + label] : [];
  });
  return counts.length ? counts.join("，") : prefix + "没有课程和截止";
}
export function sampleDay(date: string): Data {
  const tasks: [number, string, string, string, string, number][] = [
    [0, "07:50", "线性代数（B1）", "课程", "三教 3A101", 95],
    [0, "09:45", "大学物理（A）", "课程", "五教 5104", 95],
    [0, "14:00", "程序设计 II", "课程", "三教 3C201", 95],
    [0, "18:00", "物理实验预习报告", "截止", "", 0],
    [0, "19:00", "量子信息入门讲座", "活动", "东区礼堂", 90],
    [1, "09:45", "习题讨论课", "课程", "三教 3A101", 45],
    [1, "18:00", "提交高等数学作业", "截止", "", 0],
    [3, "17:00", "开题报告初稿", "截止", "", 0],
  ];
  const events = tasks.map(
    ([day, time, title, kind, location, minutes], i) => ({
      ...emptyEntry(date),
      id: "demo-" + i,
      start: shift(date, day) + "T" + time,
      title,
      kind,
      location,
      minutes,
      source: kind === "截止" ? "课程群" : "课程安排",
    }),
  );
  events.push({
    ...emptyEntry(date),
    id: "demo-undated",
    title: "习题课调整时间",
    kind: "截止",
    start: "",
    source: "课程群",
  });
  return {
    ...emptyData,
    events,
    courses: [
      {
        id: "demo-course",
        name: "线性代数（B1）",
        term: "示例学期",
        code: "MATH1001",
        termStart: shift(date, -52),
        termEnd: shift(date, 42),
      },
    ],
    sections: [
      {
        id: "demo-course/作业",
        rows: [
          {
            title: "第五次习题",
            text: "完成本周习题，课上讨论。",
            meta: "示例作业",
          },
        ],
      },
    ],
  };
}
