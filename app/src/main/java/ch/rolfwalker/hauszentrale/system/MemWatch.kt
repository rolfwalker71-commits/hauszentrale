package ch.rolfwalker.hauszentrale.system

import android.os.Debug
import android.util.Log

/**
 * Memory watchdog: when Java plus native heap passes 150 MB, logs (tag HzMem) the stacks of the busy worker
 * threads, so a runaway loader can be found with `adb logcat -s HzMem`. At most a few dumps per process.
 */
object MemWatch {
    @Volatile private var started = false

    fun start() {
        if (started) return
        started = true
        Thread({
            var dumps = 0
            var last = 0L
            while (dumps < 6) {
                runCatching { Thread.sleep(2000) }
                val rt = Runtime.getRuntime()
                val java = (rt.totalMemory() - rt.freeMemory()) / 1_048_576
                val native = Debug.getNativeHeapAllocatedSize() / 1_048_576
                val total = java + native
                if (total > 150 && total > last + 60) {
                    last = total; dumps++
                    Log.w("HzMem", "heap java=${java} MB native=${native} MB")
                    Thread.getAllStackTraces().forEach { (t, st) ->
                        if (t.state == Thread.State.RUNNABLE && t.name.startsWith("DefaultDispatcher") && st.isNotEmpty()) {
                            Log.w("HzMem", "${t.name}:")
                            st.take(30).forEach { Log.w("HzMem", "    at ${it.className}.${it.methodName}(${it.fileName}:${it.lineNumber})") }
                        }
                    }
                }
            }
        }, "HzMemWatch").apply { isDaemon = true; priority = Thread.MAX_PRIORITY }.start()
    }
}
