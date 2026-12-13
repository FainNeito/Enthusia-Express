package io.enthusia.express

import io.enthusia.express.infrastructure.hook.ToastUpdate
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test

class ToastUpdateTest {
    private val sampleHolder = "holder"

    class Modern(val reset: Boolean, val added: List<PositionedAdvancement>, val removed: Set<Any>,
                 val progress: Map<Any, Any>, val toast: Boolean) {
        data class PositionedAdvancement(val holder: String, val x: Float, val y: Float)
    }
    class Old(val reset: Boolean, val added: Collection<Any>, val removed: Set<Any>, val progress: Map<Any, Any>)
    class Previous(val reset: Boolean, val added: Collection<Any>, val removed: Set<Any>,
                   val progress: Map<Any, Any>, val toast: Boolean)

    @Test fun positionedToastAndCleanup() {
        val update = ToastUpdate(Modern::class.java, String::class.java)
        val show = update.create(listOf(sampleHolder), emptySet(), mapOf("mail" to "done"), true) as Modern
        assertEquals(Modern.PositionedAdvancement(sampleHolder, 0f, 0f), show.added.single())
        assertEquals("done", show.progress["mail"])
        assertTrue(show.toast)
        assertFalse(show.reset)
        val hide = update.create(emptyList(), setOf("mail"), emptyMap(), false) as Modern
        assertTrue(hide.added.isEmpty())
        assertFalse(hide.toast)
        assertEquals("mail", hide.removed.single())
    }

    @Test fun legacyPacketsReceiveOriginalHolders() {
        for (type in listOf(Old::class.java, Previous::class.java)) {
            val result = ToastUpdate(type, String::class.java).create(listOf(sampleHolder), emptySet(), emptyMap(), true)
            if (result is Old) assertEquals(sampleHolder, result.added.single())
            else {
                assertEquals(sampleHolder, (result as Previous).added.single())
                assertTrue(result.toast)
            }
        }
    }
}
