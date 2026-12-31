package io.github.amaptraffichud.data

import io.github.amaptraffichud.model.HudSnapshot
import io.github.amaptraffichud.model.RawBroadcastEntry
import java.util.concurrent.CopyOnWriteArraySet

object HudStateBus {
    interface Listener {
        fun onSnapshotChanged(snapshot: HudSnapshot) {}
        fun onDebugLogChanged(entries: List<RawBroadcastEntry>) {}
        fun onServiceStateChanged(running: Boolean) {}
    }

    private const val MAX_LOG_ENTRIES = 25
    private val listeners = CopyOnWriteArraySet<Listener>()
    private val logEntries = ArrayDeque<RawBroadcastEntry>(MAX_LOG_ENTRIES)

    @Volatile
    var currentSnapshot: HudSnapshot = HudSnapshot()
        private set

    @Volatile
    var isServiceRunning: Boolean = false
        private set

    fun addListener(listener: Listener) {
        listeners.add(listener)
    }

    fun removeListener(listener: Listener) {
        listeners.remove(listener)
    }

    fun updateSnapshot(snapshot: HudSnapshot) {
        currentSnapshot = snapshot
        listeners.forEach { it.onSnapshotChanged(snapshot) }
    }

    fun appendDebugEntry(entry: RawBroadcastEntry) {
        val snapshotList = synchronized(logEntries) {
            if (logEntries.size >= MAX_LOG_ENTRIES) {
                logEntries.removeFirst()
            }
            logEntries.addLast(entry)
            logEntries.toList()
        }
        listeners.forEach { it.onDebugLogChanged(snapshotList) }
    }

    fun getDebugEntries(): List<RawBroadcastEntry> = synchronized(logEntries) {
        logEntries.toList()
    }

    fun setServiceRunning(running: Boolean) {
        isServiceRunning = running
        listeners.forEach { it.onServiceStateChanged(running) }
    }
}
