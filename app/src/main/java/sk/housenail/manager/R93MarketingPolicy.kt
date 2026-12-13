package sk.housenail.manager

import java.util.UUID
import java.util.Locale

/** Direct port of the iOS R93 HNMarketingRules; all times are Unix milliseconds. */
internal object R93MarketingPolicy {
    const val DAY=86_400_000L
    data class Copy(val title:String,val body:String)
    data class Draft(val id:String,val copy:Map<String,Copy>,val audience:String,val sendAt:Long,val expiresAt:Long)
    data class Status(val version:Int,val deliveryEnabled:Boolean,val eligibleAccounts:Int,val maxRecipients:Int,
        val birthdayAudience:Boolean,val publicOffersEnabled:Boolean,val pushAllHours:Boolean,val pushPerCampaignOnly:Boolean) {
        val valid get()=version==2&&eligibleAccounts>=0&&maxRecipients in 1..5000
    }
    data class Preview(val id:String,val recipientCount:Int,val sendAt:Long,val expiresAt:Long,val previewToken:String,val validUntil:Long,val publicOffer:Boolean)
    data class Receipt(val id:String,val status:String,val expiresAt:Long,val recipients:Int,val publicOffer:Boolean,val pushRequested:Boolean?)
    enum class Mode(val isPublic:Boolean,val sendsPush:Boolean) {
        PUBLIC_ONLY(true,false),PUBLIC_AND_PUSH(true,true),PRIVATE_PUSH(false,true)
    }
    private val general=setOf("all","sk","en","vi")
    fun isUUID(s:String)=runCatching{UUID.fromString(s).toString().equals(s,true)}.getOrDefault(false)
    fun validCopy(raw:Map<String,Copy>):Map<String,Copy>?{
        if(raw.keys.any{it !in setOf("sk","en","vi")})return null
        val copy=linkedMapOf<String,Copy>()
        for(locale in listOf("sk","en","vi")){
            val item=raw[locale]?:Copy("","")
            val title=item.title.trim();val body=item.body.trim()
            if(locale!="sk"&&title.isEmpty()&&body.isEmpty())continue
            if(title.isEmpty()||body.isEmpty()||title.codePointCount(0,title.length)>80||body.codePointCount(0,body.length)>300||
                (title+body).any{it.code<32&&it !in listOf('\t','\n','\r')})return null
            copy[locale]=Copy(title,body)
        }
        return copy
    }
    fun draft(id:String,raw:Map<String,Copy>,audience:String,sendAt:Long,expiresAt:Long,now:Long):Draft?{
        if(!isUUID(id)||(audience !in general&&audience!="birthday7")||sendAt<0||
            (sendAt!=0L&&(sendAt<now-60_000L||sendAt>now+30*DAY))||
            expiresAt<maxOf(now,sendAt)+60_000L||expiresAt>maxOf(now,sendAt)+90*DAY)return null
        return Draft(id.lowercase(Locale.ROOT),validCopy(raw)?:return null,audience,sendAt,expiresAt)
    }
    fun mode(status:Status,audience:String,preview:Preview,sendPush:Boolean):Mode?{
        if(!status.valid||(audience !in general&&(audience!="birthday7"||!status.birthdayAudience)))return null
        if(audience in general&&status.publicOffersEnabled){
            if(!preview.publicOffer)return null
            return if(!sendPush)Mode.PUBLIC_ONLY else if(status.deliveryEnabled)Mode.PUBLIC_AND_PUSH else null
        }
        return if(!preview.publicOffer&&sendPush&&status.deliveryEnabled)Mode.PRIVATE_PUSH else null
    }
    fun canPublish(preview:Preview,max:Int,checked:Long,now:Long,mode:Mode):Boolean =
        now-checked in 0L..59_999L&&isUUID(preview.id)&&isUUID(preview.previewToken)&&preview.validUntil>now&&
            max in 1..5000&&preview.recipientCount>=0&&preview.expiresAt>=maxOf(now,preview.sendAt)+60_000L&&
            preview.publicOffer==mode.isPublic&&(!mode.sendsPush||preview.recipientCount in 1..max)
    fun receiptMatches(receipt:Receipt,preview:Preview,mode:Mode):Boolean =
        receipt.id==preview.id&&receipt.status in setOf("scheduled","active","expired")&&
            receipt.expiresAt==preview.expiresAt&&receipt.recipients==(if(mode.sendsPush)preview.recipientCount else 0)
    // Keep publicity and push consent checks separate from the count expression.
    fun verifiedReceipt(receipt:Receipt,preview:Preview,mode:Mode):Boolean =
        receiptMatches(receipt,preview,mode)&&receipt.publicOffer==mode.isPublic&&
            (!mode.isPublic||receipt.pushRequested==mode.sendsPush)
}
