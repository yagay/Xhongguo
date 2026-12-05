package com.yagay.xhongguo.hooks

/** Role names in the native external settings entry. Class names come from the APK. */
internal object MoreMenuEntryRoles {
    private const val PANEL = "Lcom/dragon/read/component/shortvideo/ssbiz/panel/more/"
    const val KEY = PANEL + "state/MoreItemKey;"
    const val DISLIKE = PANEL + "state/MorePanelDislikeScene;"
    const val SLOT = PANEL + "extension/MorePanelSlot;"
    const val TONE = PANEL + "extension/MorePanelItemTone;"
    const val COMPOSE_IMAGE = "Landroidx/compose/ui/graphics/"
    const val BITMAP = "Landroid/graphics/Bitmap;"
    const val STRING = "Ljava/lang/String;"

    val itemTail = listOf("Z", "Z", DISLIKE, "Z", "Ljava/util/List;", "Z", "Z", "Z", STRING, "Z")
    fun rowArgs(item: String, image: String) = listOf(item,"Z","J","Z","Lkotlin/jvm/functions/Function1;",
        image,"Landroidx/compose/runtime/Composer;","I","I")

    data class Model(
        val item: String, val sourceType: String, val source: String, val external: String, val externalGetter: String,
        val action: String, val visual: String, val image: String, val titleField: String, val secondaryField: String,
        val imageField: String, val eventType: String, val event: String, val eventField: String, val actionEvent: String,
        val rowOwner: String, val rowMethod: String
    )

    data class Image(val type: String, val implementation: String)
    data class Match(val model: Model, val image: Image) {
        fun encode() = with(model) {
            listOf(item,sourceType,source,external,externalGetter,action,visual,this.image,titleField,secondaryField,
                imageField,eventType,event,eventField,actionEvent,rowOwner,rowMethod,this@Match.image.implementation).joinToString("|")
        }

        companion object {
            fun decode(value: String): Match? {
                val p=value.split('|')
                if(p.size!=18 || p.any { it.isBlank() || it.length>512 })return null
                val typeIndices=listOf(0,1,2,3,5,6,7,11,12,14,15,17)
                if(typeIndices.any { !p[it].startsWith("L") || !p[it].endsWith(";") } ||
                    !p[7].startsWith(COMPOSE_IMAGE) || !p[17].startsWith(COMPOSE_IMAGE) ||
                    listOf(p[8],p[9],p[10]).distinct().size!=3)return null
                return Match(Model(p[0],p[1],p[2],p[3],p[4],p[5],p[6],p[7],p[8],p[9],p[10],p[11],
                    p[12],p[13],p[14],p[15],p[16]),Image(p[7],p[17]))
            }
        }
    }

    fun join(models: Collection<Model>, images: Collection<Image>): List<Match> =
        models.distinct().flatMap { model -> images.distinct().filter { it.type==model.image }.map { Match(model,it) } }
}
