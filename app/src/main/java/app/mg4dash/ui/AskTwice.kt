package app.mg4dash.ui

import android.os.Handler
import android.os.Looper

/**
 * A button that asks before it unlocks or opens something: the first touch shows the question, a second one within
 * [ASK_MS] acts. Its own timer, not the view's: a view that is not on the page never runs what is posted to it.
 */
internal class AskTwice(private val changed: () -> Unit) {
    private val main = Handler(Looper.getMainLooper())
    private val forget = Runnable { drop() }
    var asked = false
        private set

    /** Touched: [act] at once, or only after the question when [ask]. */
    fun tap(ask: Boolean, act: () -> Unit) {
        if (ask && !asked) { asked = true; main.postDelayed(forget, ASK_MS); changed(); return }
        drop(); act()
    }

    /** The question goes: left alone, answered, or the car has changed meanwhile. */
    fun drop() {
        main.removeCallbacks(forget)
        if (asked) { asked = false; changed() }
    }

    private companion object { const val ASK_MS = 3_000L }
}
