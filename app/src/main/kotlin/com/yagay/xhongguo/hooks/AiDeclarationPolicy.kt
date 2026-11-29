package com.yagay.xhongguo.hooks

/** Match a complete standalone notice, never a substring of a plot or comment. */
internal object AiDeclarationPolicy {
    fun matches(text:CharSequence):Boolean {
        val normalized=text.toString().filterNot { it.isWhitespace() }.replace('：',':')
        return normalized in setOf("作者声明:内容由AI生成","内容由AI生成","疑似AI生成","疑似AI生成内容","作者声明:疑似AI生成")
    }
}
