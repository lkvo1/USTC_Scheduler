package cn.edu.ustc.scheduler;

import java.text.Normalizer;
import java.time.DateTimeException;
import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.temporal.TemporalAdjusters;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Offline extraction of actionable Chinese notices. All assumptions are preserved in notes. */
public final class RuleParser {
    private RuleParser() { }

    private static final String NUM = "[0-9零〇一二两三四五六七八九十]{1,4}";
    private static final Pattern CALENDAR_DATE = Pattern.compile(
            "(?:(?<year>[0-9零〇一二三四五六七八九]{4})年)?(?<month>" + NUM + ")月(?<day>" + NUM + ")[日号]?"
                    + "|(?<![0-9])(?<isoYear>20\\d{2})[-/.](?<isoMonth>\\d{1,2})[-/.](?<isoDay>\\d{1,2})(?![0-9])"
                    + "|(?<![0-9/.-])(?<shortMonth>\\d{1,2})/(?<shortDay>\\d{1,2})(?![0-9/])");
    private static final Pattern RELATIVE_DATE = Pattern.compile(
            "(?<relative>大后天|后天|明天|明日|明早|明晚|明晨|今天|今日|今晚|今早|今晨|昨天|昨日)"
                    + "|(?<offset>" + NUM + ")天(?<direction>后|内|前)");
    private static final Pattern WEEK_DATE = Pattern.compile(
            "(?<week>下下|下|本|这|上)?(?:周|星期|礼拜)(?<weekday>[一二三四五六日天1-7])");
    private static final Pattern CLOCK_TIME = Pattern.compile(
            "(?<![0-9])(?<period>凌晨|清晨|早上|早晨|上午|中午|午后|下午|傍晚|晚上|晚间|夜里|今晚|明晚|今早|明早)?\\s*"
                    + "(?:(?<hour>\\d{1,2}):(?<minute>\\d{2})(?::(?<second>\\d{2}))?(?![0-9:])"
                    + "|(?<zhHour>" + NUM + ")(?:点|时)(?:(?<half>半|一刻|三刻)|(?<zhMinute>" + NUM + ")分?)?)");
    private static final Pattern COLON_LIKE_TIME = Pattern.compile("(?<![0-9])[0-9]{1,3}:[0-9]{1,3}(?::[0-9]{1,3})?(?![0-9])");
    private static final Pattern ACTION = Pattern.compile(
            "截止|截至|最迟|最晚|到期|(?i:(?<![a-z])(?:ddl|deadline)(?![a-z]))|提交|上交|补交|递交|交付|上传|交给|"
                    + "交(?:一下|下|一份)?(?:作业|报告|材料|论文|申请|实验)|缴费|缴纳|报名|签到|打卡|"
                    + "开会|会议|集合|考试|答辩|上课|开课|讲座|培训|参加|预约|完成|填写|填报|汇报|"
                    + "准备|阅读|复习|预习|批改|(?:作业|任务|实验|安排)\\s*[:：]");
    private static final Pattern CLOSED = Pattern.compile(
            "已(?:经)?(?:完成|提交|上交|报名|缴费|结束|取消)|提交成功|报名成功|支付成功|"
                    + "(?:会议|考试|讲座|任务|活动)(?:已经)?取消|(?:不用|无需|不必|不要)(?:再)?(?:交|提交|上交|完成|报名|参加|开会|缴费|签到|打卡|考试)|"
                    + "交完(?:了)?(?:作业|报告)|任务完成");
    private static final Pattern COMPLETED_AUDIENCE = Pattern.compile(
            "^已(?:经)?(?:完成|提交|上交|报名|缴费)[^，,。；;\\n]{0,40}?的(?:各位)?(?:同学们?|成员|人员|小组|同事)[，,\\s]*");
    // A deadline restatement alone must not turn a completed task into a new request.
    private static final Pattern REQUEST_ACTION = Pattern.compile(
            "提交|上交|补交|递交|交付|上传|交给|交(?:一下|下|一份)?(?:作业|报告|材料|论文|申请|实验)|"
                    + "缴费|缴纳|报名|签到|打卡|开会|集合|考试|答辩|上课|开课|参加|预约|完成|填写|填报|汇报|准备|阅读|复习|预习|批改");
    private static final Pattern QUESTION = Pattern.compile(
            "什么时候|何时|是否|是不是|要不要|(?:吗|么|没|没有|了没)[?？!！]*$|(?:交|截止|提交)(?:[?？])$");
    private static final Pattern JUNK = Pattern.compile(
            "验证码|校验码|动态密码|快递已签收|物流提醒|红包|优惠券|限时秒杀|直播开播|点击领取|广告推广");
    private static final Pattern UNCERTAIN = Pattern.compile(
            "暂定|待定|可能|也许|或许|大概|预计|另行通知|时间未定|时间待通知");
    private static final Pattern REVISION = Pattern.compile(
            "改为|改到|改成|调整为|调整到|延期至|延至|推迟至|推迟到|变更为|提前至|提前到");
    private static final Pattern HIGH_PRIORITY = Pattern.compile("紧急|务必|必须|尽快|抓紧|重要|加急|马上|立即");
    private static final Pattern LOW_PRIORITY = Pattern.compile("有空|不着急|不急|不紧急|非紧急|选做|自愿|可选|选读");
    private static final Pattern HEADER = Pattern.compile("(?:通知|提醒|作业|任务|安排|事项|待办)(?:清单)?[:：]?");

    /**
     * Knobs for the configurable keyword mode. Null patterns mean the built-in lists, so
     * {@code new Options()} behaves exactly like {@link #extract(String, String, long)}.
     */
    public static final class Options {
        /** Segments must contain one of these to count as a task; null = built-in action words. */
        public Pattern trigger;
        /** Segments containing one of these are skipped; null = built-in junk words. */
        public Pattern exclude;
        /** Extra date formats that count as "has a date" even when the built-in resolver cannot read them. */
        public List<Pattern> extraDates = new ArrayList<>();
        /** Drop segments without a resolvable (or custom-matched) date. */
        public boolean requireDate;
        /** Skip the action-word gate (used when another judge has already decided it is a task). */
        public boolean skipActionGate;
        /** Monday of teaching week 1; when set, “第8周周三” becomes an exact date. */
        public LocalDate firstTeachingMonday;
    }

    private static final Pattern TEACHING_WEEK = Pattern.compile(
            "第\\s*(?<week>[0-9]{1,2}|[一二三四五六七八九十]{1,3})\\s*(?:教学)?周\\s*(?:的)?(?:周|星期|礼拜)(?<weekday>[一二三四五六日天1-7])");

    /** Rewrites teaching-week dates into calendar dates the resolver understands. */
    static String applyTeachingWeeks(String text, LocalDate firstMonday) {
        if (firstMonday == null) return text;
        Matcher m = TEACHING_WEEK.matcher(text);
        StringBuffer out = new StringBuffer();
        while (m.find()) {
            int week = chineseNumber(m.group("week"));
            String day = m.group("weekday");
            int weekday = Character.isDigit(day.charAt(0)) ? Integer.parseInt(day) : Math.min(7, "一二三四五六日天".indexOf(day) + 1);
            String replacement = m.group();
            if (week >= 1 && week <= 30 && weekday >= 1 && weekday <= 7) {
                LocalDate date = firstMonday.plusWeeks(week - 1).plusDays(weekday - 1);
                replacement = date.getYear() + "年" + date.getMonthValue() + "月" + date.getDayOfMonth() + "日";
            }
            m.appendReplacement(out, Matcher.quoteReplacement(replacement));
        }
        m.appendTail(out);
        return out.toString();
    }

    private static int chineseNumber(String value) {
        if (value.matches("[0-9]+")) return Integer.parseInt(value);
        String digits = "零一二三四五六七八九";
        if (value.equals("十")) return 10;
        if (value.length() == 2 && value.charAt(0) == '十') return 10 + digits.indexOf(value.charAt(1));
        if (value.length() == 2 && value.charAt(1) == '十') return digits.indexOf(value.charAt(0)) * 10;
        if (value.length() == 3 && value.charAt(1) == '十') return digits.indexOf(value.charAt(0)) * 10 + digits.indexOf(value.charAt(2));
        return value.length() == 1 ? digits.indexOf(value.charAt(0)) : -1;
    }

    /** Built-in trigger words, shown in settings as the editable default list. */
    public static final String[] DEFAULT_TRIGGERS = {
            "截止", "截至", "最迟", "最晚", "到期", "ddl", "deadline", "提交", "上交", "补交", "递交", "交付", "上传",
            "交作业", "交报告", "交材料", "交论文", "交申请", "交实验", "缴费", "缴纳", "报名", "签到", "打卡",
            "开会", "会议", "集合", "考试", "答辩", "上课", "开课", "讲座", "培训", "参加", "预约", "完成", "填写",
            "填报", "汇报", "准备", "阅读", "复习", "预习", "批改"};

    /** Built-in exclusion words. */
    public static final String[] DEFAULT_EXCLUDES = {
            "验证码", "校验码", "动态密码", "快递已签收", "物流提醒", "红包", "优惠券", "限时秒杀", "直播开播", "点击领取", "广告推广"};

    /** A word list as one case-insensitive literal pattern, or null when the list is empty. */
    public static Pattern wordPattern(List<String> words) {
        StringBuilder regex = new StringBuilder();
        for (String word : words) {
            if (word == null || word.trim().isEmpty()) continue;
            if (regex.length() > 0) regex.append('|');
            regex.append(Pattern.quote(word.trim()));
        }
        return regex.length() == 0 ? null : Pattern.compile(regex.toString(), Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);
    }

    /** Cheap local check used before sending text to a cloud judge: a date, or an action word, and no junk. */
    public static boolean looksRelevant(String text) {
        if (text == null) return false;
        String normalized = Normalizer.normalize(text, Normalizer.Form.NFKC);
        if (JUNK.matcher(normalized).find()) return false;
        return hasDate(normalized) || ACTION.matcher(normalized).find();
    }

    /** A missing/ambiguous date is 0. An unambiguous date without a clock uses explicit 23:59. */
    public static List<Task> extract(String text, String source, long now) {
        return extract(text, source, now, null);
    }

    public static List<Task> extract(String text, String source, long now, Options options) {
        Pattern trigger = options != null && options.trigger != null ? options.trigger : ACTION;
        Pattern exclude = options != null && options.exclude != null ? options.exclude : JUNK;
        boolean requireDate = options != null && options.requireDate;
        boolean skipActionGate = options != null && options.skipActionGate;
        List<Pattern> extraDates = options != null && options.extraDates != null ? options.extraDates : new ArrayList<>();
        List<Task> result = new ArrayList<>();
        if (text == null || text.trim().isEmpty()) return result;
        String normalized = Normalizer.normalize(text, Normalizer.Form.NFKC)
                .replace('\r', '\n').replaceAll("[\\p{Cntrl}&&[^\\n\\t]]", "").trim();
        if (options != null) normalized = applyTeachingWeeks(normalized, options.firstTeachingMonday);
        LocalDate today = java.time.Instant.ofEpochMilli(now).atZone(ZoneId.systemDefault()).toLocalDate();
        String context = "";
        Set<String> seen = new LinkedHashSet<>();
        for (String raw : segments(normalized)) {
            String segment = raw.replaceFirst("^\\s*(?:[-•●]|\\d+[、.)]|[一二三四五六七八九十]+、)\\s*", "").trim();
            if (segment.isEmpty()) continue;
            if (isHeader(segment)) {
                context = segment;
                continue;
            }
            String originalSegment = segment;
            Matcher audience = COMPLETED_AUDIENCE.matcher(segment);
            boolean conditionalAudience = audience.find();
            if (conditionalAudience) segment = segment.substring(audience.end()).trim();
            if ((!skipActionGate && !trigger.matcher(segment).find()) || CLOSED.matcher(segment).find()
                    || QUESTION.matcher(segment).find() || exclude.matcher(segment).find()) continue;

            // A temporal heading such as “明天18:00前：” applies to each subsequent list item.
            String combined = hasDate(segment) ? segment : (context.isEmpty() ? segment : context + " " + segment);
            Resolution resolution = resolve(combined, today);
            boolean customDate = false;
            for (Pattern date : extraDates) if (date.matcher(combined).find()) { customDate = true; break; }
            if (requireDate && resolution.dueAt == 0 && !customDate) continue;
            Task task = new Task();
            task.createdAt = now;
            task.source = source == null || source.trim().isEmpty() ? "文本导入" : source.trim();
            task.originalText = conditionalAudience
                    ? (hasDate(segment) || context.isEmpty() ? originalSegment : context + " " + originalSegment)
                    : combined;
            task.title = title(segment);
            task.dueAt = resolution.dueAt;
            task.notes = resolution.notes;
            if (conditionalAudience) task.notes += (task.notes.isEmpty() ? "" : "；")
                    + "原通知含适用对象条件，请核对是否需要处理";
            if (customDate && resolution.dueAt == 0) task.notes += (task.notes.isEmpty() ? "" : "；")
                    + "匹配了自定义日期格式，但无法换算成具体时间，请手动确认";
            task.priority = LOW_PRIORITY.matcher(segment).find() ? 3 : HIGH_PRIORITY.matcher(segment).find() ? 1 : 2;
            String key = task.title + "\u0000" + task.dueAt;
            if (seen.add(key)) result.add(task);
        }
        return result;
    }

    private static List<String> segments(String text) {
        List<String> result = new ArrayList<>();
        for (String sentence : text.split("[\\n;；。]+")) {
            String[] clauses = sentence.split("[,，]");
            boolean independent = clauses.length > 1;
            boolean closedBackground = false;
            boolean freshRequest = false;
            boolean closedAfterRequest = false;
            boolean separableBackground = clauses.length > 1;
            for (String clause : clauses) {
                if (!ACTION.matcher(clause).find() || !hasDate(clause)) independent = false;
                if (CLOSED.matcher(clause).find()) {
                    closedBackground = true;
                    if (freshRequest) closedAfterRequest = true;
                }
                else if (hasDate(clause) && REQUEST_ACTION.matcher(clause.replaceAll(
                        "(?:报名|提交|上交|缴费)?(?:截止|截至|到期)(?:时间|日期)?", "")).find()) freshRequest = true;
                else separableBackground = false;
            }
            if (!closedAfterRequest && !COMPLETED_AUDIENCE.matcher(sentence.trim()).find()
                    && (independent || (separableBackground && closedBackground && freshRequest))) {
                for (String clause : clauses) result.add(clause);
            } else result.add(sentence);
        }
        return result;
    }

    private static boolean isHeader(String segment) {
        if (HEADER.matcher(segment).matches()) return true;
        String stripped = CALENDAR_DATE.matcher(segment).replaceAll("");
        stripped = RELATIVE_DATE.matcher(stripped).replaceAll("");
        stripped = WEEK_DATE.matcher(stripped).replaceAll("");
        stripped = CLOCK_TIME.matcher(stripped).replaceAll("");
        stripped = stripped.replaceAll("[\\s:：,，、()（）]|之前|以前|截止|截至|通知|提醒|作业|任务|清单|安排|事项|待办|前|内|统一|均需", "");
        return hasDate(segment) && stripped.isEmpty();
    }

    private static boolean hasDate(String s) {
        return CALENDAR_DATE.matcher(s).find() || RELATIVE_DATE.matcher(s).find() || WEEK_DATE.matcher(s).find();
    }

    private static Resolution resolve(String text, LocalDate today) {
        Resolution result = new Resolution();
        String dateText = text;
        Matcher revision = REVISION.matcher(text);
        int lastRevision = -1;
        while (revision.find()) lastRevision = revision.end();
        if (lastRevision >= 0 && hasDate(text.substring(lastRevision))) {
            dateText = text.substring(lastRevision);
            result.add("检测到时间调整，按调整后的日期解析；请核对是否已有旧日程");
        }
        if (UNCERTAIN.matcher(dateText).find()) {
            result.add("原文时间尚不确定，截止时间待确认");
            return result;
        }
        if (dateText.matches("(?s).*(?:每周|每星期|每月|每天|每日|每晚|每早).*")) {
            result.add("原文是重复安排，请确认重复规则；未自动创建单次截止时间");
            return result;
        }
        List<LocalDate> dates = new ArrayList<>();
        boolean invalid = false;
        boolean assumedYear = false;
        Matcher explicit = CALENDAR_DATE.matcher(dateText);
        while (explicit.find()) {
            try {
                int year, month, day;
                if (explicit.group("month") != null) {
                    assumedYear |= explicit.group("year") == null;
                    year = explicit.group("year") == null ? today.getYear() : number(explicit.group("year"));
                    month = number(explicit.group("month"));
                    day = number(explicit.group("day"));
                } else if (explicit.group("isoYear") != null) {
                    year = number(explicit.group("isoYear"));
                    month = number(explicit.group("isoMonth"));
                    day = number(explicit.group("isoDay"));
                } else {
                    assumedYear = true;
                    year = today.getYear();
                    month = number(explicit.group("shortMonth"));
                    day = number(explicit.group("shortDay"));
                }
                dates.add(LocalDate.of(year, month, day));
            } catch (DateTimeException | IllegalArgumentException ex) {
                invalid = true;
            }
        }
        Matcher relative = RELATIVE_DATE.matcher(dateText);
        while (relative.find()) {
            try {
                String relativeWord = relative.group("relative");
                int offset;
                if (relativeWord == null) {
                    offset = number(relative.group("offset"));
                    if ("前".equals(relative.group("direction"))) offset = -offset;
                } else if ("大后天".equals(relativeWord)) offset = 3;
                else if ("后天".equals(relativeWord)) offset = 2;
                else if (relativeWord.startsWith("明")) offset = 1;
                else if (relativeWord.startsWith("昨")) offset = -1;
                else offset = 0;
                dates.add(today.plusDays(offset));
                if ("内".equals(relative.group("direction"))) {
                    result.add("“天内”按日历日结束计算，请确认是否要求精确到小时");
                }
            } catch (DateTimeException | IllegalArgumentException ex) {
                invalid = true;
            }
        }
        Matcher weekday = WEEK_DATE.matcher(dateText);
        while (weekday.find()) {
            String week = weekday.group("week");
            String day = weekday.group("weekday");
            int dayNum = "日".equals(day) || "天".equals(day) ? 7 : number(day);
            LocalDate date;
            if (week == null) {
                date = today.with(TemporalAdjusters.nextOrSame(DayOfWeek.of(dayNum)));
                result.add("未指明第几周，按今天起最近的对应星期解析");
            } else {
                int delta = "下下".equals(week) ? 2 : "下".equals(week) ? 1 : "上".equals(week) ? -1 : 0;
                date = today.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY)).plusWeeks(delta).plusDays(dayNum - 1L);
            }
            dates.add(date);
        }
        Set<LocalDate> distinctDates = new LinkedHashSet<>(dates);
        if (invalid) {
            result.add("原文含无效日期，截止时间待确认");
            return result;
        }
        if (distinctDates.size() > 1) {
            result.add("原文包含多个不同日期，无法确定哪个是截止时间，请拆分或手动确认");
            return result;
        }
        if (distinctDates.isEmpty()) {
            result.add("原文未给出明确日期，截止时间待确认");
            return result;
        }
        if (assumedYear) result.add("原文未写年份，暂按" + today.getYear() + "年解析，可修改");
        LocalDate date = distinctDates.iterator().next();
        Set<LocalTime> times = new LinkedHashSet<>();
        Matcher clock = CLOCK_TIME.matcher(dateText);
        boolean ambiguousClock = false;
        Matcher colonLike = COLON_LIKE_TIME.matcher(dateText);
        while (colonLike.find()) {
            if (!colonLike.group().matches("[0-9]{1,2}:[0-9]{2}(?::[0-9]{2})?")) ambiguousClock = true;
        }
        while (clock.find()) {
            // Ignore the “时” in numeric durations such as “两小时内”.
            if (clock.start() > 0 && dateText.charAt(clock.start() - 1) == '小') continue;
            String period = clock.group("period");
            String hr = clock.group("hour");
            boolean colonFormat = hr != null;
            int hour = number(colonFormat ? hr : clock.group("zhHour"));
            int minute = colonFormat ? number(clock.group("minute")) : clock.group("zhMinute") == null ? 0 : number(clock.group("zhMinute"));
            int second = clock.group("second") == null ? 0 : number(clock.group("second"));
            String fraction = clock.group("half");
            if (fraction != null) minute = "半".equals(fraction) ? 30 : "一刻".equals(fraction) ? 15 : 45;
            if (period == null && !colonFormat && hour >= 1 && hour <= 12) {
                ambiguousClock = true;
                continue;
            }
            if (period != null) {
                boolean pm = period.matches("中午|午后|下午|傍晚|晚上|晚间|夜里|今晚|明晚");
                if (pm) {
                    if (hour >= 1 && hour <= 11) hour += 12;
                    else if (hour == 0 || hour > 23 || (hour == 12 && period.matches("晚上|晚间|夜里|今晚|明晚"))) {
                        ambiguousClock = true;
                        continue;
                    }
                } else if (hour == 12 && "凌晨".equals(period)) hour = 0;
                else if (hour >= 12) {
                    ambiguousClock = true;
                    continue;
                }
            }
            try { times.add(LocalTime.of(hour, minute, second)); }
            catch (DateTimeException ex) { ambiguousClock = true; }
        }
        if (ambiguousClock || times.size() > 1) {
            result.add("时刻有歧义或无效（如未说明上午/下午、出现多个时刻），截止时间待确认");
            return result;
        }
        LocalTime time;
        if (times.isEmpty()) {
            time = LocalTime.of(23, 59);
            result.add("原文未给具体时刻，暂按当日23:59提醒，可修改");
        } else time = times.iterator().next();
        result.dueAt = date.atTime(time).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli();
        if (date.isBefore(today)) result.add("识别出的日期已过去，请核对原消息时间；未自动顺延");
        return result;
    }

    private static String title(String original) {
        String title = original.replaceFirst("^(?:【[^】]{1,20}】\\s*)?", "");
        title = CALENDAR_DATE.matcher(title).replaceAll(" ");
        title = CLOCK_TIME.matcher(title).replaceAll(" ");
        title = RELATIVE_DATE.matcher(title).replaceAll(" ");
        title = WEEK_DATE.matcher(title).replaceAll(" ");
        title = title.replaceFirst("^(?:通知|提醒|作业|任务|安排|事项|待办)\\s*[:：]\\s*", "");
        title = title.replaceAll("(?:请)?(?:大家|同学们|各位同学|各位|所有人)\\s*", "");
        title = title.replaceAll("(?:截止|截至|最迟|最晚|(?i:ddl|deadline))\\s*[:：]?\\s*(?=$|[,，])", " ");
        title = title.replaceAll("(?:在|于)\\s+(?:之前|以前|前)?", " ");
        title = title.replaceAll("\\s+(?:之前|以前|前)(?=$|[,，\\s])", " ");
        title = title.replaceAll("\\s+", " ").replaceAll("^[\\s:：,，、前]+|[\\s:：,，、]+$", "");
        title = title.replaceFirst("^请\\s*", "").trim();
        if (title.isEmpty()) title = original.trim();
        return title.length() <= 80 ? title : title.substring(0, 79) + "…";
    }

    private static int number(String s) {
        if (s == null || s.isEmpty()) throw new IllegalArgumentException("Missing number");
        if (s.matches("[0-9]+")) return Integer.parseInt(s);
        if ("两".equals(s)) return 2;
        int ten = s.indexOf('十');
        if (ten >= 0) {
            int tens = ten == 0 ? 1 : digit(s.charAt(0));
            return tens * 10 + (ten + 1 < s.length() ? digit(s.charAt(ten + 1)) : 0);
        }
        int value = 0;
        for (int i = 0; i < s.length(); i++) value = value * 10 + digit(s.charAt(i));
        return value;
    }

    private static int digit(char c) {
        if (c == '零' || c == '〇') return 0;
        if (c == '两') return 2;
        int index = "一二三四五六七八九".indexOf(c);
        if (index < 0) throw new IllegalArgumentException("Invalid Chinese digit");
        return index + 1;
    }

    private static final class Resolution {
        long dueAt;
        String notes = "";
        void add(String message) {
            if (!notes.contains(message)) notes = notes.isEmpty() ? message : notes + "；" + message;
        }
    }
}
