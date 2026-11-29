package com.yagay.xhongguo.hooks

/** Match a complete standalone notice, never a substring of a plot or comment. */
internal object AiDeclarationPolicy {
    fun matches(text:CharSequence):Boolean {
        val normalized=text.toString().filterNot { it.isWhitespace() }.replace('：',':')
        return normalized=="作者声明:内容由AI生成" || normalized=="内容由AI生成"
    }
}
