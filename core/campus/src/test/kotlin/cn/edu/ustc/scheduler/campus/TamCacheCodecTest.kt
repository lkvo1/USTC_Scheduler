package cn.edu.ustc.scheduler.campus

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class TamCacheCodecTest {
    @Test fun withdrawnStateSurvivesCacheRoundTripAlongsideOrdinaryAndCompletedWork() {
        val snapshot = TamSnapshot(workItems = listOf(
            TamWorkItem("tam:weekly:1", "已撤回周报", detail = "已撤回，待重新提交", resubmissionRequired = true),
            TamWorkItem("tam:weekly:2", "未提交周报"),
            TamWorkItem("tam:weekly:3", "已提交周报", done = true),
        ))
        val decoded = TamCacheCodec.decode(TamCacheCodec.encode(snapshot))
        assertEquals(snapshot, decoded)
        assertTrue(decoded.workItems[0].resubmissionRequired)
        assertFalse(decoded.workItems[0].done)
        assertFalse(decoded.workItems[1].resubmissionRequired)
        assertFalse(decoded.workItems[2].resubmissionRequired)
    }

    @Test fun oldCacheDefaultsToNoKnownWithdrawalEvenWhenItsTextMentionsWithdrawal() {
        val old = JSONObject("""{"courses":[],"workItems":[
            {"id":"tam:weekly:1","title":"助教周汇报","detail":"已撤回，待重新提交","done":false},
            {"id":"tam:weekly:2","title":"助教周汇报","done":true}
        ]}""")
        val decoded = TamCacheCodec.decode(old)
        assertFalse(decoded.workItems[0].resubmissionRequired)
        assertFalse(decoded.workItems[1].resubmissionRequired)
        assertFalse(decoded.workItems[0].done)
        assertTrue(decoded.workItems[1].done)
    }
}
