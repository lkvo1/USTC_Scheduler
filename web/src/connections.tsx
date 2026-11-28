import { useEffect, useRef, useState } from "react";
import {
  ArrowDownToLine,
  ArrowUpRight,
  BookOpen,
  FileText,
  FolderOpen,
  RefreshCw,
  Search,
  ShieldCheck,
} from "lucide-react";
import { api, Course, Data, Run } from "./data";
import { currentTheme, setTheme, Theme } from "./theme";
import { DriveSettings } from "./DriveSettings";
import { Modal } from "./dialogs";

export function Account({ data, run }: { data: Data; run: Run }) {
  const c = data.campus;
  return (
    <section className="panel">
      <header>
        <ShieldCheck />
        <h2>科大统一身份认证</h2>
      </header>
      <p>
        {c.message ||
          (c.connected
            ? "已连接校园账号"
            : "连接自己的校园账号，读取课表、考试和 BB 课程。")}
      </p>
      <div className="actions left">
        <button onClick={() => run(() => api("campus/login", {}))}>
          {c.connected ? "重新登录" : "打开科大登录窗口"}
        </button>
        <button
          disabled={!c.connected}
          onClick={() =>
            run(
              () => api("campus/sync", {}),
              "校园同步已结束，请查看各来源结果",
            )
          }
        >
          <RefreshCw size={16} />
          同步校园日程
        </button>
      </div>
      <p className="muted">
        校园网络 · {c.network || "尚未检查"}{" "}
        <button
          className="link"
          onClick={() => run(() => api("campus/check", {}))}
        >
          检查连接
        </button>
      </p>
      {c.sources?.map((s, i) => (
        <p className="muted" key={i}>
          {s.ok ? "已读取" : "待检查"} · {s.message}
        </p>
      ))}
    </section>
  );
}
export function Sources({ data, run }: { data: Data; run: Run }) {
  const [type, setType] = useState("page"),
    [name, setName] = useState(""),
    [address, setAddress] = useState(""),
    [pass, setPass] = useState(""),
    [freq, setFreq] = useState(60);
  return (
    <div className="contentGrid">
      <div>
        <Account data={data} run={run} />
        <section className="panel">
          <h2>已订阅来源</h2>
          {data.sources.length === 0 && (
            <p className="muted">
              添加教师主页或科大邮箱后，可以在这里查看最近一次检查结果。
            </p>
          )}
          {data.sources.map((s) => (
            <div className="sourceItem" key={s.id}>
              <b>{s.name}</b>
              <small>
                {s.address} · 每 {s.frequency} 分钟
              </small>
              <p>
                {s.status}
                {s.last ? " · " + new Date(s.last).toLocaleString("zh-CN") : ""}
              </p>
              <button
                onClick={() => run(() => api("source/check", { id: s.id }))}
              >
                立即检查
              </button>{" "}
              <button
                onClick={() => {
                  if (confirm("移除此订阅来源？"))
                    void run(() => api("source/delete", { id: s.id }));
                }}
              >
                移除
              </button>
            </div>
          ))}
        </section>
      </div>
      <section className="panel">
        <h2>添加来源</h2>
        <form
          onSubmit={async (e) => {
            e.preventDefault();
            if (
              await run(
                () =>
                  api("source", {
                    type,
                    name,
                    address,
                    password: pass,
                    frequency: freq,
                  }),
                "来源已保存",
              )
            ) {
              setPass("");
              setAddress("");
              setName("");
            }
          }}
        >
          <label>
            来源类型
            <select
              value={type}
              onChange={(e) => {
                setType(e.target.value);
                setAddress("");
              }}
            >
              <option value="page">教师主页</option>
              <option value="mail">科大邮箱</option>
            </select>
          </label>
          <label>
            名称
            <input
              value={name}
              onChange={(e) => setName(e.target.value)}
              placeholder="例如：课程通知"
            />
          </label>
          <label>
            {type === "page" ? "网页地址" : "科大邮箱"}
            <input
              required
              type={type === "page" ? "url" : "text"}
              value={address}
              onChange={(e) => setAddress(e.target.value)}
            />
          </label>
          {type === "mail" && (
            <label>
              邮箱客户端专用密码
              <input
                required
                type="password"
                value={pass}
                onChange={(e) => setPass(e.target.value)}
              />
            </label>
          )}
          <label>
            检查间隔（分钟）
            <input
              type="number"
              required
              min={15}
              max={10080}
              value={freq}
              onChange={(e) => setFreq(+e.target.value)}
            />
          </label>
          <p className="muted">
            {type === "page"
              ? "首次检查记录现有正文，下次起提取新增通知。"
              : "以只读方式检查收件箱，自动过滤 BB 提交回执。"}
            电脑休眠时暂停检查。
          </p>
          <button className="primary">保存来源</button>
        </form>
      </section>
    </div>
  );
}
export function Settings({ data, run }: { data: Data; run: Run }) {
  const [appearance, setAppearance] = useState(currentTheme);
  const [m, set] = useState(data.model),
    [key, setKey] = useState(""),
    [models, list] = useState<string[]>([]),
    [message, msg] = useState("");
  const [backup, restore] = useState<{
    version: number;
    buckets: { events: unknown[]; [key: string]: unknown[] };
  } | null>(null);
  const picker = useRef<HTMLInputElement>(null);
  async function save() {
    return await run(async () => {
      const r = await api<{ sessionOnly?: boolean }>("model", { ...m, key });
      setKey("");
      msg(r.sessionOnly ? "密钥仅在本次运行有效" : "模型设置已保存");
    });
  }
  return (
    <div className="contentGrid">
      <section className="panel">
        <h2>图片识别模型</h2>
        <p className="muted">
          选择截图时会显示模型名称和服务地址，确认后才发送图片。
        </p>
        <form
          onSubmit={(e) => {
            e.preventDefault();
            void save();
          }}
        >
          <label>
            接口协议
            <select
              value={m.protocol}
              onChange={(e) => set({ ...m, protocol: e.target.value })}
            >
              <option value="OPENAI">OpenAI 兼容 / 科大词元计划</option>
              <option value="ANTHROPIC">Anthropic</option>
              <option value="GEMINI">Gemini</option>
            </select>
          </label>
          <label>
            服务地址
            <input
              type="url"
              required
              value={m.base}
              onChange={(e) => set({ ...m, base: e.target.value })}
            />
          </label>
          <label>
            个人密钥
            <input
              type="password"
              autoComplete="off"
              value={key}
              placeholder={
                data.model.hasKey && m.base === data.model.base
                  ? "已保存，可输入新密钥"
                  : "输入个人 API 密钥"
              }
              onChange={(e) => setKey(e.target.value)}
            />
          </label>
          <label>
            视觉模型
            <input
              list="model-list"
              value={m.model}
              placeholder="输入或选择模型名称"
              onChange={(e) => set({ ...m, model: e.target.value })}
            />
            <datalist id="model-list">
              {models.map((x) => (
                <option key={x}>{x}</option>
              ))}
            </datalist>
          </label>
          <div className="actions left">
            <button
              type="button"
              onClick={async () => {
                if (await save())
                  await run(async () => {
                    const v = await api<string[]>("models", {});
                    list(v);
                    msg("连接成功，已读取 " + v.length + " 个模型");
                  });
              }}
            >
              检查连接并读取模型
            </button>
            <button className="primary">保存</button>
          </div>
          {message && <p role="status">{message}</p>}
        </form>
      </section>
      <div>
        <DriveSettings data={data} run={run} />
        <section className="panel">
          <h2>外观</h2>
          <label>
            界面主题
            <select
              value={appearance}
              onChange={(event) => {
                const theme = event.target.value as Theme;
                setTheme(theme);
                setAppearance(theme);
              }}
            >
              <option value="light">浅色</option>
              <option value="system">跟随系统</option>
              <option value="dark">深色</option>
            </select>
          </label>
        </section>
        <section className="panel">
          <h2>数据与备份</h2>
          <p className="muted">备份包含日程、重复规则、来源配置和导入记录。</p>
          <div className="actions left">
            <a
              className="button"
              href="/api/calendar.ics"
              download="蜗壳日程.ics"
            >
              导出日历 ICS
            </a>
            <a
              className="button"
              href="/api/backup"
              download="蜗壳日程备份.json"
            >
              导出备份
            </a>
            <button onClick={() => picker.current?.click()}>恢复备份</button>
          </div>
          <input
            hidden
            type="file"
            accept=".json"
            ref={picker}
            onChange={async (e) => {
              const file = e.target.files?.[0];
              e.target.value = "";
              if (file)
                await run(async () => {
                  const b = JSON.parse(await file.text());
                  if (b.version !== 1 || !Array.isArray(b.buckets?.events))
                    throw Error("备份版本或内容无效");
                  restore(b);
                });
            }}
          />
          {backup && (
            <Modal close={() => restore(null)} title="恢复本机备份">
              <p>
                备份版本 {backup.version}，含 {backup.buckets.events.length}{" "}
                项日程。恢复后将替换本机的日程和来源配置。
                {data.drive?.enabled && "跨设备同步会暂停。核对恢复结果后，可在设置中重新启用。"}
              </p>
              <div className="actions">
                <button onClick={() => restore(null)}>取消</button>
                <button
                  className="primary"
                  onClick={async () => {
                    if (await run(() => api("restore", backup), "备份已恢复"))
                      restore(null);
                  }}
                >
                  确认恢复
                </button>
              </div>
            </Modal>
          )}
        </section>
        <section className="panel">
          <h2>本机服务</h2>
          <dl>
            <dt>版本</dt>
            <dd>{data.version}</dd>
            <dt>数据目录</dt>
            <dd>{data.directory}</dd>
            <dt>最近在线</dt>
            <dd>{new Date(data.online).toLocaleString("zh-CN")}</dd>
          </dl>
          <button
            onClick={() => {
              if (confirm("清除课程附件缓存和临时生成的作业、课件压缩包？"))
                void run(() => api("cache/clear", {}), "下载缓存已清理");
            }}
          >
            清理下载缓存
          </button>
        </section>
      </div>
    </div>
  );
}

interface FileRow {
  id: string;
  title: string;
  text?: string;
}
interface CourseRow {
  id?: string;
  title: string;
  text?: string;
  meta?: string;
  due?: string;
  url?: string;
  files?: FileRow[];
}
interface Section {
  rows: CourseRow[];
  partial: boolean;
}
const coursePeriods = ["当前学期", "历史学期", "即将开始", "学期未标注"];

export function Courses({ data, run }: { data: Data; run: Run }) {
  const termName = (course: Course) =>
    course.term ||
    course.code.match(/(?:^|[._-])(\d{4}(?:SP|SU|FA))$/i)?.[1] ||
    "";
  const terms = [...new Set(data.courses.map(termName).filter(Boolean))]
    .sort()
    .reverse();
  const [query, search] = useState(""),
    [period, filter] = useState("全部"),
    [showHistory, setShowHistory] = useState(false),
    [course, choose] = useState<Course | null>(null),
    [tab, pick] = useState("公告");
  const searchText = query.trim().toLowerCase();
  const matchingCourses = data.courses.filter(
    (c) =>
      (period === "全部" ||
        period === c.period ||
        period === "term:" + termName(c)) &&
      [c.name, c.code, termName(c), c.staffLabel || ""].some((value) =>
        value.toLowerCase().includes(searchText),
      ),
  );
  const [section, show] = useState<Section | null>(null),
    [file, select] = useState<FileRow | null>(null),
    [err, error] = useState(""),
    [rev, refresh] = useState(0);
  const [batch, setBatch] = useState(""),
    [failed, setFailed] = useState<FileRow[]>([]);
  const [busy, setBusy] = useState(false);
  const courseButton = useRef<HTMLButtonElement | null>(null);
  const selectedFileButton = useRef<HTMLButtonElement | null>(null);
  const previewClose = useRef<HTMLButtonElement | null>(null);
  const backButton = useRef<HTMLButtonElement | null>(null);
  const [compact, setCompact] = useState(
    matchMedia("(max-width: 1050px)").matches,
  );
  function closePreview() {
    select(null);
    requestAnimationFrame(() =>
      selectedFileButton.current?.focus({ preventScroll: true }),
    );
  }
  function back() {
    awaitingReturn.current = false;
    select(null);
    choose(null);
    requestAnimationFrame(() => {
      courseButton.current?.focus({ preventScroll: true });
      window.scrollTo(0, scroll.current);
    });
  }
  useEffect(() => {
    const mq = matchMedia("(max-width: 1050px)");
    const change = () => setCompact(mq.matches);
    mq.addEventListener("change", change);
    return () => mq.removeEventListener("change", change);
  }, []);
  useEffect(() => {
    if (file && !compact) previewClose.current?.focus({ preventScroll: true });
  }, [file, compact]);
  useEffect(() => {
    if (course) backButton.current?.focus();
  }, [course]);
  useEffect(() => {
    const escape = (e: KeyboardEvent) => {
      if (e.key !== "Escape" || document.querySelector("dialog[open]")) return;
      if (file) closePreview();
      else if (course) back();
    };
    window.addEventListener("keydown", escape);
    return () => window.removeEventListener("keydown", escape);
  }, [file, course]);
  const awaitingReturn = useRef(false);
  useEffect(() => {
    const returned = () => {
      if (document.visibilityState === "visible" && awaitingReturn.current) {
        awaitingReturn.current = false;
        refresh((n) => n + 1);
      }
    };
    window.addEventListener("focus", returned);
    document.addEventListener("visibilitychange", returned);
    return () => {
      window.removeEventListener("focus", returned);
      document.removeEventListener("visibilitychange", returned);
    };
  }, []);
  const request = useRef(0),
    scroll = useRef(0);
  useEffect(() => {
    const id = ++request.current;
    if (!course) return;
    show(null);
    error("");
    select(null);
    setBatch("");
    setFailed([]);
    api<Section>("course", { id: course.id, tab, refresh: rev > 0 })
      .then((v) => {
        if (id === request.current) show(v);
      })
      .catch(async (e) => {
        if (id !== request.current) return;
        const last =
          rev > 0
            ? await api<Section | null>("course", {
                id: course.id,
                tab,
                cacheOnly: true,
              }).catch(() => null)
            : null;
        if (id === request.current) {
          show(last);
          error(e.message + (last ? "。正在显示上次保存的内容。" : ""));
        }
      });
    return () => {
      request.current++;
    };
  }, [course, tab, rev]);
  async function download(rows: FileRow[]) {
    const generation = request.current;
    setBusy(true);
    const failures: FileRow[] = [];
    const ready: string[] = [];
    for (let i = 0; i < rows.length; i++) {
      if (generation !== request.current) break;
      setBatch("下载 " + (i + 1) + " / " + rows.length);
      try {
        await api("file/cache", { id: rows[i].id });
        ready.push(rows[i].id);
      } catch {
        failures.push(rows[i]);
      }
    }
    if (generation === request.current) {
      setFailed(failures);
      if (ready.length) {
        try {
          const bundle = await api<{ url: string }>("files/bundle", {
            ids: ready,
          });
          const link = document.createElement("a");
          link.href = bundle.url;
          link.download = "课程文件.zip";
          document.body.appendChild(link);
          link.click();
          link.remove();
        } catch (e) {
          setBatch(e instanceof Error ? e.message : "压缩包生成失败，请重试");
          setBusy(false);
          return;
        }
      }
      setBatch(
        "已准备下载 " +
          (rows.length - failures.length) +
          " 份，失败 " +
          failures.length +
          " 份",
      );
    }
    setBusy(false);
  }
  async function collectSubmissions(row: CourseRow) {
    if (!course || !row.id || busy) return;
    const generation = request.current;
    setBusy(true);
    setBatch("正在准备「" + row.title + "」的学生作业…");
    try {
      const result = await api<{ url: string; attempts: number }>(
        "course/submissions",
        { id: course.id, column: row.id },
      );
      if (request.current !== generation) return;
      const link = document.createElement("a");
      link.download = row.title + "-学生作业.zip";
      link.href = result.url + "?name=" + encodeURIComponent(link.download);
      document.body.appendChild(link);
      link.click();
      link.remove();
      setBatch("已准备 " + result.attempts + " 次提交，正在下载 ZIP。");
    } catch (e) {
      if (request.current === generation)
        setBatch(e instanceof Error ? e.message : "下载失败，请重试");
    } finally {
      setBusy(false);
    }
  }
  function fileButton(f: FileRow) {
    return (
      <button
        className="fileBtn"
        key={f.id}
        aria-pressed={file?.id === f.id}
        onClick={(e) => {
          selectedFileButton.current = e.currentTarget;
          select(f);
        }}
      >
        <FileText size={17} />
        {f.title}
      </button>
    );
  }
  return (
    <>
      <div hidden={!!course}>
        <div className="bar">
          <label className="search">
            <Search size={17} />
            <input
              aria-label="搜索课程"
              value={query}
              onChange={(e) => search(e.target.value)}
              placeholder="搜索课名、课堂号、学期或身份"
            />
          </label>
          <select
            aria-label="学期"
            value={period}
            onChange={(e) => filter(e.target.value)}
          >
            {["全部", ...coursePeriods].map((x) => (
              <option key={x}>{x}</option>
            ))}
            {terms.length > 0 && (
              <optgroup label="具体学期">
                {terms.map((term) => (
                  <option key={term} value={"term:" + term}>
                    {term}
                  </option>
                ))}
              </optgroup>
            )}
          </select>
          <button
            disabled={!data.campus.connected}
            onClick={() =>
              run(() => api("campus/roster", {}), "课程列表已更新")
            }
          >
            <RefreshCw size={16} />
            刷新课程
          </button>
        </div>
        {coursePeriods.map((group) => {
          const rows = matchingCourses.filter(
            (c) => (c.period || "学期未标注") === group,
          );
          if (!rows.length) return null;
          const collapsible =
            group === "历史学期" && !searchText && period === "全部";
          const heading = group + "（" + rows.length + "）";
          return (
            <section className="courseGroup" key={group}>
              <h2>
                {collapsible ? (
                  <button
                    aria-expanded={showHistory}
                    onClick={() => setShowHistory(!showHistory)}
                  >
                    {heading}
                    <span>{showHistory ? "收起" : "展开"}</span>
                  </button>
                ) : (
                  heading
                )}
              </h2>
              {(!collapsible || showHistory) &&
                rows.map((c) => (
                  <button
                    className="courseLine"
                    key={c.id}
                    onClick={(e) => {
                      courseButton.current = e.currentTarget;
                      scroll.current = window.scrollY;
                      choose(c);
                      pick("公告");
                      refresh(0);
                    }}
                  >
                    <BookOpen />
                    <span>
                      <b>{c.name}</b>
                      {c.staffLabel && (
                        <span className="courseRole">{c.staffLabel}</span>
                      )}
                      <small>
                        {c.code} · {c.term || c.period}
                      </small>
                    </span>
                    <ArrowUpRight />
                  </button>
                ))}
            </section>
          );
        })}
        {!!data.courses.length && !matchingCourses.length && (
          <p>没有匹配的课程。</p>
        )}
        {!data.courses.length && (
          <>
            <Account data={data} run={run} />
            <p className="muted">
              登录后点击「刷新课程」，按学期浏览 BB 资料。
            </p>
            <a
              href="https://www.bb.ustc.edu.cn/"
              target="_blank"
              rel="noreferrer"
            >
              打开 BB 官方网站 ↗
            </a>
          </>
        )}
      </div>
      {course && (
        <>
          <button ref={backButton} onClick={back}>
            ‹ 返回课程列表
          </button>
          <h2>
            {course.name}
            {course.staffLabel && (
              <span className="courseRole">{course.staffLabel}</span>
            )}
          </h2>
          <div className="courseWorkspace">
            <nav aria-label="课程栏目" className="courseTabs tabs">
              {["公告", "作业", "资源", "成绩"].map((t) => (
                <button
                  key={t}
                  className={tab === t ? "active" : ""}
                  onClick={() => {
                    pick(t);
                    refresh(0);
                  }}
                >
                  {t}
                </button>
              ))}
              <button aria-label="刷新栏目" onClick={() => refresh(rev + 1)}>
                <RefreshCw size={16} />
              </button>
            </nav>
            <div>
              {err && <p role="alert">{err}</p>}
              {!err && !section && <p role="status">正在读取课程内容…</p>}
              {section && (
                <div className={file && !compact ? "courseSplit" : ""}>
                  <section className="panel">
                    {section.partial && <p>部分项目读取失败，可以刷新重试。</p>}
                    {!section.rows.length && (
                      <p>
                        {tab === "作业"
                          ? "BB 尚未列出这门课的作业。"
                          : "本栏目暂无内容。"}
                      </p>
                    )}
                    {tab === "资源" && section.rows.some((r) => r.id) && (
                      <>
                        <button
                          disabled={busy}
                          onClick={() =>
                            download(
                              (failed.length
                                ? failed
                                : section.rows.filter(
                                    (r) => r.id,
                                  )) as FileRow[],
                            )
                          }
                        >
                          <FolderOpen size={16} />
                          {failed.length ? "重试失败文件" : "批量下载文件"}
                        </button>
                        <p role="status">{batch}</p>
                        {failed.map((f) => (
                          <small key={f.id}>{f.title}</small>
                        ))}
                      </>
                    )}
                    {tab === "作业" && batch && <p role="status">{batch}</p>}
                    {tab === "资源" && section.rows.some((r) => !r.id) && (
                      <p>连接 BB 后刷新本栏，即可在此设备下载附件。</p>
                    )}
                    {section.rows.map((r, i) => (
                      <article className="courseItem" key={r.id || i}>
                        {tab === "资源" ? (
                          r.id ? (
                            fileButton(r as FileRow)
                          ) : (
                            <b>{r.title}</b>
                          )
                        ) : (
                          <>
                            <b>{r.title}</b>
                            <small>
                              {r.meta} {r.due?.replace("T", " ")}
                            </small>
                          </>
                        )}
                        <p>{r.text}</p>
                        {r.files?.map(fileButton)}
                        {tab === "作业" && course.canCollect && r.id && (
                          <button
                            className="tonalAction"
                            disabled={busy || !data.campus.connected}
                            onClick={() => collectSubmissions(r)}
                          >
                            <ArrowDownToLine size={16} />
                            批量下载学生作业
                          </button>
                        )}
                        {r.url && !course.canCollect && (
                          <a
                            href={r.url}
                            target="_blank"
                            rel="noreferrer"
                            onClick={() => {
                              awaitingReturn.current = true;
                            }}
                          >
                            前往 BB 提交页 ↗
                          </a>
                        )}
                      </article>
                    ))}
                  </section>
                  {file &&
                    (compact ? (
                      <Modal title={file.title} close={closePreview}>
                        <Preview file={file} />
                      </Modal>
                    ) : (
                      <section className="panel filePreview">
                        <header>
                          <h3>{file.title}</h3>
                          <button ref={previewClose} onClick={closePreview}>
                            关闭预览
                          </button>
                        </header>
                        <Preview file={file} />
                      </section>
                    ))}
                </div>
              )}
            </div>
          </div>
        </>
      )}
    </>
  );
}

function Preview({ file }: { file: FileRow }) {
  return (
    <div className="previewContent">
      <a
        className="button"
        download
        href={"/api/file/" + file.id + "?download"}
      >
        <ArrowDownToLine size={16} />
        下载原件
      </a>
      {file.title.toLowerCase().endsWith(".pdf") && (
        <iframe title={file.title} src={"/api/file/" + file.id} />
      )}
    </div>
  );
}
