package com.yagay.xhongguo.hooks
import com.yagay.xhongguo.PlayerControlPolicy
import com.yagay.xhongguo.ModuleSettingsStore
import com.yagay.xhongguo.SettingsCatalog
import com.yagay.xhongguo.ui.SettingsSchema
import org.junit.Assert.*
import org.junit.Test

class AiDeclarationPolicyTest {
    @Test fun exactNoticeOnly() {
        assertTrue(AiDeclarationPolicy.matches("作者声明：内容由AI生成"))
        assertTrue(AiDeclarationPolicy.matches("作者声明: 内容由 AI 生成"))
        assertTrue(AiDeclarationPolicy.matches("内容由AI生成"))
        assertFalse(AiDeclarationPolicy.matches("作者声明：剧情虚构"))
        assertFalse(AiDeclarationPolicy.matches("这部短剧的内容由AI生成吗？"))
        assertFalse(AiDeclarationPolicy.matches("内容由AI生成，剧情纯属虚构"))
    }
    @Test fun independentOptInInBothVideoInformationGroups() {
        for(scope in PlayerControlPolicy.Scope.entries) {
            val key=PlayerControlPolicy.Option(scope,PlayerControlPolicy.Item.AI_DECLARATION).key
            assertTrue(key in ModuleSettingsStore.BOOLEANS)
            assertFalse(SettingsCatalog.definition(key).defaultEnabled)
            val item=SettingsSchema.items.single { it.key==key }
            assertEquals(SettingsCatalog.Page.CONTROLS,item.page)
            assertEquals(scope.title+" · 视频信息",item.group)
        }
    }
}
