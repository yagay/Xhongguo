package com.yagay.xhongguo.hooks

/** Recognizes the commerce-specific bottom-tab admission, not its shared popup shell. */
internal object BottomCommercePromoContract {
    const val ROUTE = "bottom-commerce-promo"
    const val COUPON_ROUTE = "bottom-commerce-coupon"
    const val COUPON_TASK = "e_commerce_coupon_v1_tab"
    const val COUPON_AUDIT_ID = "adBottomCommercePromoCoupon"
    fun blocksAdmission(enabled: Boolean, couponOnly: Boolean, taskKey: String?) =
        enabled && (!couponOnly || taskKey == COUPON_TASK)

    const val AUDIT_ID = "adBottomCommercePromo"
    const val BUBBLE = "com.dragon.read.model.TabBubble"
    const val TIPS_TYPE = "Lcom/dragon/read/component/biz/api/ecom/tips/model/EComBottomTabTipsType;"
    const val MARKER = "[showEComTipsOnLuckycatTab] taskKey = "

    data class Evidence(
        val marker: Boolean, val taskKeyMarker: Boolean, val readsBubbleFields: Boolean,
        val buildsCommercePayload: Boolean, val callsQueue: Boolean
    ) {
        fun matches() = marker && taskKeyMarker && readsBubbleFields && buildsCommercePayload && callsQueue
    }

    data class Match(val owner: String, val method: String, val callback: String) {
        fun encode() = listOf(owner, method, callback).joinToString("|")
        companion object {
            private val identifier = Regex("[A-Za-z_\$][A-Za-z0-9_\$]*")
            private fun className(s: String) = s.length in 3..256 && '.' in s &&
                s.split('.').all(identifier::matches)
            fun decode(value: String): Match? {
                if (value.length > 640) return null
                val p = value.split('|')
                if (p.size != 3 || !className(p[0]) || p[1].length !in 1..128 ||
                    !identifier.matches(p[1]) || !className(p[2]) ||
                    p[2] == p[0] || p[2].startsWith("java.") || p[2] == BUBBLE) return null
                return Match(p[0], p[1], p[2])
            }
        }
    }
}
