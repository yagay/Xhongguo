package com.yagay.xhongguo.hooks

import java.util.Locale

/** Read-only sample of the confirmed engine, never a preloaded player. */
internal object PlaybackTimelineProvider {
    data class Sample(val generation: Long, val videoId: String?, val position: Long, val duration: Long, val playing: Boolean)
    fun read(engine: Any): Sample? {
        if (NativePlaybackSession.engine() !== engine) return null
        val generation = NativePlaybackSession.generation()
        val id = NativePlaybackSession.videoId(engine)
        // Use the same public no-argument reflection as the proven media bridge.
        fun number(name: String): Long? = runCatching {
            (engine.javaClass.methods.firstOrNull { it.name == name && it.parameterCount == 0 }
                ?.invoke(engine) as? Number)?.toLong()
        }.getOrNull()
        val duration = number("getDuration") ?: return null
        val position = number("getCurrentPlaybackTimeAsync")?.takeIf { it in 0L..(duration.coerceAtLeast(0L) + 5000L) }
            ?: number("getCurrentPlaybackTime") ?: return null
        if (generation != NativePlaybackSession.generation() || id != NativePlaybackSession.videoId(engine) ||
            NativePlaybackSession.engine() !== engine || duration !in 1000L..86_400_000L ||
            position !in 0L..(duration + 5000L)) return null
        return Sample(generation, id, position.coerceAtMost(duration), duration, NativePlaybackSession.playing(engine))
    }
    fun format(ms: Long): String {
        val s = ms.coerceAtLeast(0L) / 1000
        return if (s >= 3600) String.format(Locale.ROOT, "%d:%02d:%02d", s/3600, s/60%60, s%60)
            else String.format(Locale.ROOT, "%02d:%02d", s/60, s%60)
    }
    fun target(duration: Long, fraction: Float): Long =
        (duration.coerceAtLeast(0L) * fraction.coerceIn(0f, 1f).toDouble()).toLong()
}
