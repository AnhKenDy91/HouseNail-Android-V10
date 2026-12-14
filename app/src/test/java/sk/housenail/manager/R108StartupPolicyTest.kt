package sk.housenail.manager

import org.junit.Assert.*
import org.junit.Test

class R108StartupPolicyTest {
    @Test fun startupDoesNotOverlapAccountOperations(){
        assertTrue(R108StartupPolicy.canVerify(false,false,false))
        assertFalse(R108StartupPolicy.canVerify(true,false,false))
        assertFalse(R108StartupPolicy.canVerify(false,true,false))
        assertFalse(R108StartupPolicy.canVerify(false,false,true))
    }
    @Test fun retryRequiresNetworkAndElapsedCooldownAndNoOfflineView(){
        fun allowed(pending:Boolean=true,online:Boolean=true,authenticated:Boolean=false,
                    login:Boolean=false,busy:Boolean=false,offline:Boolean=false,now:Long=30000L)=
            R108StartupPolicy.shouldRetry(pending,online,authenticated,login,busy,offline,now,30000L)
        assertTrue(allowed())
        assertFalse(allowed(pending=false))
        assertFalse(allowed(online=false))
        assertFalse(allowed(authenticated=true))
        assertFalse(allowed(login=true))
        assertFalse(allowed(busy=true))
        assertFalse(allowed(offline=true))
        assertFalse(allowed(now=29999L))
    }
    @Test fun diagnosticNeverIncludesExceptionMessage(){
        val e=IllegalStateException("private test text",IllegalArgumentException("another private value"))
        val trace=R108StartupPolicy.sanitizedTrace(e)
        assertTrue(trace.contains("IllegalStateException"))
        assertTrue(trace.contains("IllegalArgumentException"))
        assertFalse(trace.contains("private test text"))
        assertFalse(trace.contains("another private value"))
        assertTrue(trace.length<=7000)
    }
}
