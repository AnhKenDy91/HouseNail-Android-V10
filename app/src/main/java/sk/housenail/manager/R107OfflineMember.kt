package sk.housenail.manager

import org.json.JSONObject
import java.text.Normalizer
import java.util.Locale

/** Explicit allowlist for display-only customer snapshots. No QR, card ID or raw phone. */
internal object R107OfflineMember {
    fun nonnegative(j:JSONObject,key:String):Int?{
        val n=j.opt(key) as? Number?:return null
        val v=n.toLong()
        return v.takeIf{it in 0..Int.MAX_VALUE.toLong()&&n.toDouble()==it.toDouble()}?.toInt()
    }
    fun normalized(raw:String)=Normalizer.normalize(raw,Normalizer.Form.NFD)
        .replace(Regex("\\p{M}+"),"").lowercase(Locale.ROOT).replace('đ','d').trim()
    fun matches(name:String,last4:String,query:String):Boolean {
        val q=normalized(query)
        if(q.isBlank())return true
        if(normalized(name).contains(q))return true
        return q.length in 3..4&&q.all{it in '0'..'9'}&&last4.matches(Regex("[0-9]{4}"))&&last4.contains(q)
    }
    fun project(row:JSONObject,history:(String)->String?):JSONObject {
        val result=JSONObject().put("name",row.optString("name").take(160))
        // cycleVisits, not the cumulative points field, is the current 0–6 loyalty cycle.
        val cycle=nonnegative(row,"cycleVisits")?.takeIf{it<=6}
        cycle?.let{result.put("cycleVisits",it)}
        listOf("totalVisits","rewardsRedeemed").forEach{k->nonnegative(row,k)?.let{result.put(k,it)}}
        (row.opt("vipTier") as? String)?.takeIf{it in listOf("standard","silver","gold","vip")}?.let{result.put("tier",it)}
        (row.opt("lockStatus") as? String)?.takeIf{it in listOf("locked","active")}?.let{result.put("lockStatus",it)}
        val phones=listOf("contactPhone","profilePhone","cardId").mapNotNull{R96CustomerHistoryPolicy.key(row.opt(it) as? String)}.distinct()
        val last4=(row.opt("phoneLast4") as? String)?.takeIf{it.matches(Regex("[0-9]{4}"))}
            ?:phones.firstOrNull()?.takeLast(4)
        last4?.let{result.put("last4",it)}
        // Conflicting phone fields are ambiguous: don't offer a direct history link.
        phones.singleOrNull()?.let{history(it)}?.takeIf{R107OfflineCatalog.historyRef(it)}?.let{result.put("historyRef",it)}
        return result
    }
    fun cycle(row:JSONObject):String = nonnegative(row,"cycleVisits")?.takeIf{it<=6}?.let{"$it/6"}?:"—"
    fun tier(row:JSONObject):String {
        val known=row.optString("tier")
        val key=known.takeIf{it in listOf("standard","silver","gold","vip")}?:nonnegative(row,"totalVisits")?.let{
            when(it){in 0..4->"standard";in 5..14->"silver";in 15..29->"gold";else->"vip"}
        }
        return when(key){"standard"->"Thường";"silver"->"Trung bình";"gold"->"Cao";"vip"->"VIP";else->"—"}
    }
}
