package sk.housenail.manager

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.time.LocalDate

/** Account-bound, bounded, encrypted observations for the no-FCM fallback.
 * Never interprets a missing, inaccessible or out-of-range booking as canceled. */
internal object R93NoticeBaseline {
    private const val ALIAS="hn.manager.notice.baseline.v1"
    private const val MAX=2000
    private const val AGE=7L*24*60*60*1000
    private fun file(c:Context)=File(c.noBackupFilesDir,"hn_notice_baseline_v1.bin")
    private fun row(j:JSONObject):R93BookingNoticeDiff.Row{
        val id=j.getString("id")
        val version=j.get("version") as? Number?:error("Invalid version")
        val n=version.toLong()
        require(id.isNotBlank()&&id.length<=120&&n>=0&&version.toDouble()==n.toDouble())
        val day=j.getString("date");require(LocalDate.parse(day).toString()==day)
        val time=j.getString("time");val end=j.optString("endTime")
        require(time.matches(Regex("(?:[01][0-9]|2[0-3]):[0-5][0-9]"))&&
            (end.isEmpty()||end.matches(Regex("(?:[01][0-9]|2[0-3]):[0-5][0-9]"))))
        val status=j.getString("status");require(status.length in 1..40)
        return R93BookingNoticeDiff.Row(id,n,day,time,end,status)
    }
    private fun json(r:R93BookingNoticeDiff.Row)=JSONObject().put("id",r.id).put("version",r.version)
        .put("date",r.date).put("time",r.time).put("endTime",r.end).put("status",r.status)
    @Synchronized fun observe(c:Context,ticket:HNNativeSession.Ticket,rows:JSONArray):List<R93BookingNoticeDiff.Change>{
        val identity=HNNativeSession.verifiedScope(ticket)?:return emptyList()
        if(!HNNativeSession.isCurrent(ticket)||rows.length()>MAX)return emptyList()
        val current=runCatching{List(rows.length()){i->
            val value=rows.getJSONObject(i)
            if(value.isNull("version"))null else row(value)
        }.filterNotNull()}.getOrNull()?:return emptyList()
        if(current.map{it.id}.distinct().size!=current.size)return emptyList()
        val now=System.currentTimeMillis()
        val previous=runCatching{
            val data=HNSealedFiles.read(file(c),ALIAS,identity)?:return@runCatching emptyList<R93BookingNoticeDiff.Row>()
            val obj=JSONObject(String(data,Charsets.UTF_8));require(obj.getInt("version")==1)
            val a=obj.getJSONArray("rows");require(a.length()<=MAX)
            if(now-obj.getLong("at") !in 0L until AGE)return@runCatching emptyList<R93BookingNoticeDiff.Row>()
            List(a.length()){row(a.getJSONObject(it))}
        }.getOrDefault(emptyList())
        val old=previous.associateBy{it.id}
        // Retain a newer previous observation if an overlapping read is stale.
        val next=current.map{r->old[r.id]?.takeIf{it.version>r.version}?:r}
        val changes=R93BookingNoticeDiff.diff(previous,next)
        if(!HNNativeSession.isCurrent(ticket)||HNNativeSession.verifiedScope(ticket)!=identity)return emptyList()
        try{
            val values=JSONArray();next.forEach{values.put(json(it))}
            val raw=JSONObject().put("version",1).put("at",now).put("rows",values).toString().toByteArray(Charsets.UTF_8)
            HNSealedFiles.write(file(c),ALIAS,identity,raw)
        }catch(_:Exception){return emptyList()}
        return changes
    }
    @Synchronized fun clear(c:Context){
        HNSealedFiles.erase(file(c));runCatching{HNSealedFiles.destroyKey(ALIAS)}
    }
}
