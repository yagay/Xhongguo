package com.yagay.xhongguo.hooks

/** Symbolic roles of the Mine shortcut presentation, derived from DEX. */
internal object MineShortcutRoles {
    const val UI = "Lcom/dragon/read/kmp/mine/page/ui/"
    const val ITEM_ID = "Lcom/dragon/read/kmp/mine/config/JgZoneItemId;"
    const val PROMPT_REASON = "Lcom/dragon/read/kmp/mine/page/model/MineAnchoredPromptDismissReason;"
    const val LIST = "Ljava/util/List;"
    const val STRING = "Ljava/lang/String;"
    private const val TONE = "Lcom/dragon/read/kmp/mine/page/model/MineForegroundTone;"
    private const val STATE = "Landroidx/compose/runtime/State;"
    private const val FLOW = "Lkotlinx/coroutines/flow/StateFlow;"
    private const val F0 = "Lkotlin/jvm/functions/Function0;"
    private const val F1 = "Lkotlin/jvm/functions/Function1;"
    private const val F2 = "Lkotlin/jvm/functions/Function2;"
    private const val F3 = "Lkotlin/jvm/functions/Function3;"

    fun captureParameters(args: List<String>): Boolean {
        if (args.size != 14 && args.size != 16) return false
        if (!args[3].startsWith(UI) || args.take(2).any { !it.startsWith("L") }) return false
        if (!args.subList(4,6).all(ComposeRuntimeRoles::runtimeDescriptor) ||
            args.subList(6,11)!=listOf(F1,TONE,F1,F2,F2) || args[2]!=FLOW) return false
        val tail=args.drop(11)
        return tail==listOf(F2,F2,F0) || (tail.size==5 && tail[0]==F3 &&
            ComposeRuntimeRoles.runtimeDescriptor(tail[1]) && tail.drop(2)==listOf(F2,F2,F0))
    }

    data class Match(
        val capture: String, val parameters: List<String>, val captureField: String,
        val prompt: String, val presentationFields: List<String>,
        val group: String, val groupItems: String, val single: String, val singleItem: String,
        val more: String, val model: String, val itemId: String, val title: String
    ) {
        fun encode(): String = listOf(capture, parameters.joinToString(","), captureField, prompt,
            presentationFields.joinToString(","), group, groupItems, single, singleItem, more, model, itemId, title).joinToString("|")

        companion object {
            fun decode(value: String): Match? {
                val parts = value.split('|')
                if (parts.size != 13 || parts.any { it.isBlank() || it.length > 2048 } || !parts[0].startsWith(UI)) return null
                val args = parts[1].split(',')
                val fields = parts[4].split(',')
                if (!captureParameters(args) || fields.size !in setOf(2, 4) || fields.distinct().size != fields.size) return null
                val models = listOf(args[0], parts[3], parts[5], parts[7], parts[9], parts[10])
                if (models.distinct().size != models.size || models.any { !it.startsWith("L") || !it.endsWith(";") }) return null
                return Match(parts[0], args, parts[2], parts[3], fields, parts[5], parts[6],
                    parts[7], parts[8], parts[9], parts[10], parts[11], parts[12])
            }
        }
    }
}
