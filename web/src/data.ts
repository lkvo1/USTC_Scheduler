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
export interface Data {
  events: Entry[];
  states: { event: string; date: string; state: string }[];
  courses: {
    id: string;
    name: string;
    code?: string;
    term?: string;
    termStart?: string;
    termEnd?: string;
    period?: string;
    role?: string;
  }[];
  sections: {
    id: string;
    rows: { title?: string; text?: string; meta?: string }[];
  }[];
  sources: { id: string; name?: string; address: string; type: string }[];
}
export const emptyData: Data = {
  events: [],
  states: [],
  courses: [],
  sections: [],
  sources: [],
};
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
function between(start: string, end: string) {
  return Math.round(
    (dateOf(end).valueOf() - dateOf(start).valueOf()) / 86400000,
  );
}
export function nextDate(e: Entry, from: string) {
  const first = e.start.slice(0, 10);
  if (!first) return "";
  if (!e.repeat || e.repeat === "none") return first >= from ? first : "";
  const base = from < first ? first : from;
  if (e.repeat === "daily") return base;
  if (e.repeat === "weekly")
    return shift(base, (7 - (between(first, base) % 7)) % 7);
  const p = e.pattern;
  if (
    e.repeat !== "custom" ||
    !p ||
    !Number.isInteger(p.every) ||
    p.every < 1 ||
    !p.days?.some((d) => d >= 1 && d <= 7) ||
    !p.anchor
  )
    return "";
  const week = monday(base);
  const elapsed = between(monday(p.anchor), week) / 7;
  const phase = ((elapsed % p.every) + p.every) % p.every;
  const validDays = p.days
    .filter((d) => d >= 1 && d <= 7)
    .sort((a, b) => a - b);
  const index = dateOf(base).getUTCDay() || 7;
  const remaining = phase === 0 ? validDays.find((d) => d >= index) : undefined;
  const result =
    remaining !== undefined
      ? shift(week, remaining - 1)
      : shift(week, (p.every - phase) * 7 + validDays[0] - 1);
  return p.end && result > p.end ? "" : result;
}

export function onDate(data: Data, date: string): Occurrence[] {
  return data.events
    .filter((e) => nextDate(e, date) === date)
    .map((e) => occurrence(data, e, date))
    .filter((e) => e.status !== "skip")
    .sort((a, b) => clock(a.start).localeCompare(clock(b.start)));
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
  work: (device: string) => Promise<Data>,
  success?: string,
) => Promise<boolean>;
