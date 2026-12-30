package app.mg4dash

import app.mg4dash.system.weakSnapshot
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

/** A weak collection emptied by the garbage collector between its size and its first entry (crash of 1.9.3-beta6). */
class WeakSnapshotTest {
    /** Says one entry, has none left: what toList() met. */
    private val emptied = object : AbstractSet<String>() {
        override val size = 1
        override fun iterator() = emptyList<String>().iterator()
    }

    @Test fun emptiedInBetween() {
        assertThrows(NoSuchElementException::class.java) { emptied.toList() }
        assertEquals(emptyList<String>(), emptied.weakSnapshot())
    }

    @Test fun everythingCopied() = assertEquals(listOf("a", "b"), linkedSetOf("a", "b").weakSnapshot())
}
