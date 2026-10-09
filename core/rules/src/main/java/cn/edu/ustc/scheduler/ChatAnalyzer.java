package cn.edu.ustc.scheduler;

import java.util.Locale;
import java.util.regex.Pattern;

/** Small, offline text heuristics. These suggestions are not an AI or a judgment of intent. */
public final class ChatAnalyzer {
    private ChatAnalyzer() { }

    private static final Pattern URGENT = Pattern.compile("紧急|尽快|马上|立刻|速回|急需|催办|来不及|逾期|urgent|asap", Pattern.CASE_INSENSITIVE);
    private static final Pattern DEADLINE = Pattern.compile("截止|ddl|deadline|最晚|今天.{0,8}(交|完成|发|提交)|今晚.{0,8}(交|完成|发|提交)|[0-2]?\\d[:：][0-5]\\d.{0,4}(前|截止)", Pattern.CASE_INSENSITIVE);
    private static final Pattern COOPERATE = Pattern.compile("协作|合作|分工|对接|开会|会议|讨论|安排|帮忙|麻烦|请.{0,8}(确认|处理|完成|提供|准备)");
    private static final Pattern TENSION = Pattern.compile("怎么还|为什么还|说了几次|到底|一直没|不负责|失望|生气|不满意|投诉|责怪");
    private static final Pattern INFORMATION = Pattern.compile("通知|提醒|更新|告知|注意|公告|温馨提示");
    private static final Pattern SENSITIVE = Pattern.compile("验证码|密码|转账|汇款|银行卡|身份证|付款|收款码|借钱");
    private static final Pattern NO_RUSH = Pattern.compile("不着急|不用急|别着急|无需着急|不急|不是紧急|不紧急|(?:无需|不用|不必)(?:马上|尽快)|有空再|有时间再|no rush", Pattern.CASE_INSENSITIVE);

    public static String analyze(String text) {
        return inspect(text).formatted();
    }

    public static Result inspect(String raw) {
        String text = raw == null ? "" : raw.trim();
        if (text.isEmpty()) {
            return new Result("未知", "当前没有可分析的可见文字。", "先打开具体聊天；也可在应用中粘贴你希望分析的文本。", "", false, true);
        }
        String normalized = text.toLowerCase(Locale.ROOT);
        boolean deadline = DEADLINE.matcher(normalized).find();
        boolean urgent = URGENT.matcher(NO_RUSH.matcher(normalized).replaceAll("")).find();
        boolean tension = TENSION.matcher(normalized).find();
        boolean sensitive = SENSITIVE.matcher(normalized).find();
        boolean cooperate = COOPERATE.matcher(normalized).find();

        String urgency = urgent ? "较高" : deadline ? "需核对时限" : "未识别明确催办";
        String intent;
        String action;
        String reply;
        if (urgent || deadline) {
            intent = "可能在确认进度或要求按时完成；具体责任和时限仍需结合上下文确认。";
            action = "先确认对方需要的结果、准确截止时间和自己的可完成范围，再给出实际能兑现的时间；不确定的任务先追问。";
            reply = "收到，我先确认一下：这件事最晚需要什么时候完成，优先要交付哪一部分？我核对当前进度后给你明确反馈。";
        } else if (cooperate) {
            intent = "可能在发起协作、分配任务或寻求帮助；是否由你负责还需确认。";
            action = "核对目标、分工、交付形式与时间；先回应已理解的部分，再澄清缺失信息。";
            reply = "收到。我们先确认一下目标、各自负责的部分和期望时间，我再核对能配合的安排。";
        } else if (tension) {
            intent = "措辞可能表达了不满或压力，也可能是上下文不完整；无法据此判断对方真实意图。";
            action = "先回应可核实的事实与对方关注点，避免替对方推断动机；稍作停顿后再说明下一步。";
            reply = "我看到你对这件事有顾虑。我们先把当前情况和最需要解决的问题对齐，我再说明接下来的处理安排。";
        } else if (INFORMATION.matcher(normalized).find()) {
            intent = "可能在传达信息或提醒事项；是否需要你行动仍要看完整通知。";
            action = "检查是否存在与你有关的对象、动作和时间；信息不足时向发通知的人确认。";
            reply = "收到，我会核对相关安排；如果需要我单独完成某项内容，请再明确一下。";
        } else {
            intent = "信息不足，可能是一般交流或上下文的一部分，暂不能判断具体意图。";
            action = "先阅读前后文，确认对方希望得到信息、行动还是情绪回应；可用一个简短问题澄清。";
            reply = "我看到了。你希望我先确认哪一部分，或者需要我做什么？";
        }
        if (tension && (urgent || deadline || cooperate)) {
            action += " 当前也有可能带压力的措辞，建议先对齐事实再回复。";
        }
        if (sensitive) {
            action += " 文本涉及资金或敏感资料，先通过已知联系方式核实，不在回复中提供验证码、密码等。";
        }
        return new Result(urgency, intent, action, reply, sensitive, false);
    }

    public static final class Result {
        public final String urgency;
        public final String possibleIntent;
        public final String action;
        public final String reply;
        public final boolean sensitive;
        public final boolean empty;

        Result(String urgency, String possibleIntent, String action, String reply, boolean sensitive, boolean empty) {
            this.urgency = urgency;
            this.possibleIntent = possibleIntent;
            this.action = action;
            this.reply = reply;
            this.sensitive = sensitive;
            this.empty = empty;
        }

        public String badge() {
            return sensitive ? "规则 · 请核实" : "规则 · " + urgency;
        }

        public String formatted() {
            return "本地规则参考（非 AI，未上传）\n仅根据可见文字匹配关键词，不能判断他人真实意图。\n\n"
                    + "紧急程度：" + urgency + "\n"
                    + "风险提示：" + (sensitive ? "涉及资金或敏感资料，需要核实。" : "未命中本地敏感关键词；这不代表没有风险。") + "\n\n"
                    + "可能意图\n" + possibleIntent + "\n\n"
                    + "建议行动\n" + action + "\n\n"
                    + "回复参考（请按实际情况修改）\n" + (reply.isEmpty() ? "暂无，需补充上下文。" : reply);
        }
    }
}
