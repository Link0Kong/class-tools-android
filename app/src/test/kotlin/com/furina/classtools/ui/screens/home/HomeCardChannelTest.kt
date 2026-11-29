package com.furina.classtools.ui.screens.home

import com.furina.classtools.features.home.HomeCardChannel
import com.furina.classtools.features.home.HomeCardItem
import com.furina.classtools.features.home.HomeCardSections
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test

class HomeCardChannelTest {
    @Test fun refreshMixesArbitraryGroupsAndExhaustsDistinctTextBeforeRepeating() {
        val items = (1..18).map { index ->
            HomeCardItem("card-" + index.toString(16).padStart(24, '0'), "CUSTOM_${index % 3}", 1,
                "主句 $index", emptyList(), emptyList(), 0, "tone:GENTLE", "large")
        }
        val card = HomeCardChannel("a".repeat(64), "b".repeat(64), 60, 24, 3, 1,
            HomeCardSections(true, true, true, true, true), items + items.first().copy(group = "DUPLICATE"))
        val history = mutableMapOf<String, Long>()
        var last: HomeCardItem? = null
        repeat(18) { index ->
            val now = 1_000_000L + index * 1000
            val picked = requireNotNull(card.pick(emptySet(), history, now, last?.id, index))
            assertEquals(null, history.put(picked.id, now))
            if (index < 10) assertNotEquals(last?.group, picked.group)
            last = picked
        }
        val next = requireNotNull(card.pick(emptySet(), history, 2_000_000, last?.id, 20))
        assertNotEquals(last?.id, next.id)
    }
}
