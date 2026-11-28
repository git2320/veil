package app.veil.download

import java.util.ArrayDeque
import java.util.concurrent.atomic.AtomicLong

/** One clock and byte counter for the whole task, including all requests and idle time. */
class TransferRate {
    private val bytes = AtomicLong()
    private val samples = ArrayDeque<Pair<Long, Long>>()
    @Synchronized fun reset(nowMs: Long) { bytes.set(0); samples.clear(); samples.add(nowMs to 0L) }
    fun add(count: Int) { bytes.addAndGet(count.toLong()) }
    @Synchronized fun sample(nowMs: Long): Long {
        val total = bytes.get()
        if (samples.isEmpty()) samples.add(nowMs to total)
        while (samples.size > 1 && samples.elementAt(1).first <= nowMs - 3000) samples.removeFirst()
        val first = samples.first
        val elapsed = (nowMs - first.first).coerceAtLeast(250)
        samples.add(nowMs to total)
        return ((total - first.second) * 1000 / elapsed).coerceAtLeast(0)
    }
}
