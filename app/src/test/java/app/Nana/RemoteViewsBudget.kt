package app.Nana

import android.graphics.Bitmap
import android.widget.RemoteViews

/**
 * Bitmap bytes a RemoteViews will actually send: the contents of its BitmapCache (shared by all size variants).
 * Falls back to every reachable bitmap if the cache field isn't found (then it may over-count shared copies).
 */
object RemoteViewsBudget {
    fun bitmapBytes(rv: RemoteViews): Long {
        val cache = field(rv, "mBitmapCache")
        val list = cache?.let { field(it, "mBitmaps") } as? List<*>
        if (list != null) return list.filterIsInstance<Bitmap>().distinctBy { System.identityHashCode(it) }.sumOf { it.allocationByteCount.toLong() }
        val seen = java.util.IdentityHashMap<Bitmap, Boolean>(); collect(rv, seen, HashSet())
        return seen.keys.sumOf { it.allocationByteCount.toLong() }
    }

    private fun field(o: Any, name: String): Any? {
        var c: Class<*>? = o.javaClass
        while (c != null) { runCatching { return c!!.getDeclaredField(name).apply { isAccessible = true }.get(o) }; c = c.superclass }
        return null
    }

    private fun collect(o: Any?, seen: java.util.IdentityHashMap<Bitmap, Boolean>, visited: MutableSet<Int>) {
        if (o == null) return
        val id = System.identityHashCode(o); if (!visited.add(id)) return
        when (o) {
            is Bitmap -> { seen[o] = true; return }
            is Collection<*> -> { o.forEach { collect(it, seen, visited) }; return }
            is Map<*, *> -> { o.values.forEach { collect(it, seen, visited) }; return }
            is Array<*> -> { o.forEach { collect(it, seen, visited) }; return }
        }
        if (!o.javaClass.name.startsWith("android.widget.RemoteViews")) return
        var c: Class<*>? = o.javaClass
        while (c != null && c != Any::class.java) {
            for (f in c.declaredFields) {
                if (java.lang.reflect.Modifier.isStatic(f.modifiers) || f.type.isPrimitive) continue
                runCatching { f.isAccessible = true; collect(f.get(o), seen, visited) }
            }
            c = c.superclass
        }
    }
}
