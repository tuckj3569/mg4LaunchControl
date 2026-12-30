package app.mg4dash.system

/**
 * A copy of a weakly held collection (WeakHashMap's keys, or a set made from one). Never Kotlin's toList() on these:
 * with one entry left it reads size, then calls next() without hasNext(), and the garbage collector emptying the
 * collection in between gave NoSuchElementException (seen in a driver's log, 1.9.3-beta6). A for loop holds the
 * entry it is about to give.
 */
internal fun <T> Iterable<T>.weakSnapshot(): List<T> {
    val out = ArrayList<T>()
    for (x in this) out.add(x)
    return out
}
