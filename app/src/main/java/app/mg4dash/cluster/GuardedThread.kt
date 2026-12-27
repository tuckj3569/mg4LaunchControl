/*
 * MG4Dash — a thread of its own for what must never take the app down.
 * SPDX-License-Identifier: GPL-3.0-or-later
 */
package app.mg4dash.cluster

import android.os.HandlerThread
import android.os.Looper

/**
 * A looper thread that outlives whatever is thrown in it, Android's own code included: [failed] is told, on this thread, and it goes on
 * with the next message. On the main thread, or a plain thread, the same error ends the whole app.
 */
internal class GuardedThread(name: String, private val failed: (Throwable) -> Unit) : HandlerThread(name) {
    override fun onLooperPrepared() {
        while (true) {
            // Returns only once the thread is told to quit
            try { Looper.loop(); return } catch (e: Throwable) { try { failed(e) } catch (_: Throwable) {} }
        }
    }
}
