package net.osmand.plus.plugins.flightmode

import java.util.concurrent.locks.ReentrantLock
import java.util.concurrent.locks.ReentrantReadWriteLock

/** Source transfers/imports and cleanup share one gate across repository instances. */
internal object FlightTileStorageGate {
    private val gate = ReentrantReadWriteLock(true)
    private class AssetLock {
        val lock = ReentrantLock()
        var users = 0
    }
    private val assets = hashMapOf<String, AssetLock>()

    /**
     * The scene, photo editor and download service use different repositories but the same
     * destination and partial file. Count waiters too, including interrupted waits, so a lock
     * lives exactly as long as needed. Composites may nest source locks, never the reverse.
     */
    fun <T> asset(path: String, block: () -> T): T = read {
        val entry = synchronized(assets) {
            assets.getOrPut(path) { AssetLock() }.also { it.users++ }
        }
        try {
            entry.lock.lockInterruptibly()
            try { block() } finally { entry.lock.unlock() }
        } finally {
            synchronized(assets) {
                if (--entry.users == 0) assets.remove(path)
            }
        }
    }

    fun <T> read(block: () -> T): T {
        val lock = gate.readLock()
        lock.lockInterruptibly()
        return try { block() } finally { lock.unlock() }
    }
    fun <T> write(block: () -> T): T {
        val lock = gate.writeLock()
        lock.lockInterruptibly()
        return try { block() } finally { lock.unlock() }
    }
}
