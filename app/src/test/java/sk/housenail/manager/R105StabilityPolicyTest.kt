package sk.housenail.manager

import org.junit.Assert.*
import org.junit.Test

class R105StabilityPolicyTest {
    @Test fun exactPaperIdentity() {
        fun match(code:String="paper",state:String="active",id:String="member",issuance:String="issued",
                  locked:Boolean=false,linkedAt:String="issued",name:String="Guest",expected:String?="issued",
                  newGuest:String?=null)=R105PaperRecoveryPolicy.matches("paper","member",expected,newGuest,
            code,state,id,issuance,"paper",id,issuance,locked,linkedAt,name)
        assertTrue(match())
        assertFalse(match(code="other"))
        assertFalse(match(state="retired"))
        assertFalse(match(id="other"))
        assertFalse(match(issuance="other"))
        assertFalse(match(locked=true))
        assertTrue(match(expected=null,newGuest="Guest"))
        assertFalse(match(expected=null,newGuest="Guest",linkedAt="later"))
        assertFalse(match(expected=null,newGuest="Guest",name="Other"))
    }
    @Test fun retriesOnlyTransientReportReads() {
        assertTrue(R105ReportRetry.permits("REPORT_SYNC_WARMING",503))
        assertTrue(R105ReportRetry.permits("REPORT_SYNC_CHANGED",409))
        assertFalse(R105ReportRetry.permits("REPORT_SCHEMA_INCOMPLETE",503))
        assertFalse(R105ReportRetry.permits("REPORT_SYNC_WARMING",401))
    }
    @Test fun outcomeIsNotMisrepresented() {
        assertEquals(R105FeedbackKind.Success,R105FeedbackKind.classify("Đã cộng 1 lượt."))
        assertEquals(R105FeedbackKind.Warning,R105FeedbackKind.classify("Chưa xác nhận được thao tác."))
        assertEquals(R105FeedbackKind.Error,R105FeedbackKind.classify("Không tải được lịch."))
        assertEquals(R105FeedbackKind.Information,R105FeedbackKind.classify("Đã cộng 1 lượt nhưng chưa xác nhận."))
    }
}
