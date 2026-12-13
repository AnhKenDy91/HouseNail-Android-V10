package sk.housenail.manager

import org.junit.Assert.*
import org.junit.Test

class R96CustomerHistoryPolicyTest {
    private val p=R96CustomerHistoryPolicy
    @Test fun exactPhoneAndPageRequired(){
        assertTrue(p.validPage(2,2,"+421901234567","0901234567",true))
        assertFalse(p.validPage(2,1,"0901234567","0901234567",false))
        assertFalse(p.validPage(2,2,"0901234567","0901234568",false))
        assertFalse(p.validPage(21,21,"0901234567","0901234567",false))
        assertFalse(p.validPage(1,1,"0901234567","0901234567",null))
        assertNull(p.slot("HNP"+"A".repeat(32)))
    }
    @Test fun duplicateMalformedAndOversizedHistoryIsRejected(){
        assertTrue(p.validRows(listOf("a","b"),listOf("2026-12-13","2024-02-29")))
        assertFalse(p.validRows(listOf("a","a"),listOf("2026-12-13","2024-02-29")))
        assertFalse(p.validRows(listOf("a"),listOf("2026-02-29")))
        assertFalse(p.validRows(listOf(""),listOf("2026-12-13")))
        assertFalse(p.validRows(List(1001){it.toString()},List(1001){"2026-12-13"}))
    }
}
