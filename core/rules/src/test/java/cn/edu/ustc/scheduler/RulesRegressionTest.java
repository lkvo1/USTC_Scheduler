package cn.edu.ustc.scheduler;

import org.junit.Test;

/**
 * Runs the original self-contained suite under Gradle. It throws AssertionError on the first
 * failure and keeps working as a plain main() for scripts/test-core.sh.
 */
public class RulesRegressionTest {
    @Test public void ruleParserAndDailyPlanner() { CoreTest.main(new String[0]); }
}
