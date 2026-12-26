package com.yagay.xhongguo.hooks

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MoreMenuEntryRolesTest {
    private val model = MoreMenuEntryRoles.Model(
        "Lfixture/Item;", "Lfixture/SourceRole;", "Lfixture/Source;", "Lfixture/External;", "externalAction",
        "Lfixture/Action;", "Lfixture/Visual;", "Landroidx/compose/ui/graphics/FixtureImage;", "primary", "secondary",
        "bitmap", "Lfixture/EventRole;", "Lfixture/Event;", "payload", "Lfixture/ActionEvent;", "Lfixture/Row;", "render", "Landroidx/compose/runtime/FixtureComposer;"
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

    @Test fun acceptsRenamedComposerButRejectsUnrelatedRowSignatures() {
        val stable="Landroidx/compose/runtime/Composer;"
        val renamed=model.composer
        for(composer in listOf(stable,renamed)) {
            val args=MoreMenuEntryRoles.rowArgs(model.item,model.image,composer)
            assertEquals(composer,MoreMenuEntryRoles.rowComposer(args,model.item,model.image))
            assertNull(MoreMenuEntryRoles.rowComposer(args.dropLast(1),model.item,model.image))
        }
        val invalid=MoreMenuEntryRoles.rowArgs(model.item,model.image,"Lfixture/NotCompose;")
        assertNull(MoreMenuEntryRoles.rowComposer(invalid,model.item,model.image))
        val match=MoreMenuEntryRoles.Match(model,image)
        assertNull(MoreMenuEntryRoles.Match.decode(match.copy(model=model.copy(composer="Lfixture/NotCompose;")).encode()))
        // Old cached matches lack the observed Composer type and must be rescanned.
        val previous=match.encode().split('|').filterIndexed { i,_->i!=17 }.joinToString("|")
        assertNull(MoreMenuEntryRoles.Match.decode(previous))
    }

    @Test fun cachesVerifiedExternalDefaultSeparatelyFromTheConstructorType() {
        val tail = "Lfixture/Badge;"
        val match = MoreMenuEntryRoles.Match(model.copy(extraItemType = tail), image)
        val proven = match.encode().split('|').take(20).joinToString("|") + "|null"
        assertEquals(proven, MoreMenuEntryRoles.Match.decode(proven)?.encode())
        val missingTail = MoreMenuEntryRoles.Match(model, image).encode().split('|').take(20).joinToString("|")
        assertNull(MoreMenuEntryRoles.Match.decode(missingTail + "|null"))
    }

    @Test fun multipleBitmapImplementationsCannotProduceAUniqueBinding() {
        val alias = image.copy(implementation = "Landroidx/compose/ui/graphics/OtherBitmap;")
        assertNull(MoreMenuEntryRoles.join(listOf(model), listOf(image, alias)).singleOrNull())
    }
}
