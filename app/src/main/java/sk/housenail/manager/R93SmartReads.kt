package sk.housenail.manager

import org.json.JSONArray
import org.json.JSONObject
import java.time.LocalDate

/** R93 smartSync v1 merge. The order and all upserts must be complete and consistent. */
internal object R93DeltaPolicy {
    data class Snapshot<T>(val tags:List<String>,val rows:List<T>)
    data class Upsert<T>(val tag:String,val row:T)
    private fun validTag(tag:String)=tag.matches(Regex("[0-9a-f]{32}"))
    private fun validTags(tags:List<String>)=tags.size<=1000&&tags.all(::validTag)&&tags.distinct().size==tags.size
    fun <T:Any> merge(version:Int,unchanged:Boolean,order:List<String>?,upserts:List<Upsert<T>>?,
        prior:Snapshot<T>?,identify:(T)->String):Snapshot<T>?{
        if(version!=1)return null
        if(prior!=null&&(!validTags(prior.tags)||prior.tags.size!=prior.rows.size))return null
        val merged=if(unchanged){
            if(prior==null||prior.tags.isEmpty()||order!=null||upserts!=null)return null
            prior
        }else{
            if(order==null||upserts==null||!validTags(order)||upserts.size>order.size)return null
            val required=order.toHashSet()
            val byTag=linkedMapOf<String,T>()
            prior?.let{it.tags.zip(it.rows).forEach{(tag,row)->byTag[tag]=row}}
            for(entry in upserts){
                if(entry.tag !in required||!validTag(entry.tag)||byTag.containsKey(entry.tag))return null
                byTag[entry.tag]=entry.row
            }
            val rows=order.map{byTag[it]?:return null}
            Snapshot(order,rows)
        }
        val ids=merged.rows.map(identify)
        return merged.takeIf{ids.all{it.isNotBlank()}&&ids.toSet().size==ids.size}
    }
}

/** Server-confirmed row tags only; never use a display-only cache as write authority.
 *  Older workers return full legacy payloads. Invalid delta wire triggers one full read.
 */
internal object R93SmartReads {
    private data class Cached(val credential:HNNativeSession.Ticket,val snapshot:R93DeltaPolicy.Snapshot<String>)
    private data class Request(val credential:HNNativeSession.Ticket,val key:String,val serial:Long,val generation:Long,val diskGeneration:Long,val prior:R93DeltaPolicy.Snapshot<String>?)
    private val cache=linkedMapOf<String,Cached>()
    private val latest=mutableMapOf<String,Long>()
    private var generation=0L
    private var counter=0L
    @Synchronized fun clear(){generation++;cache.clear();latest.clear()}
    @Synchronized private fun begin(action:String,args:JSONArray):Request{
        val credential=HNNativeSession.current()
        cache.entries.removeAll{!HNNativeSession.isCurrent(it.value.credential)}
        val key=action+"\n"+args.toString()
        val serial=++counter
        latest[key]=serial
        val diskGeneration=R93LocalStore.generation()
        val prior=cache[key]?.snapshot?:runCatching{
            val value=R93LocalStore.transport(credential,"delta:"+key)?:return@runCatching null
            val tags=strings(value.getJSONArray("tags"));val rows=rows(value.getJSONArray("rows")).map{it.toString()}
            require(tags.size==rows.size&&tags.size<=1000&&tags.all{it.matches(Regex("[0-9a-f]{32}"))}&&tags.distinct().size==tags.size)
            R93DeltaPolicy.Snapshot(tags,rows)
        }.getOrNull()
        return Request(credential,key,serial,generation,diskGeneration,prior)
    }
    @Synchronized private fun scopeCurrent(r:Request)=HNCoreReadPolicyR105.sameReadScope(
        r.generation,generation,r.diskGeneration,R93LocalStore.generation(),HNNativeSession.isCurrent(r.credential))
    @Synchronized private fun current(r:Request)=scopeCurrent(r)&&latest[r.key]==r.serial
    private fun checkScope(r:Request){
        if(!scopeCurrent(r))throw java.util.concurrent.CancellationException("Read scope changed")
    }
    @Synchronized private fun save(r:Request,value:R93DeltaPolicy.Snapshot<String>?){
        if(!current(r))return
        cache.remove(r.key)
        if(value==null)R93LocalStore.discardTransport(r.credential,r.diskGeneration,"delta:"+r.key)
        if(value!=null&&value.rows.sumOf{it.toByteArray(Charsets.UTF_8).size.toLong()}<=1_100_000L){
            cache[r.key]=Cached(r.credential,value)
            val disk=JSONObject().put("tags",JSONArray(value.tags)).put("rows",array(value.rows.map{JSONObject(it)}))
            R93LocalStore.saveTransport(r.credential,r.diskGeneration,"delta:"+r.key,disk)
            while(cache.size>19||cache.values.sumOf{it.snapshot.rows.sumOf{row->row.toByteArray(Charsets.UTF_8).size.toLong()}}>8*1024*1024L)cache.remove(cache.keys.first())
        }
    }
    @Synchronized private fun end(r:Request){if(latest[r.key]==r.serial)latest.remove(r.key)}
    private fun strings(a:JSONArray)=List(a.length()){a.get(it) as? String?:error("Invalid tag")}
    private fun array(values:List<JSONObject>)=JSONArray().also{j->values.forEach{j.put(it)}}
    private fun rows(a:JSONArray)=List(a.length()){a.getJSONObject(it)}
    private fun integer(j:JSONObject,key:String):Int{
        val value=j.get(key) as? Number?:error("Invalid number")
        val n=value.toInt();require(value.toDouble()==n.toDouble());return n
    }
    private fun calendarRows(args:JSONArray,data:List<JSONObject>):List<JSONObject>{
        val from=LocalDate.parse(args.getString(0));val to=LocalDate.parse(args.getString(1))
        require(!to.isBefore(from))
        val ids=data.map{it.optString("id")}
        require(ids.all{it.isNotBlank()}&&ids.toSet().size==ids.size&&data.all{
            val d=LocalDate.parse(it.getString("date"));!d.isBefore(from)&&!d.isAfter(to)&&it.opt("localSnapshotOnly")!=true
        })
        return data
    }
    private fun catalog(j:JSONObject):JSONObject{
        val data=rows(j.getJSONArray("services"))
        require(data.size<=100&&data.all{it.optString("id").isNotBlank()&&integer(it,"minutes") in 5..720}&&data.map{it.getString("id")}.toSet().size==data.size)
        return j
    }
    private fun page(args:JSONArray,j:JSONObject,data:List<JSONObject>):JSONObject{
        val page=args.getInt(0);val size=integer(j,"pageSize");val total=integer(j,"total")
        require(page>=1&&integer(j,"page")==page&&size in 1..250&&total>=0&&data.size.toLong()==minOf(size.toLong(),maxOf(0L,total.toLong()-(page.toLong()-1)*size)))
        require(j.isNull("totalCards")||integer(j,"totalCards")>=total)
        val ids=data.map{it.optString("cardId")}
        require(ids.all{it.isNotBlank()}&&ids.toSet().size==ids.size)
        return JSONObject().put("page",page).put("pageSize",size).put("total",total)
            .put("totalCards",if(j.isNull("totalCards"))JSONObject.NULL else j.get("totalCards")).put("items",array(data))
    }
    private fun build(action:String,args:JSONArray,wire:JSONObject,data:List<JSONObject>):JSONObject=when(action){
        "adminList"->JSONObject().put("_value",array(calendarRows(args,data)))
        "adminLoyaltyList"->page(args,wire,data)
        "adminBookingConfig"->catalog(data.single())
        else->error("Unsupported action")
    }
    private fun legacy(action:String,args:JSONArray,j:JSONObject):JSONObject=when(action){
        "adminList"->JSONObject().put("_value",array(calendarRows(args,rows(j.getJSONArray("_value")))))
        "adminLoyaltyList"->page(args,j,rows(j.getJSONArray("items")))
        "adminBookingConfig"->catalog(j)
        else->error("Unsupported action")
    }
    @Synchronized private fun display(req:Request,action:String,args:JSONArray,value:JSONObject):JSONObject{
        checkScope(req)
        if(!current(req))return value
        if(action=="adminList"&&args.getString(0)==args.getString(1)){
            val day=args.getString(0)
            val safe=rows(value.getJSONArray("_value")).map{row->JSONObject()
                .put("id",row.getString("id")).put("date",day).put("time",row.optString("time"))
                .put("endTime",row.optString("endTime")).put("service",row.optString("service"))
                .put("name",row.optString("name")).put("category",R93ReportReader.category(row))
                .put("localSnapshotOnly",true)}
            R93LocalStore.saveDisplay(req.credential,req.diskGeneration,"calendar:"+day,JSONObject().put("rows",array(safe)))
        }else if(action=="adminLoyaltyList"&&args.getInt(0) in 1..100&&args.optString(1).isBlank()){
            val page=args.getInt(0)
            val safe=rows(value.getJSONArray("items")).map{row->
                R107OfflineMember.project(row){phone->R93LocalStore.historyReference(req.credential,phone)}
            }
            val snapshot=JSONObject().put("rows",array(safe)).put("total",value.getInt("total")).put("page",page)
                .put("pageSize",value.getInt("pageSize"))
            R93LocalStore.saveDisplay(req.credential,req.diskGeneration,"members:"+page,snapshot)
            if(page==1)R93LocalStore.saveDisplay(req.credential,req.diskGeneration,"members",snapshot)
        }
        return value
    }
    fun read(api:ApiClient,action:String,args:JSONArray,force:Boolean=false):JSONObject{
        require(action in setOf("adminList","adminLoyaltyList","adminBookingConfig"))
        val req=begin(action,args)
        try{
            fun fullRead():JSONObject{
                checkScope(req)
                save(req,null)
                val full=api.fullSmartRead(req.credential,action,args)
                checkScope(req)
                return display(req,action,args,legacy(action,args,full))
            }
            if(force||(action=="adminList"&&!HNCoreReadPolicyR105.calendarSupportsDelta(args.getString(0),args.getString(1))))
                return fullRead()
            val known=JSONArray().also{a->req.prior?.tags?.forEach{a.put(it)}}
            val wire=try { api.smartRead(req.credential,action,args,known) }
                catch(_:ApiClient.OptionalReadRejected) { return fullRead() }
            checkScope(req)
            if(!wire.has("smartSyncVersion")){
                save(req,null)
                return display(req,action,args,legacy(action,args,wire))
            }
            // Only parsing/merge failures retry as full reads, never auth or transport errors.
            val merged=runCatching{
                val version=integer(wire,"smartSyncVersion")
                val unchanged=wire.get("unchanged") as? Boolean?:error("Invalid delta")
                val order=if(wire.isNull("order"))null else strings(wire.getJSONArray("order"))
                val upserts=if(wire.isNull("upserts"))null else rows(wire.getJSONArray("upserts")).map{row->
                    R93DeltaPolicy.Upsert(row.getString("tag"),row.getJSONObject("row").toString())
                }
                val result=R93DeltaPolicy.merge(version,unchanged,order,upserts,req.prior){raw->
                    val row=JSONObject(raw)
                    when(action){"adminList"->row.optString("id");"adminLoyaltyList"->row.optString("cardId");else->"catalog"}
                }?:error("Invalid delta")
                val data=result.rows.map{JSONObject(it)}
                result to build(action,args,wire,data)
            }.getOrNull()
            if(merged!=null){
                checkScope(req)
                if(action=="adminBookingConfig"&&R96ReadFreshness.needsFullCatalogConfirmation(
                    merged.second.getJSONArray("services").length(),false))return fullRead()
                save(req,merged.first)
                return display(req,action,args,merged.second)
            }
            return fullRead()
        }finally{end(req)}
    }
    fun calendar(api:ApiClient,from:String,to:String):JSONArray=read(api,"adminList",JSONArray().put(from).put(to)).getJSONArray("_value")
    fun members(api:ApiClient,page:Int,query:String):JSONObject=read(api,"adminLoyaltyList",JSONArray().put(page).put(query))
    fun catalog(api:ApiClient,force:Boolean=false):JSONObject=read(api,"adminBookingConfig",JSONArray(),force)
}
