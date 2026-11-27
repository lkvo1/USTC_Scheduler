package cn.edu.ustc.scheduler.desktop

import cn.edu.ustc.scheduler.campus.*
import cn.edu.ustc.scheduler.mail.*
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class SourcesTest {
    @get:Rule val files = TemporaryFolder()

    @Test
    fun baselineAndMailCursorSurviveRestartAndCatchUpOnlyOnce() {
        val dir = files.newFolder().toPath()
        val pass = Secrets(dir) { null }
        val address = "https://staff.ustc.edu.cn/fixture.html"
        var paragraphs = listOf(PageLine("明天下午三点提交旧报告"))
        var fetches = 0
        var mailReads = 0
        fun service(db: Store) =
            Sources(
                db,
                pass,
                fetchPage = { _, _ ->
                    fetches++
                    PageCopy(paragraphs, PageValidators(address, "etag", ""))
                },
                fetchMail = { _, cursor, now ->
                    mailReads++
                    assertEquals(0, cursor.lastUid)
                    MailFetch(
                        listOf(
                            MailMessage(
                                1,
                                "receipt",
                                "Blackboard",
                                "bb@ustc.edu.cn",
                                "Submission Receipt",
                                now,
                                "Confirmation Number: FAKE0001",
                            ),
                            MailMessage(
                                2,
                                "assignment",
                                "自动测试",
                                "test@ustc.edu.cn",
                                "明天下午三点提交合成作业",
                                now,
                                "",
                            ),
                        ),
                        MailCursor(10, 2),
                        2,
                    )
                },
            )
        Store(dir).use { db ->
            val svc = service(db)
            svc.add(obj("type" to "page", "address" to address, "frequency" to 30))
            svc.tick()
            assertTrue(db.list("events").isEmpty())
            svc.add(
                obj(
                    "type" to "mail",
                    "address" to "test@ustc.edu.cn",
                    "password" to "fixture",
                    "frequency" to 60,
                )
            )
            svc.tick()
            assertEquals(1, db.list("events").size)
            assertTrue(
                db.list("sources")
                    .first { it.getString("type") == "mail" }
                    .getString("status")
                    .contains("已过滤 1 封")
            )
        }
        paragraphs = paragraphs + PageLine("后天上午十点提交历史实验报告")
        Store(dir).use { db ->
            val source = db.list("sources").first { it.getString("type") == "page" }
            db.put("sources", source.getString("id"), source.put("next", 0))
            val svc = service(db)
            svc.tick()
            svc.tick()
            assertEquals(2, db.list("events").size)
            assertEquals(2, fetches)
            assertEquals(1, mailReads)
            val backup = db.backup()
            assertFalse(backup.toString().contains("专用密码"))
            db.restore(backup)
            svc.check(source.getString("id"))
            assertEquals(2, db.list("events").size)
        }
    }
}
