package cn.edu.ustc.scheduler;

import org.junit.Test;

/**
 * Runs the original self-contained suites under Gradle. Each suite throws AssertionError on
 * the first failure and keeps working as a plain main() for scripts/test-core.sh and test-chat.sh.
 */
public class RulesRegressionTest {
    @Test public void ruleParserAndDailyPlanner() { CoreTest.main(new String[0]); }
    @Test public void chatAnalyzer() { ChatAnalyzerTest.main(new String[0]); }
    @Test public void liveCloudThrottle() { LiveCloudThrottleTest.main(new String[0]); }
}
