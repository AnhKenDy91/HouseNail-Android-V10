package sk.housenail.manager

/** Identity and issuance checks for the R63/R93 paper assignment contract. */
internal object R93PaperPolicy {
    data class Stock(val code:String,val state:String,val cardId:String?,val createdAt:String?)
    data class Guest(val code:String,val phone:String,val state:String,val phoneVerified:Boolean,
        val registrationSupported:Boolean,val cardId:String?,val createdAt:String?,val name:String?,
        val cycle:Int?,val total:Int?)
    data class Digital(val cardId:String,val createdAt:String,val name:String,val cycle:Int,val total:Int)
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
