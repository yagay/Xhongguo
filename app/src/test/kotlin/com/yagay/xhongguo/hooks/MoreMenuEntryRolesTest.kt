package com.yagay.xhongguo.hooks

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MoreMenuEntryRolesTest {
    private val model = MoreMenuEntryRoles.Model(
        "Lfixture/Item;", "Lfixture/SourceRole;", "Lfixture/Source;", "Lfixture/External;", "externalAction",
        "Lfixture/Action;", "Lfixture/Visual;", "Landroidx/compose/ui/graphics/FixtureImage;", "primary", "secondary",
        "bitmap", "Lfixture/EventRole;", "Lfixture/Event;", "payload", "Lfixture/ActionEvent;", "Lfixture/Row;", "render"
    )
    private val image = MoreMenuEntryRoles.Image(model.image, "Landroidx/compose/ui/graphics/FixtureBitmap;")

    @Test fun joinsOnlyTheBitmapInterfaceInTheNativeMenuContract() {
        val unrelated = image.copy(type = "Landroidx/compose/ui/graphics/OtherImage;")
        val match = MoreMenuEntryRoles.Match(model, image)
        assertEquals(listOf(match), MoreMenuEntryRoles.join(listOf(model), listOf(unrelated, image)))
        assertEquals(match, MoreMenuEntryRoles.Match.decode(match.encode()))
        assertTrue(MoreMenuEntryRoles.join(listOf(model), listOf(unrelated)).isEmpty())
        assertNull(MoreMenuEntryRoles.Match.decode(match.copy(image = image.copy(implementation = "Lfixture/Invalid;")).encode()))
    }

    @Test fun multipleBitmapImplementationsCannotProduceAUniqueBinding() {
        val alias = image.copy(implementation = "Landroidx/compose/ui/graphics/OtherBitmap;")
        assertNull(MoreMenuEntryRoles.join(listOf(model), listOf(image, alias)).singleOrNull())
    }
}
