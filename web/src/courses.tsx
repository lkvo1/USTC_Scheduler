import { useState } from "react";
import {
  ArrowLeft,
  BookOpen,
  ChevronDown,
  ChevronRight,
  ClipboardList,
  FileText,
  Folder,
  Megaphone,
} from "lucide-react";
import { Data } from "./data";
import { Modal } from "./dialogs";
import { PageHeader } from "./planner";

const categories = [
  ["公告", Megaphone],
  ["作业", ClipboardList],
  ["课程资源", Folder],
  ["成绩", BookOpen],
] as const;
const periods = ["当前学期", "历史学期", "即将开始", "学期未标注"];
type Course = Data["courses"][number];
function period(c: Course, today: string) {
  if (c.termStart && c.termEnd && c.termStart <= c.termEnd) {
    if (today < c.termStart) return "即将开始";
    if (today > c.termEnd) return "历史学期";
    return "当前学期";
  }
  if (!c.termStart && c.termEnd && today > c.termEnd) return "历史学期";
  if (!c.termEnd && c.termStart && today < c.termStart) return "即将开始";
  const stored = (
    {
      CURRENT: "当前学期",
      HISTORY: "历史学期",
      UPCOMING: "即将开始",
      UNKNOWN: "学期未标注",
    } as Record<string, string>
  )[c.period || ""];
  const code = c.code?.trim().match(/(?:^|[.\s_-])(\d{4})(FA|SP|SU)$/i);
  if (!code)
    return stored || periods.find((p) => p === c.period) || "学期未标注";
  const year = Number(today.slice(0, 4)),
    month = Number(today.slice(5, 7)),
    season = code[2].toUpperCase();
  const termYear = Number(code[1]);
  const current =
    season === "FA"
      ? (termYear === year && month >= 8) ||
        (termYear === year - 1 && month <= 2)
      : termYear === year &&
        (season === "SP" ? month >= 2 && month <= 7 : month >= 7 && month <= 8);
  if (current) return "当前学期";
  return code[1] + "-" + { FA: "09", SP: "03", SU: "07" }[season] + "-01" >
    today
    ? "即将开始"
    : "历史学期";
}
const staff = (role?: string) =>
  ({
    TeachingAssistant: "我是助教",
    Instructor: "我是教师",
    Grader: "我是批阅者",
  })[role || ""];
export function Courses({
  data,
  date,
  reload,
  connect,
  connected,
  demo,
}: {
  data: Data;
  date: string;
  reload: () => void;
  connect: () => void;
  connected: boolean;
  demo: boolean;
}) {
  const [query, search] = useState(""),
    [history, expand] = useState(false),
    [selected, select] = useState(""),
    [category, choose] = useState("公告");
  const [detail, show] = useState<number | null>(null);
  const course = data.courses.find((c) => c.id === selected);
  const matches = data.courses
    .filter((c) =>
      [c.name, c.code, c.term, staff(c.role)]
        .join(" ")
        .toLowerCase()
        .includes(query.trim().toLowerCase()),
    )
    .sort(
      (a, b) =>
        (b.termStart || "").localeCompare(a.termStart || "") ||
        a.name.localeCompare(b.name, "zh-CN"),
    );
  const available = (id: string, cat: string) =>
    data.sections.find(
      (s) => s.id === id + "/" + (cat === "课程资源" ? "资源" : cat),
    ) ?? data.sections.find((s) => s.id === id + "/" + cat);
  const rows = course ? available(course.id, category)?.rows || [] : [];
  const item = detail === null ? null : rows[detail];
  if (course)
    return (
      <>
        <PageHeader
          title={course.name || course.code || "课程"}
          action={
            <button
              className="headerAction"
              onClick={() => {
                select("");
                show(null);
              }}
            >
              <ArrowLeft size={16} /> 返回课程
            </button>
          }
        />
        <div className="courseFinder">
          <div className="courseCategories" aria-label="课程栏目">
            {categories.map(([name, Icon]) => (
              <button
                key={name}
                aria-pressed={category === name}
                onClick={() => {
                  choose(name);
                  show(null);
                }}
              >
                <Icon size={24} />
                {name}
              </button>
            ))}
          </div>
          <section className="courseFiles">
            <h2>{category}</h2>
            {!rows.length ? (
              <p className="secondary">云盘中暂无此栏目的内容。</p>
            ) : (
              <div className="fileGrid">
                {rows.map((row, i) => (
                  <button key={i} onClick={() => show(i)}>
                    <FileText size={30} />
                    <b>{row.title || category}</b>
                    <small>{row.meta}</small>
                  </button>
                ))}
              </div>
            )}
          </section>
        </div>
        {item && (
          <Modal title={item.title || category} close={() => show(null)}>
            <div className="detailBody">
              {item.meta && <small>{item.meta}</small>}
              <p>{item.text || "云盘中暂无正文。"}</p>
            </div>
          </Modal>
        )}
      </>
    );
  return (
    <>
      <PageHeader
        title="课程"
        action={
          !demo && (
            <button
              className="headerAction"
              onClick={connected ? reload : connect}
            >
              {connected ? "刷新" : "连接云盘"}
            </button>
          )
        }
      />
      <div className="inner content">
        {data.courses.length > 0 && (
          <input
            type="search"
            aria-label="搜索课程、课堂号或学期"
            placeholder="搜索课程、课堂号或学期"
            value={query}
            onChange={(e) => search(e.target.value)}
          />
        )}
        {!matches.length && (
          <p className="secondary">
            {query
              ? "没有匹配的课程。"
              : "云盘中尚无课程。在手机上刷新课程并同步后，可在这里查看。"}
          </p>
        )}
        {periods.map((p) => {
          const courses = matches.filter((c) => period(c, date) === p);
          if (!courses.length) return null;
          const fold = p === "历史学期" && !query.trim();
          return (
            <section className="term" key={p}>
              {fold ? (
                <button
                  className="termTitle"
                  aria-expanded={history}
                  onClick={() => expand(!history)}
                >
                  {p}（{courses.length}）
                  {history ? <ChevronDown /> : <ChevronRight />}
                </button>
              ) : (
                <h2>
                  {p}（{courses.length}）
                </h2>
              )}
              {(!fold || history) &&
                courses.map((c) => (
                  <button
                    className="courseRow"
                    key={c.id}
                    onClick={() => {
                      select(c.id);
                      choose(
                        categories.find(
                          ([cat]) => available(c.id, cat)?.rows.length,
                        )?.[0] || "公告",
                      );
                      show(null);
                    }}
                  >
                    <Folder size={32} />
                    <span>
                      <b>{c.name || c.code}</b>
                      {staff(c.role) && <small>{staff(c.role)}</small>}
                      <small>
                        {[c.term, c.code].filter(Boolean).join(" · ")}
                      </small>
                    </span>
                    <ChevronRight size={17} />
                  </button>
                ))}
            </section>
          );
        })}
      </div>
    </>
  );
}
