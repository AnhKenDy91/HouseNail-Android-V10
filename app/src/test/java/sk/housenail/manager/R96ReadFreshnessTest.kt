package sk.housenail.manager

import org.junit.Assert.*
import org.junit.Test

class R96ReadFreshnessTest {
    @Test fun ageAndConnectionAreIndependentOfDisplayRetention() {
        val p=R96ReadFreshness
        assertTrue(p.current(true,2,2,100,60100,60000,false))
        assertFalse(p.current(true,2,2,100,60101,60000,false))
        assertFalse(p.current(true,2,3,100,101,60000,false))
        assertFalse(p.current(false,2,2,100,101,60000,false))
        assertFalse(p.current(true,2,2,100,101,60000,true))
        assertFalse(p.current(true,2,2,100,99,60000,false))
        assertFalse(p.current(true,2,2,-1,101,60000,false))
        assertFalse(p.current(true,2,2,100,101,0,false))
    }
    @Test fun retiredRequestsCannotResetNewGeneration() {
        val p=R96ReadFreshness
        assertTrue(p.currentAttempt(2,2,7,7))
        assertFalse(p.currentAttempt(1,2,7,7))
        assertFalse(p.currentAttempt(2,2,6,7))
    }
    @Test fun emptyDeltaRequiresFullConfirmation() {
        val p=R96ReadFreshness
        assertTrue(p.needsFullCatalogConfirmation(0,false))
        assertFalse(p.needsFullCatalogConfirmation(0,true))
        assertFalse(p.needsFullCatalogConfirmation(1,false))
    }
    @Test fun usageReadsHaveBoundedFallbackAndBackoff() {
        val p=R96ReadFreshness
        assertTrue(p.usageRefreshDue(-1,0,false,false))
        assertFalse(p.usageRefreshDue(100,5099,true,false))
        assertTrue(p.usageRefreshDue(100,5100,true,false))
        assertFalse(p.usageRefreshDue(100,120099,false,false))
        assertTrue(p.usageRefreshDue(100,120100,false,false))
        assertFalse(p.usageRefreshDue(100,30099,true,true))
        assertTrue(p.usageRefreshDue(100,30100,true,true))
    }
    @Test fun onlyTransientFailureOfSameScopeCanKeepReadOnlyPreview() {
        val p=R96ReadFreshness
        assertTrue(p.retainTransportFailure(true,true))
        assertFalse(p.retainTransportFailure(false,true))
        assertFalse(p.retainTransportFailure(true,false))
    }
}
