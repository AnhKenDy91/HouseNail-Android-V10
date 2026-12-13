package sk.housenail.manager

import org.junit.Assert.*
import org.junit.Test

class R93PaperPolicyTest {
    private val paper="HNP"+"A".repeat(32)
    private val phone="0901234567"
    private val guest=R93PaperPolicy.Guest(paper,phone,"new",false,true,null,null,null,null,null)
    @Test fun unusedAndNewGuestAreStrict(){
        assertTrue(R93PaperPolicy.unused(R93PaperPolicy.Stock(paper,"unused",null,null),paper))
        assertFalse(R93PaperPolicy.unused(R93PaperPolicy.Stock(paper,"retired",null,null),paper))
        assertTrue(R93PaperPolicy.guestAllowed(guest,paper,phone))
        assertFalse(R93PaperPolicy.guestAllowed(guest.copy(phoneVerified=true),paper,phone))
        assertFalse(R93PaperPolicy.guestAllowed(guest.copy(cardId=phone),paper,phone))
        assertFalse(R93PaperPolicy.guestAllowed(guest.copy(state="account"),paper,phone))
    }
    @Test fun existingCardPreservesIssuance(){
        val old=guest.copy(state="existing",cardId=phone,createdAt="old",name="Guest",cycle=3,total=9)
        assertTrue(R93PaperPolicy.guestAllowed(old,paper,phone))
        assertFalse(R93PaperPolicy.guestAllowed(old.copy(total=2),paper,phone))
        assertTrue(R93PaperPolicy.guestReceipt(old,phone,"old",paper,false,false,"guest",1))
        assertFalse(R93PaperPolicy.guestReceipt(old,phone,"new",paper,false,false,"guest",1))
        assertFalse(R93PaperPolicy.guestReceipt(old,phone,"old",paper,true,false,"guest",1))
    }
    @Test fun paperLifecycleDoesNotReplaceActiveQr(){
        val unlinked=R93PaperPolicy.LinkState(phone,"issued",false,null,2)
        val linked=unlinked.copy(active=paper)
        assertTrue(R93PaperPolicy.canAttach(unlinked,paper))
        assertFalse(R93PaperPolicy.canAttach(linked,paper))
        assertFalse(R93PaperPolicy.canAttach(unlinked.copy(locked=true),paper))
        assertFalse(R93PaperPolicy.canRevoke(linked,false,"Lost"))
        assertFalse(R93PaperPolicy.canRevoke(linked,true," "))
        assertTrue(R93PaperPolicy.canRevoke(linked,true,"Lost"))
        assertTrue(R93PaperPolicy.transition(unlinked,linked,paper,false))
        assertTrue(R93PaperPolicy.transition(linked,unlinked.copy(retiredCount=3),paper,true))
        assertFalse(R93PaperPolicy.transition(linked,unlinked,paper,true))
        assertFalse(R93PaperPolicy.transition(unlinked,linked.copy(createdAt="other"),paper,false))
    }
}
