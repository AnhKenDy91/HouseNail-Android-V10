package sk.housenail.manager

import org.junit.Assert.*
import org.junit.Test

class R93MarketingPolicyTest {
    private val id="123e4567-e89b-12d3-a456-426614174000"
    private val now=1_800_000_000_000L
    private val status=R93MarketingPolicy.Status(2,true,10,5000,true,true,true,true)
    private fun preview(public:Boolean=true,count:Int=10)=R93MarketingPolicy.Preview(id,count,0,now+R93MarketingPolicy.DAY,id,now+90_000,public)
    @Test fun requiresSlovakAndCompleteOptionalTranslations(){
        val copy=mapOf("sk" to R93MarketingPolicy.Copy(" Ponuka "," Text "))
        assertEquals("Ponuka",R93MarketingPolicy.validCopy(copy)?.get("sk")?.title)
        assertNull(R93MarketingPolicy.validCopy(copy+("vi" to R93MarketingPolicy.Copy("","Nội dung"))))
        assertNull(R93MarketingPolicy.validCopy(mapOf("en" to R93MarketingPolicy.Copy("A","B"))))
        assertNotNull(R93MarketingPolicy.draft(id,copy,"all",0,now+R93MarketingPolicy.DAY,now))
        assertNull(R93MarketingPolicy.draft(id,copy,"all",now+31*R93MarketingPolicy.DAY,now+32*R93MarketingPolicy.DAY,now))
    }
    @Test fun publicAndPushAreNotInterchangeable(){
        assertEquals(R93MarketingPolicy.Mode.PUBLIC_ONLY,R93MarketingPolicy.mode(status,"all",preview(),false))
        assertEquals(R93MarketingPolicy.Mode.PUBLIC_AND_PUSH,R93MarketingPolicy.mode(status,"all",preview(),true))
        assertNull(R93MarketingPolicy.mode(status.copy(deliveryEnabled=false),"all",preview(),true))
        assertNull(R93MarketingPolicy.mode(status,"all",preview(false),true))
        assertEquals(R93MarketingPolicy.Mode.PRIVATE_PUSH,R93MarketingPolicy.mode(status,"birthday7",preview(false),true))
    }
    @Test fun expiryAndReceiptAreStrict(){
        val p=preview()
        assertTrue(R93MarketingPolicy.canPublish(p,5000,now,now+59_999,R93MarketingPolicy.Mode.PUBLIC_AND_PUSH))
        assertFalse(R93MarketingPolicy.canPublish(p,5000,now,now+60_000,R93MarketingPolicy.Mode.PUBLIC_AND_PUSH))
        assertFalse(R93MarketingPolicy.canPublish(preview(count=0),5000,now,now,R93MarketingPolicy.Mode.PUBLIC_AND_PUSH))
        assertTrue(R93MarketingPolicy.canPublish(preview(count=0),5000,now,now,R93MarketingPolicy.Mode.PUBLIC_ONLY))
        val receipt=R93MarketingPolicy.Receipt(id,"active",p.expiresAt,10,true,true)
        assertTrue(R93MarketingPolicy.verifiedReceipt(receipt,p,R93MarketingPolicy.Mode.PUBLIC_AND_PUSH))
        assertFalse(R93MarketingPolicy.verifiedReceipt(receipt.copy(pushRequested=false),p,R93MarketingPolicy.Mode.PUBLIC_AND_PUSH))
    }
}
