package com.yagay.xhongguo

/** Shared exact labels and configuration keys, no obfuscated resource assumptions. */
internal object MineMenuPolicy {
    val shortcuts = linkedMapOf("mine_hide_benefits" to "福利", "mine_hide_orders" to "订单", "mine_hide_messages" to "消息", "mine_hide_games" to "游戏", "mine_hide_following" to "追更")
    val legacyDrawer = linkedMapOf("mine_hide_creator" to "创作者中心", "mine_hide_wallet" to "我的钱包", "mine_hide_membership" to "会员中心", "mine_hide_game_center" to "游戏中心")
    val protectedDrawer = setOf("添加好友", "设置", "扫一扫", "看剧偏好", "我的下载", "我的评论", "用户反馈",
        "账号与隐私", "个人信息清单", "三方信息共享清单")
    private const val PREFIX = "mine_drawer_item:"
    @Volatile private var discovered = emptySet<String>()
    fun dynamicKey(label: String): String = PREFIX + label
    fun isDynamicKey(key: String): Boolean = key.startsWith(PREFIX) &&
        key.removePrefix(PREFIX).let { it.isNotBlank() && it.length <= 80 && it.none { c -> c.isISOControl() } && drawerLabel(it) == it }
    fun remember(keys: Collection<String>) {
        discovered = keys.filter(::isDynamicKey).map { it.removePrefix(PREFIX) }.toSet()
    }
    val drawer: Map<String, String> get() = legacyDrawer + (protectedDrawer + discovered)
        .filter { it !in legacyDrawer.values }.sorted().associateBy(::dynamicKey)
    fun shortcutLabel(enumName: String?, title: CharSequence?): String? {
        if (enumName == "Appointment") return null
        val label = when (enumName) {
            "Order" -> "订单"
            "Message" -> "消息"
            "GameCenter" -> "游戏"
            "FollowUpdate" -> "追更"
            else -> normalize(title)
        }
        return label.takeIf { it in shortcuts.values }
    }
    fun normalize(text: CharSequence?): String = text?.toString()?.trim()?.replace(Regex("\\s+"), "") ?: ""
    fun drawerLabel(text: CharSequence?): String {
        val value = normalize(text)
        return when (value) {
            "创作中心" -> "创作者中心"
            "钱包" -> "我的钱包"
            else -> value
        }
    }
    fun confirmedDrawer(labels: Set<String>): Boolean =
        labels.count { it in protectedDrawer } >= 2 &&
            labels.count { it in protectedDrawer || it in drawer.values } >= 3 &&
            labels.any { it in setOf("设置", "看剧偏好", "我的下载", "我的评论", "用户反馈") }
    fun confirmedShortcuts(labels: Set<String>): Boolean =
        labels.count { it in shortcuts.values } >= 2
    fun parent(key: String): String? = when (key) {
        in shortcuts -> "hide_mine_shortcuts"
        in drawer -> "hide_mine_drawer"
        else -> null
    }
}
