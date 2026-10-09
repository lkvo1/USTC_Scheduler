package cn.edu.ustc.scheduler;

public final class ChatAnalyzerTest {
    private static int assertions;
    private static void expect(boolean value, String description) {
        assertions++;
        if (!value) throw new AssertionError(description);
    }
    public static void main(String[] args) {
        expect(ChatAnalyzer.inspect(null).empty, "null input needs context rather than a guess");
        expect(ChatAnalyzer.inspect("  ").reply.isEmpty(), "empty input must not fabricate a reply");
        expect(ChatAnalyzer.analyze("你好").contains("非 AI，未上传"), "offline status must be explicit");
        expect(ChatAnalyzer.inspect("请马上提交实验报告，今天截止").urgency.equals("较高"), "urgent request is highlighted");
        expect(!ChatAnalyzer.inspect("不着急，有空再帮我看一下").urgency.equals("较高"), "no-rush phrase avoids urgent false positive");
        expect(!ChatAnalyzer.inspect("不用马上完成").urgency.equals("较高"), "negated urgent word is excluded");
        expect(ChatAnalyzer.inspect("旧消息：不着急。新消息：情况有变化，请马上处理。").urgency.equals("较高"), "an earlier no-rush phrase must not suppress a later urgent request");
        expect(ChatAnalyzer.inspect("周五截止，请提交材料").urgency.equals("需核对时限"), "deadline alone does not assert current urgency");
        expect(ChatAnalyzer.inspect("我们开会讨论一下分工").possibleIntent.contains("可能"), "collaboration is a possibility, not mind-reading");
        expect(ChatAnalyzer.inspect("你怎么还没给我，到底什么时候交").action.contains("事实"), "pressure suggests fact clarification");
        expect(ChatAnalyzer.inspect("发我验证码，再转账给这个账户").sensitive, "sensitive information triggers verification");
        expect(!ChatAnalyzer.inspect("收到谢谢").sensitive, "ordinary conversation is not labeled sensitive");
        expect(ChatAnalyzer.analyze("收到谢谢").contains("这不代表没有风险"), "no keyword match cannot imply safety");
        expect(!ChatAnalyzer.inspect("请尽快帮忙").reply.contains("马上完成"), "reply avoids an unsupported commitment");
        System.out.println("ChatAnalyzer: " + assertions + " checks passed");
    }
}
