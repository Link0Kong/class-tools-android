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
                "主句 $index", "large")
        }
        val card = HomeCardChannel("a".repeat(64), "b".repeat(64), 60, 24,
            HomeCardSections(true, true, true, true, true), items + items.first().copy(group = "DUPLICATE"))
        val history = mutableMapOf<String, Long>()
        var last: HomeCardItem? = null
        repeat(18) { index ->
            val now = 1_000_000L + index * 1000
            val picked = requireNotNull(card.pick(true, history, now, last?.id, index))
            assertEquals(null, history.put(picked.id, now))
            last = picked
        }
        val next = requireNotNull(card.pick(true, history, 2_000_000, last?.id, 20))
        assertNotEquals(last?.id, next.id)
    }
    @Test fun only_explicit_English_setting_can_filter_a_generated_item() {
        val english = HomeCardItem("card-0123456789abcdef01234567", "ENGLISH_SENTENCE", 1, "A rainy morning.", "large")
        val card = HomeCardChannel("a".repeat(64), "b".repeat(64), 60, 24,
            HomeCardSections(true, true, true, true, true), listOf(english), source = "server-batch-v2")
        assertEquals(english, card.pick(true, emptyMap(), 1_000_000, null, 0))
        assertEquals(null, card.pick(false, emptyMap(), 1_000_000, null, 0))
        val quote = english.copy(group = "ENGLISH_QUOTE")
        assertEquals(null, card.copy(items = listOf(quote)).pick(false, emptyMap(), 1_000_000, null, 0))
    }
}
