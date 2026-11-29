import test from "node:test";
import assert from "node:assert/strict";
import { emptyData, emptyEntry, onDate } from "../src/data.ts";
import { dayLoad, groupOf, scheduleItems } from "../src/agenda.ts";

const today = "2026-11-28";
const event = { ...emptyEntry(today), id: "a", title: "讨论课" };
const occurrence = (date, status = "open") => ({ ...event, date, status });

test("list and month agree on alternating weeks, skipped days and the final occurrence", () => {
  const entry = {
    ...event,
    start: "2026-11-02T09:00",
    repeat: "custom",
    pattern: {
      anchor: "2026-11-02",
      days: [3, 1],
      every: 2,
      end: "2026-12-02",
    },
  };
  const data = {
    ...emptyData,
    events: [entry],
    states: [
      { event: "a", date: "2026-11-18", state: "done" },
      { event: "a", date: "2026-11-30", state: "skip" },
    ],
  };
  assert.deepEqual(
    scheduleItems(data, today).map((e) => [e.date, e.status]),
    [
      ["2026-11-18", "done"],
      ["2026-12-02", "open"],
    ],
  );
  for (const day of ["2026-11-23", "2026-11-30", "2026-12-14"])
    assert.equal(onDate(data, day).length, 0);
  assert.equal(onDate(data, "2026-12-02")[0].id, "a");
  assert.equal(
    scheduleItems(data, "2026-12-03").filter((e) => e.status === "open").length,
    0,
  );
});

test("today, next week and undated task buckets match the tablet cutoff", () => {
  const bucket = (e) => groupOf(e, today, "09:00");
  assert.equal(bucket(occurrence(today)), "已逾期");
  assert.equal(
    bucket({ ...occurrence(today), start: today + "T09:01" }),
    "今天",
  );
  assert.equal(bucket(occurrence("2026-11-29")), "明天");
  assert.equal(bucket(occurrence("2026-12-04")), "7 天内");
  assert.equal(bucket(occurrence("2026-12-05")), "以后");
  assert.equal(bucket(occurrence("")), "日期待确认");
  assert.equal(bucket(occurrence(today, "done")), "已完成");
});

test("month load counts overlaps once and uses outstanding deadlines", () => {
  const row = { ...occurrence(today), minutes: 100 };
  assert.equal(dayLoad([row, { ...row, id: "b" }], today, "08:00"), "轻松");
  assert.equal(dayLoad([{ ...row, minutes: 180 }], today, "08:00"), "较忙");
  assert.equal(dayLoad([{ ...row, kind: "截止" }], today, "07:00"), "紧张");
  assert.equal(
    dayLoad([{ ...row, kind: "截止", status: "done" }], today, "07:00"),
    "轻松",
  );
  assert.equal(dayLoad([{ ...row, kind: "考试" }], today, "07:00"), "紧张");
});
