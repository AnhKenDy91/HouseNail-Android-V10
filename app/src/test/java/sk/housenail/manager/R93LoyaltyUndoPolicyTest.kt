package sk.housenail.manager

import org.junit.Assert.*
import org.junit.Test

class R93LoyaltyUndoPolicyTest {
    private val b=R93LoyaltyUndoPolicy.Balance("card","issued",9,3,1,false)
    private val p=R93LoyaltyUndoPolicy.Preview("token","2026-12-13T10:00:00Z","booking",3,9,3,1,false)
    @Test fun ordinaryUndoRequiresExactSnapshotAndReason(){
        assertTrue(R93LoyaltyUndoPolicy.canUndo(b,p,true,2,"Mistake",false))
        assertFalse(R93LoyaltyUndoPolicy.canUndo(b,p,true,4,"Mistake",false))
        assertFalse(R93LoyaltyUndoPolicy.canUndo(b,p,true,2," ",false))
        assertFalse(R93LoyaltyUndoPolicy.matches(b.copy(total=10),p,true))
        assertFalse(R93LoyaltyUndoPolicy.matches(b.copy(locked=true),p,true))
        assertFalse(R93LoyaltyUndoPolicy.matches(b,p.copy(maxCount=5),true))
        val r=R93LoyaltyUndoPolicy.Receipt("card","issued",7,1,1,2)
        assertTrue(R93LoyaltyUndoPolicy.receipt(b,p,r,2))
        assertFalse(R93LoyaltyUndoPolicy.receipt(b,p,r.copy(issued="new"),2))
    }
    @Test fun rewardCorrectionRequiresOwnerAndNoDiscount(){
        val boundary=b.copy(total=6,cycle=0)
        val q=p.copy(maxCount=1,total=6,cycle=0,correction=true)
        assertFalse(R93LoyaltyUndoPolicy.canUndo(boundary,q,true,1,"Mistake",true))
        assertFalse(R93LoyaltyUndoPolicy.canUndo(boundary,q,false,1,"Mistake",false))
        assertTrue(R93LoyaltyUndoPolicy.canUndo(boundary,q,false,1,"Mistake",true))
        assertTrue(R93LoyaltyUndoPolicy.receipt(boundary,q,R93LoyaltyUndoPolicy.Receipt("card","issued",5,5,0,1),1))
    }
}
