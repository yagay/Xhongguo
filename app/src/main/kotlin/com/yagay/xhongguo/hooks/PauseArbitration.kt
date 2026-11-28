package com.yagay.xhongguo.hooks

/** Pure, lazy priority policy. No native calls or settings are mutated here. */
internal object PauseArbitration {
    enum class Result { ALLOW, IN_APP, MINI, BACKGROUND }
    fun choose(hardAllow: Boolean, inApp: () -> Boolean, mini: () -> Boolean,
               background: () -> Boolean): Result {
        if (hardAllow) return Result.ALLOW
        if (inApp()) return Result.IN_APP
        if (mini()) return Result.MINI
        if (background()) return Result.BACKGROUND
        return Result.ALLOW
    }
}
