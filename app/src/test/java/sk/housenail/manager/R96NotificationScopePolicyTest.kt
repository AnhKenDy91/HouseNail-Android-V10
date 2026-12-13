package sk.housenail.manager

import org.junit.Assert.*
import org.junit.Test

class R96NotificationScopePolicyTest {
    @Test fun exactAccountAndRoleRequired(){
        val p=R96NotificationScopePolicy
        val owner=p.digest("owner\na@example.test")
        assertTrue(p.matches(owner,p.digest("owner\na@example.test")))
        assertFalse(p.matches(owner,p.digest("staff\na@example.test")))
        assertFalse(p.matches(owner,p.digest("owner\nb@example.test")))
        assertFalse(p.matches(owner,null))
        assertFalse(p.matches(null,null))
        assertFalse(p.matches("legacy","legacy"))
        assertNull(p.digest("owner\n"))
        assertNull(p.digest("guest\na@example.test"))
    }
}
