package sk.housenail.manager

import org.json.JSONObject

/** A public contact or a paper credential is never a verified electronic QR. */
internal object R96MemberQrPolicy {
    fun validCode(code:String?):Boolean = code?.matches(Regex("HN[A-F0-9]{32}"))==true
    fun validMatrix(rows:List<String>?):Boolean {
        val n=rows?.size ?: return false
        return n in 21..177 && (n-21)%4==0 && rows.all{it.length==n && it.all{c->c=='0'||c=='1'}}
    }
    fun sameIssuance(id:String?,issued:String?,code:String?,oldId:String?,oldIssued:String?,oldCode:String?):Boolean =
        !id.isNullOrBlank() && id!="null" && !issued.isNullOrBlank() && issued!="null" &&
            id==oldId && issued==oldIssued && validCode(code) && code==oldCode
    fun matrix(card:JSONObject):List<String>? {
        val raw=card.optJSONArray("qrMatrixV1") ?: return null
        if(raw.length() !in 21..177)return null
        val rows=(0 until raw.length()).map{raw.opt(it) as? String ?: return null}
        return rows.takeIf(::validMatrix)
    }
}
