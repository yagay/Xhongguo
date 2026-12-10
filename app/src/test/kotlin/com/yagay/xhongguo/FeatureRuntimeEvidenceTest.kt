package com.yagay.xhongguo
import com.yagay.xhongguo.FeatureTrace.Stage
import com.yagay.xhongguo.FeatureAvailabilityPolicy.State
import org.junit.Assert.assertEquals
import org.junit.Test

class FeatureRuntimeEvidenceTest {
    @Test fun registrationIsNotExecution() {
        assertEquals(State.READY,FeatureRuntimeEvidence.classify(setOf(Stage.REGISTERED)).state)
        assertEquals(State.TRIGGERED,FeatureRuntimeEvidence.classify(setOf(Stage.REGISTERED,Stage.TRIGGERED)).state)
        assertEquals(State.VERIFIED,FeatureRuntimeEvidence.classify(setOf(Stage.APPLIED)).state)
    }
    @Test fun errorsAndMissingAreNotMaskedByApplied() {
        assertEquals(State.PARTIAL,FeatureRuntimeEvidence.classify(setOf(Stage.APPLIED,Stage.ERROR)).state)
        assertEquals(State.PARTIAL,FeatureRuntimeEvidence.classify(setOf(Stage.APPLIED,Stage.MISSING)).state)
        assertEquals(State.ERROR,FeatureRuntimeEvidence.classify(setOf(Stage.ERROR)).state)
    }
    @Test fun historicalExecutionSurvivesRegistrationButNotFailure() {
        val verified=FeatureRuntimeEvidence.classify(setOf(Stage.APPLIED))
        val registered=FeatureRuntimeEvidence.classify(setOf(Stage.REGISTERED))
        val failure=FeatureRuntimeEvidence.classify(setOf(Stage.ERROR))
        assertEquals(verified,FeatureRuntimeEvidence.merge(verified,registered))
        assertEquals(failure,FeatureRuntimeEvidence.merge(verified,failure))
        assertEquals(State.PARTIAL,FeatureAvailabilityPolicy.inherited(verified).state)
    }
}
