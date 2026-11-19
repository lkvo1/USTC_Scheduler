package cn.edu.ustc.scheduler.campus

import org.json.JSONObject
import org.jsoup.nodes.Document

data class BbGrade(val id: String, val title: String, val value: String?, val possible: String? = null, val status: String? = null)

internal object BbGrades {
    fun fromApi(columns: List<JSONObject>, mine: List<JSONObject>): List<BbGrade> {
        val grades = mine.associateBy { it.optString("columnId") }
        return columns.mapNotNull { column ->
            val id = column.optStringOrNull("id") ?: return@mapNotNull null
            val title = column.optStringOrNull("name") ?: return@mapNotNull null
            if (column.optJSONObject("availability")?.optString("available") == "No" ||
                column.optBoolean("hidden", false)) return@mapNotNull null
            val grade = grades[id]
            val display = grade?.optJSONObject("displayGrade")
            val published = grade != null && grade.optBoolean("posted", true) && !grade.optBoolean("exempt")
            val value = if (published) display?.optStringOrNull("text") ?: display?.optStringOrNull("score")
                ?: grade?.optStringOrNull("text") ?: grade?.optStringOrNull("score") else null
            val possible = (column.optJSONObject("score") ?: column.optJSONObject("grading"))?.optStringOrNull("possible")
            val status = if (grade?.optBoolean("exempt") == true) "免评" else if (value == null) "暂无已公布成绩" else null
            BbGrade(id, title, value, possible, status)
        }.distinctBy { it.id }
    }

    fun fromPage(doc: Document): List<BbGrade> {
        val rows = doc.select("#grades_wrapper .sortable_item_row, #grades_wrapper .row, #myGrades .sortable_item_row, .gradebookTable .sortable_item_row, tr.gradeRow, .sortable_item_row")
        val grades = rows.mapIndexedNotNull { index, row ->
            val subject = row.selectFirst(".cell.gradable, .itemName, .gradeItemName, th[scope=row]") ?: return@mapIndexedNotNull null
            val title = subject.selectFirst("a, .itemTitle, h3, h4")?.text() ?: subject.ownText().ifBlank { subject.text() }
            if (title.isBlank()) return@mapIndexedNotNull null
            val result = row.selectFirst(".cell.grade, .gradeCell, .grade")
            val value = result?.select(".grade, .gradeValue, .score")?.firstOrNull { it !== result }?.text()?.ifBlank { null }
                ?: result?.ownText()?.trim()?.ifBlank { null }
            val outOf = result?.selectFirst(".pointsPossible, .outof, .possiblePoints")?.text()?.trim()?.trimStart('/')?.trim()
            BbGrade(row.id().ifBlank { "row-$index" }, title, value?.takeUnless { it == "-" || it == "–" }, outOf,
                result?.selectFirst("[alt]")?.attr("alt")?.takeIf(String::isNotBlank))
        }
        if (grades.isEmpty() && doc.selectFirst("#grades_wrapper, #myGrades, .noItems, #noItems") == null)
            throw CampusException("无法读取本课程的个人成绩，请刷新或检查校园登录。")
        return grades
    }
}
