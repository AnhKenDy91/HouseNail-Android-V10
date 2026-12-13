package sk.housenail.manager

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONObject
import java.time.LocalDate

internal object R97SharedInboxReader {
    private val changes=MutableStateFlow(0L)
    val revision=changes.asStateFlow()
    @Synchronized fun signal(){changes.value=changes.value+1L}
    data class Page(val scope:String,val cursor:Long,val unread:Long,val items:List<R97InboxPolicy.Route>,val hasMore:Boolean,val next:Long?)
    private fun integer(j:JSONObject,key:String):Long {
        val n=j.get(key) as? Number?:error("Invalid inbox number")
        val v=n.toLong();require(n.toDouble()==v.toDouble()&&v in 0..9007199254740991L);return v
    }
    private fun optional(j:JSONObject,key:String):String? = if(j.isNull(key))null else j.get(key) as? String?:error("Invalid inbox text")
    fun read(api:ApiClient,ticket:HNNativeSession.Ticket,payload:JSONObject=JSONObject()):Page?{
        check(HNNativeSession.isCurrent(ticket))
        val identity=api.verifiedSessionScope()
        check(HNNativeSession.isCurrent(ticket))
        val raw=api.callForSession(ticket,"adminManagerInbox",JSONArray().put(payload))
        check(HNNativeSession.isCurrent(ticket)&&api.verifiedSessionScope()==identity&&HNNativeSession.isCurrent(ticket))
        if(raw.opt("available")==false){require(!raw.has("scope")&&!raw.has("items"));return null}
        require(raw.opt("available")==true&&integer(raw,"protocol")==1L)
        val scope=raw.getString("scope")
        if(payload.has("scope"))require(scope==payload.getString("scope"))
        val cursor=integer(raw,"cursor");val unread=integer(raw,"unreadCount")
        val array=raw.getJSONArray("items")
        require(array.length()<=50)
        val items=List(array.length()){i->
            val row=array.getJSONObject(i)
            R97InboxPolicy.Route(integer(row,"id"),row.getString("event"),optional(row,"bookingId"),
                optional(row,"bookingDate"),optional(row,"memberNotificationId"),integer(row,"createdAt"),
                row.get("isRead") as? Boolean?:error("Invalid read status"),optional(row,"source"))
        }
        val hasMore=raw.get("hasMore") as? Boolean?:error("Invalid inbox cursor")
        val next=if(raw.isNull("nextBeforeId"))null else integer(raw,"nextBeforeId")
        val before=if(payload.has("beforeId"))integer(payload,"beforeId")else null
        require(R97InboxPolicy.validPage(scope,cursor,unread,items,hasMore,next,before))
        if(payload.has("readId")||payload.has("readThrough"))signal()
        return Page(scope,cursor,unread,items,hasMore,next)
    }
    data class BookingSummary(val name:String,val service:String,val date:String,val time:String,val category:String)
    // Keep minimal list labels only in memory. All access remains bound to the
    // initiating credential; preview and mutations still perform fresh reads.
    fun pageDetails(api:ApiClient,ticket:HNNativeSession.Ticket,requests:Map<String,Set<String>>):Map<Pair<String,String>,BookingSummary>{
        require(requests.size<=7&&requests.values.sumOf{it.size}<=50)
        check(HNNativeSession.isCurrent(ticket))
        val identity=api.verifiedSessionScope()
        check(HNNativeSession.isCurrent(ticket))
        val result=linkedMapOf<Pair<String,String>,BookingSummary>()
        for((day,ids) in requests){
            require(LocalDate.parse(day).toString()==day&&ids.all{it.isNotBlank()&&it.length<=120})
            check(HNNativeSession.isCurrent(ticket))
            val rows=R93ReportReader.rows(api.callForSession(ticket,"adminList",JSONArray().put(day).put(day)).getJSONArray("_value"))
            val seen=hashSetOf<String>()
            for(row in rows){
                val id=row.opt("id") as? String?:error("Invalid booking ID")
                require(id.isNotBlank()&&row.opt("date")==day&&row.opt("localSnapshotOnly")!=true&&seen.add(id))
                if(id !in ids)continue
                result[day to id]=BookingSummary(row.optString("name"),row.optString("service"),day,
                    row.optString("time"),R93ReportReader.category(row))
            }
        }
        check(HNNativeSession.isCurrent(ticket)&&api.verifiedSessionScope()==identity&&HNNativeSession.isCurrent(ticket))
        return result
    }

    fun booking(api:ApiClient,ticket:HNNativeSession.Ticket,item:R97InboxPolicy.Route):JSONObject?{
        require(R97InboxPolicy.validRoute(item)&&item.event!="member_card_created")
        check(HNNativeSession.isCurrent(ticket))
        val identity=api.verifiedSessionScope()
        for((from,to) in R97InboxPolicy.bookingRanges(LocalDate.parse(item.date))){
            check(HNNativeSession.isCurrent(ticket))
            val rows=R93ReportReader.rows(api.callForSession(ticket,"adminList",JSONArray().put(from.toString()).put(to.toString())).getJSONArray("_value"))
            val matches=rows.filter{it.optString("id")==item.bookingId}
            require(matches.size<=1)
            if(matches.isNotEmpty()){
                val row=matches.single();val date=LocalDate.parse(row.getString("date"))
                require(date>=from&&date<=to&&row.opt("localSnapshotOnly")!=true)
                check(HNNativeSession.isCurrent(ticket)&&api.verifiedSessionScope()==identity&&HNNativeSession.isCurrent(ticket))
                return row
            }
        }
        check(HNNativeSession.isCurrent(ticket)&&api.verifiedSessionScope()==identity)
        return null
    }
    fun card(api:ApiClient,ticket:HNNativeSession.Ticket,item:R97InboxPolicy.Route):String?{
        require(R97InboxPolicy.validRoute(item)&&item.event=="member_card_created")
        check(HNNativeSession.isCurrent(ticket))
        val identity=api.verifiedSessionScope()
        val result=api.callForSession(ticket,"adminLoyaltyNotificationCard",JSONArray().put(item.memberId))
        check(HNNativeSession.isCurrent(ticket)&&api.verifiedSessionScope()==identity&&HNNativeSession.isCurrent(ticket))
        return optional(result,"cardId")?.takeIf{it.matches(Regex("HN[A-F0-9]{32}"))}
    }
}
