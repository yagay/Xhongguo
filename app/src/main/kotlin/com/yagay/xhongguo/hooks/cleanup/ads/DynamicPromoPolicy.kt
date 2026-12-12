package com.yagay.xhongguo.hooks

internal object DynamicPromoPolicy {
    const val COUPON_ROUTE = "pendant-coupon-tip"
    const val MINE_ROUTE = "mine-activity-carousel"
    const val COUPON_ID = "adPendantCouponTip"
    const val MINE_ID = "adMineActivityCarousel"
    const val COUPON_KIND = "coupon_pendant_tip"
    const val CAROUSEL = "com.dragon.read.kmp.mine.page.ui.KmpMineBannerItemKt"
    const val COMPOSER = "androidx.compose.runtime.Composer"
    const val FUNCTION = "kotlin.jvm.functions.Function0"
    const val PENDANT_OWNER_PREFIX = "com.dragon.read.goldcoinbox.pendant.video."

    fun blockCoupon(enabled: Boolean, kind: Any?) = enabled && kind == COUPON_KIND
    fun isActivity(materialId: String?, activityId: String?) =
        !materialId.isNullOrBlank() && !activityId.isNullOrBlank()
    fun <T> filterCarousel(items: List<T>, confirmedActivity: (T) -> Boolean): List<T> {
        val first = items.indexOfFirst(confirmedActivity)
        if (first < 0) return items
        return ArrayList<T>(items.size).apply {
            addAll(items.subList(0, first))
            for (i in first + 1 until items.size) if (!confirmedActivity(items[i])) add(items[i])
        }
    }
    // A replaced first parameter must be compared by native Compose, regardless
    // of the caller's original unchanged bits. Do not change its other flags.
    fun invalidateFirstArg(changed: Int) = changed and 0xe.inv()

    private val symbol = Regex("[A-Za-z_\$][A-Za-z0-9_\$]*")
    private fun validSymbol(value: String) = value.length in 1..128 && symbol.matches(value)
    private fun validClass(value: String) =
        value.length in 3..256 && '.' in value && value.split('.').all(::validSymbol)
    data class Coupon(val owner: String, val method: String, val state: String) {
        fun encode() = listOf(owner, method, state).joinToString("|")
        companion object {
            fun decode(value: String): Coupon? {
                val p = value.split('|')
                if (p.size != 3 || !p[0].startsWith(PENDANT_OWNER_PREFIX) || !validClass(p[0]) ||
                    !validSymbol(p[1]) || !validClass(p[2])) return null
                return Coupon(p[0], p[1], p[2])
            }
        }
    }
    data class Carousel(val method: String, val model: String, val material: String, val activity: String) {
        fun encode() = listOf(method, model, material, activity).joinToString("|")
        companion object {
            fun decode(value: String): Carousel? {
                val p = value.split('|')
                if (p.size != 4 || !validSymbol(p[0]) || !validClass(p[1]) ||
                    !validSymbol(p[2]) || !validSymbol(p[3]) || p[2] == p[3]) return null
                return Carousel(p[0], p[1], p[2], p[3])
            }
        }
    }
}
