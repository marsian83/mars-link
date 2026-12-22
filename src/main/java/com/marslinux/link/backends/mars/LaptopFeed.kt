package com.marslinux.link.backends.mars

import android.util.Log
import kotlinx.serialization.json.JsonObject
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

class LaptopFeed(private val tag: String, threadName: String, private val sendAgain: (String) -> Unit) {
    val worker = Executors.newSingleThreadScheduledExecutor { Thread(it, threadName) }
    val laptops: MutableSet<String> = ConcurrentHashMap.newKeySet()
    private val owed = HashSet<String>()

    fun work(step: () -> Unit) = worker.execute {
        runCatching(step).onFailure { Log.w(tag, "a step failed: ${it.javaClass.name}") }
    }

    fun tellAll(type: String, body: JsonObject) = laptops.forEach { send(it, type, body) }

    fun send(laptop: String, type: String, body: JsonObject): Boolean {
        val message = packetText(type, body, System.currentTimeMillis())
        val taken = runCatching { Core.ask("send", "device" to laptop, "message" to message) == true }
            .onFailure { Log.w(tag, "couldn't send $type") }
            .getOrDefault(false)
        if (!taken) sendAgainLater(laptop)
        return taken
    }

    private fun sendAgainLater(laptop: String) {
        if (!owed.add(laptop)) return
        worker.schedule({
            owed.remove(laptop)
            if (laptop in laptops) sendAgain(laptop)
        }, SEND_AGAIN_SECONDS, TimeUnit.SECONDS)
    }

    private companion object {
        const val SEND_AGAIN_SECONDS = 5L
    }
}
