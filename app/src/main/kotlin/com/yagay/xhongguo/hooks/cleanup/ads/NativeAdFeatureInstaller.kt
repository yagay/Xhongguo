package com.yagay.xhongguo.hooks

import com.yagay.xhongguo.AdCleanupPolicy.Category
import com.yagay.xhongguo.MainHook

/** One catalog of ad feature registration obligations. Each port is retryable
 * independently; dynamic roles are never guessed from unrelated signatures. */
internal object NativeAdFeatureInstaller {
    private enum class Role { GATES, LAYERS, RED_PACKET, FEED, PAUSE_REQUEST, LIVE, BOTTOM_PROMO, DYNAMIC_PROMOS }
    private fun register(role:Role,module:MainHook,loader:ClassLoader,audit:HookBindingAudit,
        cn:Boolean,enabled:(Category)->Boolean,live:List<LiveFeedRoutes.Match>,
        port:(String,()->Boolean,()->Unit)->Unit) {
        when(role) {
            Role.GATES->port("ad:gates",{ NativeAdCleaner.requiredGates.all { audit.count(it)>0 } }) {
                NativeAdCleaner.installGates(module,loader,audit,cn,enabled)
            }
            Role.LAYERS->port("ad:layers",{ audit.allRegistered("adIcon","adEnd") }) {
                NativeAdLayerViews.install(module,loader,audit,enabled)
            }
            Role.RED_PACKET->port("ad:red-packet",{ audit.count("rp")>0 }) {
                NativeAdLayerViews.installRedPacket(module,loader,audit,enabled)
            }
            Role.FEED->port("ad:feed",{ FeedAdCleaner.auditIds.all { audit.count(it)>0 } }) {
                FeedAdCleaner.install(module,loader,audit) { enabled(Category.FEED) }
            }
            Role.PAUSE_REQUEST->port("ad:pause-request",{ PauseAdRequestContract.scopedReady(loader) }) {
                PauseAdRequestContract.install(module,loader,audit) { enabled(Category.PAUSE) }
            }
            Role.BOTTOM_PROMO->{
                port("ad:bottom-commerce-promo",{ audit.count(BottomCommercePromoContract.AUDIT_ID)>0 }) {
                    BottomCommercePromoCleaner.install(module,loader,audit) { enabled(Category.BOTTOM_PROMO) }
                }
                for(kmp in listOf(false,true))if(BottomCommercePromoCleaner.presentationReady(loader,kmp)) {
                    val id=BottomCommercePromoCleaner.presentationId(kmp)
                    port("ad:"+id,{ audit.count(id)>0 }) {
                        BottomCommercePromoCleaner.installPresentation(module,loader,audit,kmp) { enabled(Category.BOTTOM_PROMO) }
                    }
                }
                if(BottomCommercePromoCleaner.popupQueueReady(loader)) {
                    val id=BottomCommercePromoContract.POPUP_ENQUEUE_ID
                    port("ad:"+id,{ audit.count(id)>0 }) {
                        BottomCommercePromoCleaner.installPopupQueue(module,loader,audit) { enabled(Category.BOTTOM_PROMO) }
                    }
                }
                // Older hosts have no dedicated coupon route. Its absence is not a failure.
                if(BottomCommercePromoCleaner.hasCouponRoute(loader))port("ad:bottom-commerce-coupon",
                    { audit.count(BottomCommercePromoContract.COUPON_AUDIT_ID)>0 }) {
                    BottomCommercePromoCleaner.install(module,loader,audit,couponOnly=true) { enabled(Category.BOTTOM_PROMO) }
                }
            }
            Role.DYNAMIC_PROMOS->{
                if(DynamicPromoCleaner.hasCoupon(loader))port("ad:pendant-coupon-tip",
                    { audit.count(DynamicPromoPolicy.COUPON_ID)>0 }) {
                    DynamicPromoCleaner.installCoupon(module,loader,audit) { enabled(Category.PENDANT_COUPON) }
                }
                if(DynamicPromoCleaner.hasMine(loader))port("ad:mine-activity-carousel",
                    { audit.count(DynamicPromoPolicy.MINE_ID)>0 }) {
                    DynamicPromoCleaner.installMine(module,loader,audit) { enabled(Category.MINE_CAROUSEL) }
                }
            }
            Role.LIVE->port("ad:live",{ LiveFeedCleaner.auditIds.all { audit.count(it)>0 } }) {
                LiveFeedCleaner.installResolved(module,loader,audit,live,enabled)
            }
        }
    }
    fun startup(module:MainHook,loader:ClassLoader,audit:HookBindingAudit,cn:Boolean,
        enabled:(Category)->Boolean,port:(String,()->Boolean,()->Unit)->Unit) {
        if(cn) PromotionRoutes.install(module,loader,audit,enabled)
        val roles=listOf(Role.RED_PACKET,Role.GATES,Role.LAYERS)+(if(cn)listOf(Role.FEED) else emptyList())
        roles.forEach { register(it,module,loader,audit,cn,enabled,emptyList(),port) }
    }
    fun discovered(module:MainHook,loader:ClassLoader,audit:HookBindingAudit,live:List<LiveFeedRoutes.Match>,
        enabled:(Category)->Boolean,port:(String,()->Boolean,()->Unit)->Unit) {
        PromotionRoutes.installComment(module,loader,audit,enabled)
        NativeAdCleaner.installDiscoveredImplementationGates(module,loader,audit,enabled)
        listOf(Role.LAYERS,Role.RED_PACKET,Role.FEED,Role.PAUSE_REQUEST,Role.LIVE,Role.BOTTOM_PROMO,Role.DYNAMIC_PROMOS)
            .forEach { register(it,module,loader,audit,true,enabled,live,port) }
    }
}

