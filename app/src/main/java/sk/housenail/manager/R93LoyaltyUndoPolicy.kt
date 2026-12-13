package sk.housenail.manager

/** Strict, testable R93 undo contract. Correction is only for the reward boundary. */
internal object R93LoyaltyUndoPolicy {
    data class Balance(val cardId:String,val issued:String,val total:Int,val cycle:Int,val rewards:Int,val locked:Boolean) {
        val valid get()=cardId.isNotBlank()&&cardId!="null"&&issued.isNotBlank()&&issued!="null"&&total>=0&&cycle in 0..5&&rewards>=0&&total>=cycle
    }
    data class Preview(val token:String,val at:String,val source:String,val maxCount:Int,val total:Int,val cycle:Int,val rewards:Int,val correction:Boolean)
    data class Receipt(val cardId:String,val issued:String,val total:Int,val cycle:Int,val rewards:Int,val removed:Int)
    fun eligible(b:Balance,staff:Boolean)=b.valid&&!b.locked&&b.total>0&&(b.cycle>0||(!staff&&b.rewards>0))
    fun matches(b:Balance,p:Preview,staff:Boolean):Boolean=
        eligible(b,staff)&&p.token.isNotBlank()&&p.token.length<=2048&&p.at.isNotBlank()&&
        p.maxCount in 1..5&&p.total==b.total&&p.cycle==b.cycle&&p.rewards==b.rewards&&p.correction==(b.cycle==0)&&
        (if(p.correction)b.rewards>0 else p.maxCount<=b.cycle&&p.maxCount<=b.total)
    fun canUndo(b:Balance,p:Preview,staff:Boolean,amount:Int,reason:String,noDiscount:Boolean)=
        matches(b,p,staff)&&amount in 1..p.maxCount&&amount<=b.total&&reason.trim().isNotEmpty()&&reason.trim().length<=500&&
        (!p.correction||(!staff&&amount==1&&noDiscount))
    fun receipt(b:Balance,p:Preview,r:Receipt,amount:Int):Boolean=
        r.cardId==b.cardId&&r.issued==b.issued&&r.removed==amount&&r.total==b.total-amount&&
        r.cycle==(if(p.correction)5 else b.cycle-amount)&&r.rewards==b.rewards-(if(p.correction)1 else 0)
}
