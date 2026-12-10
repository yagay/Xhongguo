package com.yagay.xhongguo.hooks

import com.yagay.xhongguo.FeatureTraceCatalog
import com.yagay.xhongguo.PlayerControlPolicy
import org.junit.Assert.*
import org.junit.Test

class NativeHomeHeaderCleanerTest {
    @Test fun menuAndSearchAreSeparateFromPagerAndNavigationContracts() {
        val menu=PlayerControlPolicy.Option(PlayerControlPolicy.Scope.HOME,PlayerControlPolicy.Item.MENU).key
        val search=PlayerControlPolicy.Option(PlayerControlPolicy.Scope.HOME,PlayerControlPolicy.Item.SEARCH).key
        assertEquals(setOf(menu,search),NativeHomeHeaderCleaner.keys)
        assertTrue(NativeHomeHeaderCleaner.keys.intersect(HomeTopTabPolicy.keys).isEmpty())
        assertTrue(NativeHomeHeaderCleaner.keys.intersect(PlayerControlPolicy.navigationKeys).isEmpty())
        assertEquals(setOf(menu,search),FeatureTraceCatalog.routeFeatures("native-home-header"))
        assertEquals("home.native.header.v1",FeatureTraceCatalog.contract(menu))
        assertEquals("home.native.header.v1",FeatureTraceCatalog.contract(search))
    }
}
