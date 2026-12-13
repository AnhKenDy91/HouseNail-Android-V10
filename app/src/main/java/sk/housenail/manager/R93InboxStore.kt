package sk.housenail.manager

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.security.MessageDigest
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.format.DateTimeFormatter
import java.util.Locale

/** Device-local inbox fallback; NOT the server APNs inbox. Only verified booking events enter it. */
internal object R93InboxStore {
    private const val ALIAS="hn.manager.local.inbox.v1"
    private const val MAX=300
    private const val AGE=30L*24*60*60*1000
    private val changes=MutableStateFlow(0L)
    val revision=changes.asStateFlow()
    data class Notice(val id:String,val event:String,val bookingId:String,val bookingDate:String,val bookingTime:String,
        val source:String,val receivedAt:Long,val read:Boolean){
        val title get()=when(event){"new"->"Lịch hẹn mới";"move"->"Khách đổi lịch";else->"Lịch hẹn đã hủy"}
        val sourceLabel get()=when(source){
            "customer_ios"->"App khách · iOS";"customer_android"->"App khách · Android";"customer_web"->"Website khách"
            "manager_app"->"App quản lý";"manager_web"->"Website quản trị";else->"Chưa xác định nguồn"
        }
    }
    private fun hash(value:String)=MessageDigest.getInstance("SHA-256").digest(value.toByteArray(Charsets.UTF_8))
        .joinToString(""){String.format(Locale.ROOT,"%02x",it.toInt() and 255)}
    private fun file(context:Context)=File(context.noBackupFilesDir,"hn_local_inbox_v1.bin")
    private fun identity(t:HNNativeSession.Ticket)=HNNativeSession.verifiedScope(t)?.takeIf{HNNativeSession.isCurrent(t)}
    private fun validDay(value:String)=runCatching{LocalDate.parse(value).toString()==value}.getOrDefault(false)
    private fun validTime(value:String)=value.matches(Regex("(?:[01][0-9]|2[0-3]):[0-5][0-9]"))
    private fun decode(j:JSONObject):Notice{
        val n=Notice(j.getString("id"),j.getString("event"),j.getString("bookingId"),j.getString("bookingDate"),
            j.getString("bookingTime"),j.getString("source"),j.getLong("receivedAt"),j.get("read") as Boolean)
        require(n.id.matches(Regex("[0-9a-f]{64}"))&&n.event in setOf("new","move","cancel")&&n.bookingId.isNotBlank()&&n.bookingId.length<=120&&validDay(n.bookingDate)&&validTime(n.bookingTime))
        return n
    }
    private fun load(context:Context,scope:String):List<Notice>{
        val bytes=HNSealedFiles.read(file(context),ALIAS,hash(scope))?:return emptyList()
        val j=JSONObject(String(bytes,Charsets.UTF_8));require(j.getInt("version")==1)
        val rows=j.getJSONArray("items");require(rows.length()<=MAX)
        val now=System.currentTimeMillis()
        return List(rows.length()){decode(rows.getJSONObject(it))}.also{require(it.map{r->r.id}.distinct().size==it.size)}
            .filter{now-it.receivedAt in 0 until AGE}.sortedByDescending{it.receivedAt}
    }
    private fun save(context:Context,t:HNNativeSession.Ticket,scope:String,rows:List<Notice>){
        check(identity(t)==scope)
        val values=JSONArray()
        rows.take(MAX).forEach{n->values.put(JSONObject().put("id",n.id).put("event",n.event).put("bookingId",n.bookingId)
            .put("bookingDate",n.bookingDate).put("bookingTime",n.bookingTime).put("source",n.source)
            .put("receivedAt",n.receivedAt).put("read",n.read))}
        HNSealedFiles.write(file(context),ALIAS,hash(scope),JSONObject().put("version",1).put("items",values).toString().toByteArray(Charsets.UTF_8))
        changes.value=changes.value+1
    }
    @Synchronized fun snapshot(context:Context,t:HNNativeSession.Ticket):List<Notice>{
        val scope=identity(t)?:throw ApiClient.AuthException()
        val rows=load(context,scope)
        check(identity(t)==scope)
        return rows
    }
    @Synchronized fun record(context:Context,t:HNNativeSession.Ticket,booking:JSONObject,event:String):Boolean{
        val scope=identity(t)?:return false
        if(event !in setOf("new","move","cancel"))return false
        val id=booking.optString("id");val day=booking.optString("date");val time=booking.optString("time")
        if(id.isBlank()||id.length>120||!validDay(day)||!validTime(time))return false
        val version=booking.optLong("version",-1)
        if(event!="new"&&version<0)return false
        val key=hash(event+"\n"+id+"\n"+(if(event=="new")"" else version.toString()))
        return try{
            val rows=load(context,scope)
            if(rows.any{it.id==key})false
            else{
                val source=if(event=="new")booking.optString("source").ifBlank{booking.optString("bookingSource")} else ""
                val item=Notice(key,event,id,day,time,source.take(48),System.currentTimeMillis(),false)
                save(context,t,scope,listOf(item)+rows);true
            }
        }catch(_:Exception){false}
    }
    @Synchronized fun markRead(context:Context,t:HNNativeSession.Ticket,ids:Set<String>){
        val scope=identity(t)?:throw ApiClient.AuthException()
        val rows=load(context,scope);val updated=rows.map{if(it.id in ids)it.copy(read=true)else it}
        if(rows!=updated)save(context,t,scope,updated)
    }
    @Synchronized fun clear(context:Context){
        HNSealedFiles.erase(file(context))
        runCatching{HNSealedFiles.destroyKey(ALIAS)}
        changes.value=changes.value+1
    }
}
