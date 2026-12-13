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
    @Test fun onlyTransientFailureOfSameScopeCanKeepReadOnlyPreview() {
        val p=R96ReadFreshness
        assertTrue(p.retainTransportFailure(true,true))
        assertFalse(p.retainTransportFailure(false,true))
        assertFalse(p.retainTransportFailure(true,false))
    }
}
