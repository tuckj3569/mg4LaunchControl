package app.mg4dash

import android.view.View
import android.widget.ImageView
import android.widget.TextView
import app.mg4dash.SimpleHomeBench.all
import app.mg4dash.SimpleHomeBench.at
import app.mg4dash.SimpleHomeBench.shown
import app.mg4dash.shortcuts.Shortcuts
import app.mg4dash.system.AppLanguage
import app.mg4dash.system.Radios
import app.mg4dash.ui.ShortcutTiles
import app.mg4dash.ui.ShortcutTiles.Tile
import app.mg4dash.ui.ShortcutsPanel
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowDialog

/** The shortcuts menu's tiles among the Simple home's three shortcuts (#243): kept, chosen, their state, their touch. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [28], qualifiers = "en-w1920dp-h720dp-land-mdpi")
class SimpleTilesTest {
    private val bench = SimpleHomeBench
    private val prefs get() = bench.prefs
    private val opened = ArrayList<MainActivity>()
    private var carBefore = bench.car.value

    @Before fun fresh() { bench.reset(); carBefore = bench.car.value }
    @After fun clean() {
        ShortcutsPanel.close(now = true)
        ShadowDialog.getLatestDialog()?.dismiss(); ShadowDialog.reset()
        opened.forEach { it.finish() }
        Radios.testState = null; Radios.testLinks = null
        bench.car.value = carBefore
        app.mg4dash.ui.ShortcutTiles.forgetHolds()
    }

    private fun open(vararg ids: String, edit: android.content.SharedPreferences.Editor.() -> Unit = {}) =
        bench.open { ids.forEachIndexed { n, id -> putString("sc_${100 + n}", "menu|$id") }; edit() }.also { opened += it }
    private fun cells(a: MainActivity) = shown(a.window.decorView).filter { it.isLongClickable && at(it).top == 612 && at(it).height() == 96 && at(it).left >= 1321 }.sortedBy { at(it).left }
    private fun word(v: View) = all(v).filterIsInstance<TextView>().single().text.toString()
    private fun icon(v: View) = all(v).filterIsInstance<ImageView>().single()
    private fun waitFor(what: String, cond: () -> Boolean) {
        val until = System.currentTimeMillis() + 5_000
        while (!cond() && System.currentTimeMillis() < until) { bench.idle(1); Thread.sleep(10) }
        assertTrue(what, cond())
    }
    private fun text(a: MainActivity, id: Int) = shown(a.window.decorView).filterIsInstance<TextView>().firstOrNull { it.text.toString() == a.getString(id) }

    @Test fun keptByItsId() {
        open()
        for (t in Tile.values()) { Shortcuts.set(prefs, 100, Shortcuts.Slot.Menu(t)); assertEquals(Shortcuts.Slot.Menu(t), Shortcuts.get(prefs, 100)) }
        prefs.raw.edit().putString("sc_100", "menu|unknown").commit()
        assertEquals("a newer version's tile", Shortcuts.Slot.Empty, Shortcuts.get(prefs, 100))
    }

}
