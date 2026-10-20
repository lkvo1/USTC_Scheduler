package cn.edu.ustc.scheduler.feature.settings

import org.junit.Assert.*
import org.junit.Test

class BackgroundHintTest {
    @Test fun recognizesMakersByManufacturerAndBrand() {
        assertEquals(PhoneFamily.HUAWEI, BackgroundHint.family("HUAWEI", "HUAWEI"))
        assertEquals(PhoneFamily.HONOR, BackgroundHint.family("HONOR", "HONOR"))
        // Honor phones from before the split still report Huawei as the maker.
        assertEquals(PhoneFamily.HONOR, BackgroundHint.family("HUAWEI", "HONOR"))
        assertEquals(PhoneFamily.XIAOMI, BackgroundHint.family("Xiaomi", "Redmi"))
        assertEquals(PhoneFamily.XIAOMI, BackgroundHint.family("Xiaomi", "POCO"))
        assertEquals(PhoneFamily.XIAOMI, BackgroundHint.family("Xiaomi", "Xiaomi"))
        assertEquals(PhoneFamily.OPPO, BackgroundHint.family("OPPO", "OPPO"))
        assertEquals(PhoneFamily.OPPO, BackgroundHint.family("OnePlus", "OnePlus"))
        assertEquals(PhoneFamily.OPPO, BackgroundHint.family("realme", "realme"))
        assertEquals(PhoneFamily.VIVO, BackgroundHint.family("vivo", "iQOO"))
        assertEquals(PhoneFamily.VIVO, BackgroundHint.family("vivo", "vivo"))
        assertEquals(PhoneFamily.SAMSUNG, BackgroundHint.family("samsung", "samsung"))
        assertEquals(PhoneFamily.XIAOMI, BackgroundHint.family(" xiaomi ", ""))
    }

    @Test fun stockAndUnknownPhonesGetNoMakerSteps() {
        assertNull(BackgroundHint.family("Google", "google"))
        assertNull(BackgroundHint.family("unknown", "Android"))
        assertNull(BackgroundHint.family("", ""))
        assertEquals(BackgroundHint.WHY, BackgroundHint.footer(null))
    }

    @Test fun everyMakerHintNamesASettingsSearchTermAndTheApp() {
        for (family in PhoneFamily.entries) {
            val steps = BackgroundHint.steps(family)
            assertTrue(family.name, steps.startsWith("在系统设置里搜索“"))
            assertTrue(family.name, "蜗壳日程" in steps)
            assertFalse(family.name, steps.contains('!') || steps.contains('！'))
            val footer = BackgroundHint.footer(family)
            assertTrue(footer.startsWith(BackgroundHint.WHY) && footer.endsWith(BackgroundHint.LOCK) && steps in footer)
        }
    }
}
