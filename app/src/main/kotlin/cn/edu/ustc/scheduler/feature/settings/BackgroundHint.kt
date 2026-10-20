package cn.edu.ustc.scheduler.feature.settings

/** Phone makers whose systems stop apps in the background unless the user allows them. */
enum class PhoneFamily { HUAWEI, HONOR, XIAOMI, OPPO, VIVO, SAMSUNG }

/**
 * The 后台运行 section's footnote: why background running matters and, on phones whose makers add
 * their own switches, where to find them. Menu paths move between system versions, so each hint
 * names what to type into the system settings' search box (as the makers' own help pages do)
 * instead of a path. Sources and which names are confirmed: docs/modules/notification-listener.md.
 */
object BackgroundHint {
    const val WHY = "不打开蜗壳日程时，同步 BB 和邮箱、重新连上通知读取，都要靠它在后台运行；系统限制后台时，这些和提醒都可能推迟。"
    const val LOCK = "清理后台前，可以先在多任务界面把蜗壳日程锁住。"

    /** From Build.MANUFACTURER and Build.BRAND; null for stock Android and makers not listed. */
    fun family(manufacturer: String, brand: String): PhoneFamily? {
        val maker = manufacturer.trim().lowercase()
        val label = brand.trim().lowercase()
        return when {
            // Older Honor phones report Huawei as maker; their EMUI has the same 启动管理.
            label == "honor" || maker == "honor" -> PhoneFamily.HONOR
            maker == "huawei" -> PhoneFamily.HUAWEI
            maker == "xiaomi" || label in setOf("xiaomi", "redmi", "poco") -> PhoneFamily.XIAOMI
            maker in setOf("oppo", "oneplus", "realme") -> PhoneFamily.OPPO
            maker == "vivo" || label == "iqoo" -> PhoneFamily.VIVO
            maker == "samsung" -> PhoneFamily.SAMSUNG
            else -> null
        }
    }

    /** Where this maker keeps the switches; quoted names are what the user types into settings search. */
    fun steps(family: PhoneFamily): String = when (family) {
        PhoneFamily.HUAWEI -> "在系统设置里搜索“应用启动管理”，关掉蜗壳日程的“自动管理”，在弹出的框里打开允许自启动、允许关联启动和允许后台活动。"
        PhoneFamily.HONOR -> "在系统设置里搜索“启动管理”，关掉蜗壳日程的“自动管理”，打开允许自启动、允许关联启动和允许后台活动。"
        PhoneFamily.XIAOMI -> "在系统设置里搜索“自启动”，允许蜗壳日程自启动；再到“省电与电池”的应用智能省电里，把蜗壳日程设为“无限制”。"
        PhoneFamily.OPPO -> "在系统设置里搜索“应用耗电管理”，找到蜗壳日程，允许它在后台运行和自启动。"
        PhoneFamily.VIVO -> "在系统设置里搜索“后台耗电管理”（有的版本叫“后台高耗电”），允许蜗壳日程在后台运行；再搜索“自启动”，打开它的开关。"
        PhoneFamily.SAMSUNG -> "在系统设置里搜索“后台使用限制”，把蜗壳日程加入“永不休眠的应用”。"
    }

    fun footer(family: PhoneFamily?): String = WHY + (family?.let { steps(it) + LOCK } ?: "")
}
