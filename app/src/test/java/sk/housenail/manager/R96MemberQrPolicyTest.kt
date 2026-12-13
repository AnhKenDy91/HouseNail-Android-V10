package sk.housenail.manager

import org.junit.Assert.*
import org.junit.Test

class R96MemberQrPolicyTest {
    private val p=R96MemberQrPolicy
    private val code="HN"+"A".repeat(32)
    @Test fun onlyElectronicServerCodeIsValid() {
        assertTrue(p.validCode(code))
        assertFalse(p.validCode("0901234567"))
        assertFalse(p.validCode("HNP"+"A".repeat(32)))
        assertFalse(p.validCode("HN"+"a".repeat(32)))
        assertFalse(p.validCode(null))
    }
    @Test fun matrixRequiresSquareBinaryQrDimensions() {
        assertTrue(p.validMatrix(List(21){"0".repeat(21)}))
        assertTrue(p.validMatrix(List(177){"1".repeat(177)}))
        assertFalse(p.validMatrix(List(22){"0".repeat(22)}))
        assertFalse(p.validMatrix(List(21){"2".repeat(21)}))
        assertFalse(p.validMatrix(List(21){"0".repeat(20)}))
        assertFalse(p.validMatrix(null))
    }
    @Test fun matrixCanOnlyBeRetainedForExactIssuanceAndCode() {
        assertTrue(p.sameIssuance("a","2026",code,"a","2026",code))
        assertFalse(p.sameIssuance("a","2026",code,"a","2025",code))
        assertFalse(p.sameIssuance("a","2026",code,"b","2026",code))
        assertFalse(p.sameIssuance("a","2026",code,"a","2026","HN"+"B".repeat(32)))
        assertFalse(p.sameIssuance("a",null,code,"a",null,code))
    }
}
