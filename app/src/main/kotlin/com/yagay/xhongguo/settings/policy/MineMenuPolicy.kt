package com.yagay.xhongguo

/** Shared exact labels and configuration keys, no obfuscated resource assumptions. */
internal object MineMenuPolicy {
    val legacyShortcuts = linkedMapOf("mine_hide_benefits" to "福利", "mine_hide_orders" to "订单", "mine_hide_messages" to "消息", "mine_hide_games" to "游戏", "mine_hide_following" to "追更")
    val extraShortcuts = linkedMapOf("mine_hide_banner" to "推广横幅", "mine_hide_withdraw" to "提现",
        "mine_hide_gold" to "金币", "mine_hide_appointment" to "预约", "mine_hide_more" to "更多功能")
    private const val SHORTCUT_PREFIX = "mine_shortcut_item:"
    @Volatile private var discoveredShortcuts = emptySet<String>()
    // Stable identity precedes the title: title is UI metadata, never the filter key.
    private fun identity(record:String):String? {
        val id=record.substringBefore('|')
        return id.takeIf { record.contains('|') && (it.matches(Regex("@id:[1-9][0-9]{0,9}")) ||
            it.matches(Regex("@enum:[A-Za-z][A-Za-z0-9_]{0,63}"))) &&
            record.substringAfter('|').let { title->title.isNotBlank() && title.length<=40 &&
                title.none { c->c.isISOControl() || c=='|' } && normalize(title)==title } }
    }
    private fun display(record:String)=if(identity(record)!=null)record.substringAfter('|') else record
    fun nativeDrawerRecord(id:Int,title:CharSequence?):String? =
        ("@id:"+id+"|"+drawerLabel(title)).takeIf { id>0 && identity(it)!=null }
    fun nativeShortcutRecord(name:String?,title:CharSequence?):String? =
        ("@enum:"+name.orEmpty()+"|"+normalize(title)).takeIf { name!=null && name!="Unknown" && identity(it)!=null }
    fun token(key:String):String? {
        val record=when {
            key.startsWith(SHORTCUT_PREFIX)->key.removePrefix(SHORTCUT_PREFIX)
            key.startsWith(PREFIX)->key.removePrefix(PREFIX)
            else->return shortcuts[key] ?: drawer[key]
        }
        return identity(record) ?: record.takeIf { it in protectedDrawer }
    }
    fun recordToken(record:String):String=identity(record) ?: record
    fun shortcutKey(label: String): String = SHORTCUT_PREFIX + label
    fun isShortcutKey(key: String): Boolean = key.startsWith(SHORTCUT_PREFIX) &&
        key.removePrefix(SHORTCUT_PREFIX).let { identity(it)!=null && it.startsWith("@enum:") || (it.isNotBlank() && it.length <= 40 &&
            it.none { c -> c.isISOControl() || c.isDigit() } && normalize(it) == it &&
            it !in legacyShortcuts.values && it !in extraShortcuts.values) }
    @Volatile private var shortcutMap:Map<String,String> = legacyShortcuts + extraShortcuts
    val shortcuts:Map<String,String> get()=shortcutMap
    val legacyDrawer = linkedMapOf("mine_hide_creator" to "创作者中心", "mine_hide_wallet" to "我的钱包", "mine_hide_membership" to "会员中心", "mine_hide_game_center" to "游戏中心")
    val protectedDrawer = setOf("添加好友", "设置", "扫一扫", "看剧偏好", "我的下载", "我的评论", "用户反馈",
        "账号与隐私", "个人信息清单", "三方信息共享清单")
    private const val PREFIX = "mine_drawer_item:"
    @Volatile private var discovered = emptySet<String>()
    fun dynamicKey(label: String): String = PREFIX + label
    fun isDynamicKey(key: String): Boolean = key.startsWith(PREFIX) &&
        key.removePrefix(PREFIX).let { identity(it)!=null && it.startsWith("@id:") || (it.isNotBlank() && it.length <= 80 && it.none { c -> c.isISOControl() } && drawerLabel(it) == it && !it.startsWith("@")) }
    // The catalog is for presentation only; native identity is authoritative.
    private fun buildDrawer(values:Set<String>):Map<String,String> {
        val native=values.filter { identity(it)?.startsWith("@id:")==true }
            .sorted().distinctBy(::recordToken)
        val uniqueTitles=native.groupBy(::display).filterValues { it.size==1 }.keys
        val legacy=(protectedDrawer+values.filter { identity(it)==null })
            .filter { it !in legacyDrawer.values && it !in uniqueTitles }.sorted()
        return legacyDrawer+(legacy+native).associate { dynamicKey(it) to display(it) }
    }
    data class DrawerSelection(val selected:Set<String>,val configuredIds:Set<String>)
    /** Derive active identities from the actual captured preference keys, not
     * a UI catalog that can lag behind a remote snapshot or a process restart. */
    fun drawerSelection(keys:Set<String>,read:(String)->Boolean):DrawerSelection {
        val candidates=legacyDrawer.keys+protectedDrawer.map(::dynamicKey)+keys.filter(::isDynamicKey)
        val grouped=candidates.mapNotNull { key->token(key)?.let { it to key } }.groupBy({it.first},{it.second})
        val selected=grouped.filterValues { aliases->aliases.all(read) }.keys
        return DrawerSelection(selected,grouped.keys.filterTo(linkedSetOf()) { it.startsWith("@id:") })
    }
    fun shortcutSelection(keys:Set<String>,read:(String)->Boolean):Set<String> =
        (legacyShortcuts.keys+extraShortcuts.keys+keys.filter(::isShortcutKey))
            .mapNotNull { key->token(key)?.let { it to key } }.groupBy({it.first},{it.second})
            .filterValues { aliases->aliases.all(read) }.keys
    fun drawerToken(nativeId:Int,known:String?,configuredIds:Set<String>):String? {
        val id=if(nativeId>0)"@id:"+nativeId else null
        return if(id!=null && id in configuredIds)id else known ?: id
    }
    /** A newly discovered native ID inherits an old setting only if the
     * exact display metadata has one distinct observed native identity.
     * Labels are never used by the runtime filter. Explicit IDs always win. */
    fun discoveryDrawerValues(keys:Collection<String>,current:Map<String,*>):Map<String,Boolean> {
        val native=(current.keys+keys).filter(::isDynamicKey)
            .map { it.removePrefix(PREFIX) }.filter { identity(it)?.startsWith("@id:")==true }
        val idsByTitle=native.groupBy(::display).mapValues { (_,records)->records.map(::recordToken).toSet() }
        return keys.associateWith { key->
            val record=key.removePrefix(PREFIX)
            val id=identity(record)
            val title=display(record)
            if(id!=null && idsByTitle[title]==setOf(id))
                (current[dynamicKey(title)] as? Boolean) ?: false
            else false
        }
    }
    @Volatile private var drawerMap:Map<String,String> = buildDrawer(emptySet())
    @Synchronized fun remember(keys:Collection<String>) {
        val nextShortcuts=keys.filter(::isShortcutKey).map { it.removePrefix(SHORTCUT_PREFIX) }.toSet()
        val nextDrawer=keys.filter(::isDynamicKey).map { it.removePrefix(PREFIX) }.toSet()
        if(nextShortcuts!=discoveredShortcuts) {
            discoveredShortcuts=nextShortcuts
            shortcutMap=legacyShortcuts+extraShortcuts+nextShortcuts.sorted().associate { shortcutKey(it) to display(it) }
        }
        if(nextDrawer!=discovered) {
            discovered=nextDrawer
            drawerMap=buildDrawer(nextDrawer)
        }
    }
    val drawer:Map<String,String> get()=drawerMap
    fun shortcutLabel(enumName: String?, title: CharSequence?): String? {
        val text = normalize(title)
        val label = when (enumName) {
            "Order" -> "订单"
            "Message" -> "消息"
            "GameCenter" -> "游戏"
            "FollowUpdate" -> "追更"
            "Appointment" -> "预约"
            "Withdraw" -> "提现"
            "Gold" -> if (text == "福利") "福利" else "金币"
            else -> return null
        }
        return label.takeIf { it in shortcuts.values || isShortcutKey(shortcutKey(it)) }
    }
    private val spaces=Regex("\\s+")
    fun normalize(text:CharSequence?):String=text?.toString()?.trim()?.replace(spaces,"") ?: ""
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
