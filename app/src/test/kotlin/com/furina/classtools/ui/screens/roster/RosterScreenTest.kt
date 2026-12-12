package com.furina.classtools.ui.screens.roster

import org.junit.Assert.assertEquals
import org.junit.Test

class RosterScreenTest {
    @Test
    fun `团员人数仅在成功加载空名单后显示零`() {
        assertEquals("…", leagueCountText(0, loading = true, failed = false))
        assertEquals("—", leagueCountText(0, loading = false, failed = true))
        assertEquals("0", leagueCountText(0, loading = false, failed = false))
        assertEquals("3", leagueCountText(3, loading = false, failed = false))
        assertEquals("3", leagueCountText(3, loading = true, failed = false))
        assertEquals("3", leagueCountText(3, loading = false, failed = true))
    }
}
