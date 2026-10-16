package cn.edu.ustc.scheduler.feature.wellbeing

enum class ContactKind { PHONE, EMAIL, WEB }

/** [value] is what is shown and dialed or opened; [target] overrides it for web addresses. */
data class HelpContact(val title: String, val value: String, val detail: String, val kind: ContactKind, val target: String = value)

/**
 * People who can listen, shown on the 找人聊聊 page. Checked against the counseling center's
 * site and the 12356 announcement on 2026-10-16; check again before every release
 * (docs/modules/wellbeing.md, 测试和验收).
 */
object HelpResources {
    const val CHECKED = "2026 年 10 月"

    val campus = listOf(
        HelpContact("科大心理中心 · 校本部", "0551-63606003", "预约面谈。中校区学生公寓 1 号楼西副楼三层", ContactKind.PHONE),
        HelpContact("科大心理中心 · 高新园区", "0551-63600021", "预约面谈。高新园区师生活动中心三层", ContactKind.PHONE),
        HelpContact("心理中心邮箱", "psy@ustc.edu.cn", "把想聊的事写下来发过去", ContactKind.EMAIL),
        HelpContact("微笑在线", "smile.ustc.edu.cn", "心理中心的网站，可以在线留言", ContactKind.WEB, "http://smile.ustc.edu.cn"),
    )

    val national = listOf(
        HelpContact("全国心理援助热线", "12356", "免费的心理咨询、疏导和危机干预", ContactKind.PHONE),
    )

    val emergency = listOf(
        HelpContact("报警", "110", "", ContactKind.PHONE),
        HelpContact("急救", "120", "", ContactKind.PHONE),
    )
}
