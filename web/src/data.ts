export interface Entry {
  id: string;
  title: string;
  start: string;
  minutes: number;
  kind: string;
  location: string;
  source: string;
  notes: string;
  repeat: string;
  pattern?: {
    days: number[];
    start: string;
    end?: string;
    anchor: string;
    every: number;
  };
}
export interface Occurrence extends Entry {
  date: string;
  status: string;
}
export interface Model {
  base: string;
  model: string;
  protocol: string;
  hasKey: boolean;
}
export interface Job {
  candidates?: Pick<Entry, "title" | "start" | "location" | "minutes">[];
  id: string;
  selected: number;
  model: string;
  status: string;
  added: number;
  skipped: number;
}
export interface Source {
  id: string;
  name: string;
  address: string;
  type: string;
  frequency: number;
  status: string;
  last?: number;
}
export interface Course {
  canCollect?: boolean;
  staffLabel?: string;
  id: string;
  name: string;
  code: string;
  term: string;
  period: string;
}
export interface Data {
  drive?: {
    user?: string;
    library?: string;
    last?: number;
    enabled?: boolean;
    message?: string;
  };
  events: Entry[];
  states: { event: string; date: string; state: string }[];
  jobs: Job[];
  sources: Source[];
  courses: Course[];
  model: Model;
  campus: {
    connected: boolean;
    network?: string;
    message: string;
    sources?: { message: string; ok: boolean }[];
  };
  version: string;
  online: number;
  directory: string;
}
export async function api<T = unknown>(
  path: string,
  body?: unknown,
): Promise<T> {
  const response = await fetch(
    "/api/" + path,
    body === undefined
      ? {}
      : {
          method: "POST",
          headers: { "Content-Type": "application/json" },
          body: JSON.stringify(body),
        },
  );
  const result = await response.json();
  if (!response.ok) throw Error(result.error || "本机服务没有完成操作");
  return result;
}
const campusDate = new Intl.DateTimeFormat("sv-SE", {
  timeZone: "Asia/Shanghai",
  year: "numeric",
  month: "2-digit",
  day: "2-digit",
});
export const today = () => campusDate.format(new Date());
export const dateOf = (s: string) => new Date(s + "T12:00:00Z");
export const shift = (s: string, n: number) =>
  new Date(dateOf(s).getTime() + n * 86400000).toISOString().slice(0, 10);
export const monday = (s: string) =>
  shift(s, -((dateOf(s).getUTCDay() + 6) % 7));
export const md = (s: string) =>
  Number(s.slice(5, 7)) + "月" + Number(s.slice(8, 10)) + "日";
export const days = "一二三四五六日".split("");
export const clock = (s: string) => s.slice(11, 16);
export function occurrence(data: Data, e: Entry, date: string): Occurrence {
  const status =
    data.states.find((s) => s.event === e.id && s.date === date)?.state ||
    "open";
  return { ...e, date, status };
}
function occurs(e: Entry, date: string) {
  const start = e.start.slice(0, 10);
  if (!start || date < start) return false;
  if (e.repeat === "custom" && e.pattern) {
    const p = e.pattern;
    const weeks = Math.round(
      (dateOf(monday(date)).getTime() - dateOf(monday(p.anchor)).getTime()) /
        604800000,
    );
    return (
      (!p.end || date <= p.end) &&
      p.days.includes(dateOf(date).getUTCDay() || 7) &&
      weeks % p.every === 0
    );
  }
  return (
    date === start ||
    e.repeat === "daily" ||
    (e.repeat === "weekly" &&
      dateOf(start).getUTCDay() === dateOf(date).getUTCDay())
  );
}
export function onDate(data: Data, date: string): Occurrence[] {
  return data.events
    .filter((e) => occurs(e, date))
    .map((e) => occurrence(data, e, date))
    .filter((e) => e.status !== "skip")
    .sort((a, b) => clock(a.start).localeCompare(clock(b.start)));
}
export function nextDeadline(data: Data, now: string) {
  const time = new Intl.DateTimeFormat("en-GB", {
    hour: "2-digit",
    minute: "2-digit",
    timeZone: "Asia/Shanghai",
  }).format(new Date());
  const result: Occurrence[] = [];
  for (const e of data.events.filter((e) => e.kind === "截止" && e.start)) {
    let date = e.start.slice(0, 10);
    if (e.repeat === "custom" && e.pattern) {
      date = date < now ? now : date;
      for (
        let i = 0;
        i < 14 * (data.states.length + 2) &&
        (!e.pattern.end || date <= e.pattern.end);
        i++, date = shift(date, 1)
      ) {
        if (
          occurs(e, date) &&
          date + "T" + clock(e.start) >= now + "T" + time &&
          occurrence(data, e, date).status === "open"
        ) {
          result.push(occurrence(data, e, date));
          break;
        }
      }
      continue;
    }
    if (e.repeat !== "none" && date < now) {
      const distance = Math.round(
        (dateOf(now).getTime() - dateOf(date).getTime()) / 86400000,
      );
      date =
        e.repeat === "weekly" ? shift(date, 7 * Math.ceil(distance / 7)) : now;
    }
    for (let i = 0; i <= data.states.length + 1; i++) {
      const item = occurrence(data, e, date);
      if (
        date + "T" + clock(e.start) >= now + "T" + time &&
        item.status === "open"
      ) {
        result.push(item);
        break;
      }
      if (e.repeat === "none") break;
      date = shift(date, e.repeat === "weekly" ? 7 : 1);
    }
  }
  return result.sort((a, b) =>
    (a.date + clock(a.start)).localeCompare(b.date + clock(b.start)),
  )[0];
}
export function emptyEntry(date: string): Entry {
  return {
    id: "",
    title: "",
    kind: "活动",
    start: date + "T09:00",
    minutes: 60,
    location: "",
    source: "手动记录",
    notes: "",
    repeat: "none",
  };
}
export type Run = (
  work: () => Promise<unknown>,
  success?: string,
) => Promise<boolean>;
