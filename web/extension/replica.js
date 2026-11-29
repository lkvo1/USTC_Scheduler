const uuid = /^[a-f\d]{8}-(?:[a-f\d]{4}-){3}[a-f\d]{12}$/i;
const fields = [
  "title",
  "start",
  "minutes",
  "kind",
  "location",
  "source",
  "notes",
  "repeat",
  "pattern",
];
const day = /^\d{4}-\d\d-\d\d$/;
function check(ok, message = "云盘同步文件格式异常。") {
  if (!ok) throw Error(message);
}

export function replica() {
  const records = Object.create(null);
  let clock = 0;
  function merge(doc) {
    check(
      doc?.version === 1 &&
        doc.records &&
        typeof doc.records === "object" &&
        !Array.isArray(doc.records),
    );
    for (const [key, row] of Object.entries(doc.records)) {
      check(/^(event|state|source|course|section)\/.+/.test(key));
      check(row && typeof row === "object" && Array.isArray(row["@live"]));
      const record = (records[key] ??= Object.create(null));
      for (const [field, reg] of Object.entries(row)) {
        check(Array.isArray(reg) && reg.length === 3);
        const [tick, device, value] = reg;
        check(Number.isSafeInteger(tick) && tick > 0 && uuid.test(device));
        if (field === "@live") check(typeof value === "boolean");
        const old = record[field];
        let wins = !old || tick > old[0];
        if (old && old[0] === tick) {
          wins =
            field === "@live" && old[2] !== value ? !value : device > old[1];
        }
        if (wins) record[field] = reg;
        clock = Math.max(clock, tick);
      }
    }
  }

  function project() {
    const buckets = {
      event: [],
      state: [],
      course: [],
      section: [],
      source: [],
    };
    for (const [key, row] of Object.entries(records)) {
      if (!row["@live"][2]) continue;
      const slash = key.indexOf("/");
      const data = Object.fromEntries(
        Object.entries(row)
          .filter(([name]) => name !== "@live")
          .map(([name, r]) => [name, r[2]]),
      );
      buckets[key.slice(0, slash)].push({ ...data, id: key.slice(slash + 1) });
    }
    return {
      events: buckets.event,
      states: buckets.state,
      courses: buckets.course,
      sections: buckets.section,
      sources: buckets.source,
    };
  }

  function change(device, op) {
    const { id, type } = op;
    check(
      typeof id === "string" && id.length > 0 && id.length <= 2048,
      "日程编号无效。",
    );
    const key = "event/" + id;
    const existing = records[key];
    const live = existing?.["@live"]?.[2];
    const stamp = clock + 1;
    check(Number.isSafeInteger(stamp));
    function set(k, values) {
      const row = (records[k] ??= Object.create(null));
      for (const [f, value] of Object.entries(values))
        row[f] = [stamp, device, value];
    }
    if (type === "event") {
      const patch = op.changes;
      check(
        patch && Object.keys(patch).every((f) => fields.includes(f)),
        "日程字段无效。",
      );
      if (op.create) {
        check(
          uuid.test(id) &&
            fields
              .filter((f) => f !== "pattern")
              .every((f) => Object.hasOwn(patch, f)),
        );
        if (existing) {
          check(
            live &&
              Object.entries(patch).every(
                ([f, v]) =>
                  JSON.stringify(existing[f]?.[2]) === JSON.stringify(v),
              ),
            "日程已更改，请刷新。",
          );
          return;
        }
      } else check(live, "这项日程已经删除，请刷新。");
      const event = {
        ...Object.fromEntries(
          Object.entries(existing || {}).map(([f, r]) => [f, r[2]]),
        ),
        ...patch,
      };
      check(
        typeof event.title === "string" &&
          event.title.trim() &&
          event.title.length <= 500,
        "请填写日程标题（最多 500 字）。",
      );
      check(
        typeof event.start === "string" &&
          (!event.start ||
            /^\d{4}-\d\d-\d\dT\d\d:\d\d(:\d\d)?$/.test(event.start)),
        "开始时间无效。",
      );
      check(
        ["none", "daily", "weekly", "custom"].includes(event.repeat) &&
          (event.repeat === "none" || event.start),
        "重复日程需要开始时间。",
      );
      check(
        Number.isInteger(event.minutes) &&
          event.minutes >= 0 &&
          event.minutes <= 10080,
        "时长无效。",
      );
      if (Object.hasOwn(patch, "repeat") && patch.repeat !== "custom")
        patch.pattern = null;
      set(key, op.create ? { "@live": true, ...patch } : patch);
    } else if (type === "delete") {
      if (!live) return;
      set(key, { "@live": false });
      for (const k of Object.keys(records))
        if (k.startsWith("state/" + id + "@")) set(k, { "@live": false });
    } else if (type === "mark") {
      check(
        live &&
          ["open", "done", "skip"].includes(op.state) &&
          (op.date === "" || day.test(op.date)),
        "日程或日期无效，请刷新。",
      );
      set("state/" + id + "@" + op.date, {
        "@live": true,
        event: id,
        date: op.date,
        state: op.state,
      });
    } else throw Error("未知的日程操作。");
    clock = stamp;
  }
  return { records, merge, project, change };
}

export async function workspace(dav, device, op) {
  const merged = replica();
  for (const name of await dav.files()) merged.merge(await dav.get(name));
  if (op?.type === "import") {
    check(
      Array.isArray(op.entries) &&
        op.entries.length > 0 &&
        op.entries.length <= 64,
      "请选择要添加的日程。",
    );
    const eventKey = (event) =>
      JSON.stringify([event.title?.trim(), event.start || ""]);
    const existing = new Set(merged.project().events.map(eventKey));
    let added = 0;
    for (const { id, changes } of op.entries) {
      const key = eventKey(changes);
      if (existing.has(key)) continue;
      merged.change(device, { type: "event", id, changes, create: true });
      existing.add(key);
      added++;
    }
    if (added) await dav.put(device, merged.records);
  } else if (op) {
    merged.change(device, op);
    await dav.put(device, merged.records);
  }
  return merged.project();
}
