package sk.housenail.manager

/** Identity and issuance checks for the R63/R93 paper assignment contract. */
internal object R93PaperPolicy {
    data class Stock(val code:String,val state:String,val cardId:String?,val createdAt:String?)
    data class IssuedPaper(val paper:String,val cardId:String,val createdAt:String)
    enum class ScanRoute { ASSIGN, REREAD_ACTIVE, BLOCK }
    fun issued(stock:Stock?,paper:String):IssuedPaper?{
        if(stock==null||stock.code!=paper||Manager128Policy.paperCode(paper)!=paper||stock.state!="active"||
            !validIdentity(stock.cardId)||!validIdentity(stock.createdAt))return null
        return IssuedPaper(paper,checkNotNull(stock.cardId),checkNotNull(stock.createdAt))
    }
    fun matchesIssued(expected:IssuedPaper,paper:String,cardId:String?,createdAt:String?):Boolean =
        Manager128Policy.paperCode(paper)==paper&&expected.paper==paper&&
            validIdentity(cardId)&&validIdentity(createdAt)&&expected.cardId==cardId&&expected.createdAt==createdAt
    fun scanRoute(stock:Stock,paper:String,expected:IssuedPaper?):ScanRoute{
        if(unused(stock,paper)&&expected==null)return ScanRoute.ASSIGN
        val active=issued(stock,paper)
        if(active!=null&&(expected==null||expected==active))return ScanRoute.REREAD_ACTIVE
        return ScanRoute.BLOCK
    }
    data class Guest(val code:String,val phone:String,val state:String,val phoneVerified:Boolean,
        val registrationSupported:Boolean,val cardId:String?,val createdAt:String?,val name:String?,
        val cycle:Int?,val total:Int?)
    data class Digital(val cardId:String,val createdAt:String,val name:String,val cycle:Int,val total:Int)
    data class LinkState(val cardId:String,val createdAt:String,val locked:Boolean,val active:String?,val retiredCount:Int)
    fun canAttach(s:LinkState,code:String)=!s.locked&&s.active==null&&Manager128Policy.paperCode(code)==code
    fun canRevoke(s:LinkState,owner:Boolean,reason:String)=owner&&s.active!=null&&Manager128Policy.paperCode(s.active)==s.active&&reason.trim().isNotEmpty()&&reason.trim().length<=500
    fun transition(before:LinkState,after:LinkState,code:String,revoke:Boolean):Boolean=
        after.cardId==before.cardId&&after.createdAt==before.createdAt&&after.locked==before.locked&&
            (if(revoke)before.active==code&&after.active==null&&after.retiredCount>before.retiredCount
             else before.active==null&&!after.locked&&after.active==code&&after.retiredCount==before.retiredCount)
    fun validIdentity(s:String?)=s!=null&&s.isNotBlank()&&s!="null"
    fun validName(s:String)=s.trim().let{it.codePointCount(0,it.length) in 2..80}
    fun unused(stock:Stock?,code:String)=stock!=null&&stock.code==code&&stock.state=="unused"&&Manager128Policy.paperCode(code)==code
    fun guestAllowed(g:Guest,code:String,phone:String):Boolean{
        if(g.code!=code||g.phone!=phone||g.phoneVerified)return false
        return when(g.state){
            "new"->g.cardId==null&&g.createdAt==null
            "existing"->validIdentity(g.cardId)&&validIdentity(g.createdAt)&&!g.name.isNullOrBlank()&&g.cycle!=null&&g.cycle in 0..5&&g.total!=null&&g.total>=g.cycle
            else->false
        }
    }
    fun guestReceipt(g:Guest,cardId:String,createdAt:String,active:String?,locked:Boolean,phoneVerified:Boolean,activation:String,version:Int):Boolean=
        version==1&&activation=="guest"&&!locked&&!phoneVerified&&active==g.code&&validIdentity(createdAt)&&
        cardId==(g.cardId?:g.phone)&&(g.createdAt==null||g.createdAt==createdAt)
    fun attachReceipt(d:Digital,code:String,cardId:String,createdAt:String,active:String?,locked:Boolean):Boolean=
        !locked&&cardId==d.cardId&&createdAt==d.createdAt&&active==code
}
