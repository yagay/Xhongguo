package com.yagay.xhongguo.hooks
import org.junit.Assert.*
import org.junit.Test
class QualityBindingCoreTest {
    @Test fun latestBindingWinsAndStaleCompletionCannotOverwrite() {
        val c=QualityBindingCore();val owner=Any();val a=Any();val b=Any();val x=Any();val y=Any()
        val first=c.begin(owner,a,x);val second=c.begin(owner,b,y)
        assertFalse(c.commit(owner,first))
        assertTrue(c.commit(owner,second))
        assertNull(c.choice(owner,a));assertSame(y,c.choice(owner,b))
    }
    @Test fun failedAndUnsupportedBindingsClearStaleResolution() {
        val c=QualityBindingCore();val owner=Any();val model=Any();val highest=Any()
        c.bind(owner,model,highest)
        val bad=c.begin(owner,Any(),Any());c.abort(owner,bad)
        assertNull(c.choice(owner,null))
        c.bind(owner,model,highest);c.bind(owner,model,null)
        assertNull(c.choice(owner,model));assertTrue(c.snapshot().isEmpty())
    }
    @Test fun deferredSelectionRequiresTheExactCommittedReceiver() {
        val core=QualityBindingCore()
        val controller=Any();val engine=Any();val replacement=Any();val model=Any();val highest=Any()
        val original=core.begin(controller,model,highest)
        assertTrue(core.commit(controller,original,engine))
        assertTrue(core.committed(controller,original))
        assertSame(highest,core.committedChoice(controller,engine,model))
        assertNull(core.committedChoice(controller,replacement,model))
        assertNull(core.committedChoice(controller,engine,Any()))
        val nested=core.begin(controller,model,highest)
        core.bindIfIdle(controller,model,Any())
        assertFalse(core.committed(controller,original))
        assertTrue(core.commit(controller,nested,replacement))
        assertSame(highest,core.committedChoice(controller,replacement,model))
    }
}
