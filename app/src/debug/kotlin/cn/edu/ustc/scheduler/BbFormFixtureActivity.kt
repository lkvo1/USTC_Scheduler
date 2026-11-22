package cn.edu.ustc.scheduler

import cn.edu.ustc.scheduler.feature.campus.BbSubmissionActivity

/** Debug-only form served by the local device test. No campus credentials or accounts are used. */
class BbFormFixtureActivity : BbSubmissionActivity() {
    override suspend fun form(): Pair<String, List<String>> =
        "http://127.0.0.1:18769/webapps/assignment/uploadAssignment" to emptyList()
}
