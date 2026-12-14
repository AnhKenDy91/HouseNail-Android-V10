package sk.housenail.manager

import org.junit.Assert.*
import org.junit.Test
import org.json.JSONObject

class R108IntegrityAuditTest {
    private fun row(status:String,count:Int?,truncated:Boolean=false)=R93HealthPolicy.Check("loyaltyBalance",status,count,truncated)
    private fun audit(vararg checks:R93HealthPolicy.Check,complete:Boolean=true,review:Boolean=false)=
        R93HealthPolicy.Audit("14/12/2026",complete,review,checks.toList())

    @Test fun onlyCompleteUnambiguousAuditCanBeClear(){
        assertTrue(audit(row("clear",0)).allChecksClear)
        assertFalse(audit(row("clear",0),complete=false).allChecksClear)
        assertFalse(audit(row("clear",0,true)).allChecksClear)
        assertFalse(audit(row("unknown",null)).allChecksClear)
        assertFalse(audit(row("clear",null)).allChecksClear)
        assertFalse(audit().allChecksClear)
    }
    @Test fun perRuleFindingsOverrideInconsistentAggregate(){
        assertTrue(audit(row("review",2)).reviewNeeded)
        assertTrue(audit(row("clear",1)).reviewNeeded)
        assertTrue(audit(row("review",null)).reviewNeeded)
        assertFalse(audit(row("review",2)).allChecksClear)
        assertTrue(audit(row("clear",0),review=true).reviewNeeded)
    }
    @Test fun invalidAuditPayloadIsRejected(){
        val payload=JSONObject("""{"protocol":1,"readOnly":true,"checkedAt":"2026-12-14T07:00:00Z","complete":true,"requiresReview":false,"checks":[{"id":"loyaltyBalance","status":"clear","count":-1,"truncated":false}]}""")
        assertTrue(runCatching{R93HealthPolicy.audit(payload)}.isFailure)
        payload.getJSONArray("checks").getJSONObject(0).put("count",0)
        assertTrue(R93HealthPolicy.audit(payload).allChecksClear)
        payload.put("checkedAt","invalid")
        assertTrue(runCatching{R93HealthPolicy.audit(payload)}.isFailure)
    }
}
