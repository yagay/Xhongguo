package com.yagay.xhongguo.hooks

/** Recognizes the commerce-specific bottom-tab admission, not its shared popup shell. */
internal object BottomCommercePromoContract {
    const val ROUTE = "bottom-commerce-promo"
    const val COUPON_ROUTE = "bottom-commerce-coupon"
    const val NATIVE_RENDER_ROUTE = "bottom-commerce-native-render"
    const val KMP_RENDER_ROUTE = "bottom-commerce-kmp-render"
    const val KMP_VIEW_MODEL = "com.dragon.read.ug.kmp.tabbadge.viewmodel.TabBadgeViewModel"
    const val NATIVE_RENDER_MARKER = "show polaris bubble, type: %s, taskKey: %s, bubbleText: %s"
    const val KMP_RENDER_MARKER = "[TabBadgeViewModel.showBubbleText] 更新气泡，taskKey="
    const val POPUP_ENQUEUE_ID = "adBottomCommercePromoPopupQueue"
    const val POPUP_ENQUEUE_MARKER = "[showTips] enqueue, tips = "
    const val POPUP_TASK_METADATA = "task_key"
    const val FEATURE_KEY = "ad_hide_bottom_commerce_promo"

    // Task identity, never the localized display text. Empty text without a
    // model is a clear/reset operation and must always be permitted.
    fun blocksPresentation(enabled:Boolean, taskKey:String?, modelKey:String?, hasPresentation:Boolean) =
        enabled && hasPresentation && (taskKey == COUPON_TASK || modelKey == COUPON_TASK)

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

    private val identifier = Regex("[A-Za-z_\$][A-Za-z0-9_\$]*")
    private fun symbol(s: String) = s.length in 1..128 && identifier.matches(s)
    private fun className(s: String) = s.length in 3..256 && '.' in s &&
        s.split('.').all(identifier::matches)

    data class PopupQueue(val owner:String,val method:String,val payload:String,val metadata:String) {
        fun encode() = listOf(owner,method,payload,metadata).joinToString(",")
        companion object {
            fun decode(value:String):PopupQueue? {
                val p=value.split(',')
                if(p.size!=4 || !className(p[0]) || !symbol(p[1]) || !className(p[2]) ||
                    p[0]==p[2] || p[2].startsWith("java.") || p[2]==BUBBLE || !symbol(p[3]))return null
                return PopupQueue(p[0],p[1],p[2],p[3])
            }
        }
    }

    data class Match(val owner:String,val method:String,val callback:String,
                     val modelTaskKey:String?=null,val popupQueue:PopupQueue?=null) {
        fun encode() = (listOf(owner,method,callback) +
            (modelTaskKey?.let { listOf("task="+it) } ?: emptyList()) +
            (popupQueue?.let { listOf("queue="+it.encode()) } ?: emptyList())).joinToString("|")

        companion object {
            fun decode(value:String):Match? {
                if(value.length>1400)return null
                val p=value.split('|')
                if(p.size !in 3..4 || !className(p[0]) || !symbol(p[1]) || !className(p[2]) ||
                    p[2]==p[0] || p[2].startsWith("java.") || p[2]==BUBBLE)return null
                if(p.size==3)return Match(p[0],p[1],p[2])
                val extra=p[3]
                return when {
                    extra.startsWith("task=") && p[0]==KMP_VIEW_MODEL ->
                        extra.removePrefix("task=").takeIf(::symbol)?.let { Match(p[0],p[1],p[2],modelTaskKey=it) }
                    extra.startsWith("queue=") ->
                        PopupQueue.decode(extra.removePrefix("queue="))?.let { Match(p[0],p[1],p[2],popupQueue=it) }
                    else -> null
                }
            }
        }
    }
}
