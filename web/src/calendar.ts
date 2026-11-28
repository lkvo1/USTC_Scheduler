import type { Data } from "./data";

const text = (value: string) =>
  value
    .replace(/\\/g, "\\\\")
    .replace(/\r\n|\n|\r/g, "\\n")
    .replace(/[,;]/g, (c) => "\\" + c);
const stamp = (d: Date) =>
  d
    .toISOString()
    .replace(/[-:]/g, "")
    .replace(/\.\d{3}Z$/, "Z");
function fold(line: string) {
  const encoder = new TextEncoder();
  let out = "",
    count = 0;
  for (const char of line) {
    const n = encoder.encode(char).length;
    if (count + n > 75) {
      out += "\r\n ";
      count = 1;
    }
    out += char;
    count += n;
  }
  return out;
}
export function exportCalendar(data: Data) {
  const lines = [
    "BEGIN:VCALENDAR",
    "VERSION:2.0",
    "PRODID:-//Woke//Scheduler//ZH",
    "CALSCALE:GREGORIAN",
  ];
  for (const e of data.events) {
    if (!e.start) continue;
    const start = new Date(e.start + "+08:00");
    if (!Number.isFinite(start.getTime())) continue;
    lines.push(
      "BEGIN:VEVENT",
      "UID:" + text(e.id) + "@woke",
      "DTSTAMP:" + stamp(new Date()),
      "DTSTART:" + stamp(start),
      "DTEND:" + stamp(new Date(start.getTime() + e.minutes * 60000)),
      "SUMMARY:" + text(e.title),
      "LOCATION:" + text(e.location || ""),
      "DESCRIPTION:" + text(e.notes || ""),
    );
    if (e.repeat === "daily" || e.repeat === "weekly")
      lines.push("RRULE:FREQ=" + e.repeat.toUpperCase());
    if (e.repeat === "custom" && e.pattern) {
      const p = e.pattern;
      const days = ["", "MO", "TU", "WE", "TH", "FR", "SA", "SU"];
      lines.push(
        "RRULE:FREQ=WEEKLY;WKST=MO;INTERVAL=" +
          p.every +
          ";BYDAY=" +
          p.days.map((i) => days[i]).join(",") +
          (p.end ? ";UNTIL=" + stamp(new Date(p.end + "T23:59:59+08:00")) : ""),
      );
    }
    for (const state of data.states) {
      if (state.event === e.id && state.state === "skip" && state.date) {
        lines.push(
          "EXDATE:" +
            stamp(
              new Date(state.date + "T" + e.start.slice(11, 16) + "+08:00"),
            ),
        );
      }
    }
    lines.push("END:VEVENT");
  }
  lines.push("END:VCALENDAR");
  const url = URL.createObjectURL(
    new Blob([lines.map(fold).join("\r\n") + "\r\n"], {
      type: "text/calendar;charset=utf-8",
    }),
  );
  const link = document.createElement("a");
  link.href = url;
  link.download = "蜗壳日程.ics";
  link.click();
  setTimeout(() => URL.revokeObjectURL(url), 30000);
}
