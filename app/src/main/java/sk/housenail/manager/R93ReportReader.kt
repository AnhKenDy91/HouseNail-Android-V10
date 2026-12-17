package sk.housenail.manager

import org.json.JSONArray
import org.json.JSONObject

/** Full R90/R93 bundle verification shared by the native home overview and detailed report.
 *  Every result is verified online. Exact same-session report versions may reuse a complete
 *  validated RAM snapshot. No display snapshot is used to authorize mutations.
 */
internal class R93ReportReader(private val api: ApiClient) {
    data class Entry(
        val range: R93ParityPolicy.Range, val report: JSONObject, val bookings: List<JSONObject>,
        val visits: List<JSONObject>, val sources: R93ParityPolicy.SourceGroups,
        val newContacts: List<JSONObject>?, val returningContacts: List<JSONObject>?,
        val cards: List<JSONObject>?, val version: String, val checkedAt: Long
    )
    private fun ownerRead(action: String, args: JSONArray): JSONObject {
        val scope = api.verifiedSessionScope()
        check(scope.startsWith("owner\n")) { "Chỉ chủ tiệm được xem báo cáo." }
        val ticket=HNNativeSession.current()
        val result = try { api.callForSession(ticket,action,args) }
        catch(e:ApiClient.ReportWarmingException){
            Thread.sleep(1000)
            check(HNNativeSession.isCurrent(ticket)&&api.verifiedSessionScope()==scope)
            api.callForSession(ticket,action,args)
        }
        check(HNNativeSession.isCurrent(ticket)&&api.verifiedSessionScope() == scope) { "Phiên đã thay đổi. Hãy tải lại." }
        return result
    }
    private data class Cached(val credential: HNNativeSession.Ticket, val identity: String, val entry: Entry, val full: String)
    private val cache=linkedMapOf<R93ParityPolicy.Range,Cached>()
    @Synchronized fun read(range: R93ParityPolicy.Range,force:Boolean=false): Entry {
        val credential=HNNativeSession.current()
        val identity=api.verifiedSessionScope()
        check(identity.startsWith("owner\n")&&HNNativeSession.isCurrent(credential)){"Chỉ chủ tiệm được xem báo cáo."}
        cache.entries.removeAll{!HNNativeSession.isCurrent(it.value.credential)||it.value.identity!=identity}
        val from=range.from.toString();val to=range.to.toString()
        val diskGeneration=R93LocalStore.generation()
        val key="report:"+from+":"+to
        // A forced read never sends a cached tag, so skip the disk read and
        // validation entirely. Normal reads still verify cached bundles.
        val prior=if(force)null else (cache[range]?:runCatching{
            val saved=R93LocalStore.transport(credential,key)?:return@runCatching null
            val full=saved.getJSONObject("bundle")
            val checked=validate(full,range)
            Cached(credential,identity,checked,full.toString())
        }.getOrNull())
        fun current():Boolean=HNNativeSession.isCurrent(credential)&&api.verifiedSessionScope()==identity
        fun load(known:String?):JSONObject {
            val args=JSONArray().put(from).put(to)
            if(known!=null)args.put(known)
            return try { api.callForSession(credential,"adminBusinessReportBundle",args) }
            catch(e:ApiClient.ReportWarmingException){
                Thread.sleep(1000)
                check(current())
                api.callForSession(credential,"adminBusinessReportBundle",args)
            }
        }
        val known=if(force)null else prior?.entry?.version
        val response=load(known)
        check(current()){"Phiên báo cáo đã thay đổi."}
        fun validated(received:JSONObject,tag:String?):Pair<JSONObject,Entry>{
            val full=if(received.opt("unchanged")==true){
                require(tag!=null&&prior!=null&&received.opt("protocol")==1&&received.optString("from")==from&&
                    received.optString("to")==to&&received.optString("snapshotVersion")==tag&&prior.entry.version==tag)
                JSONObject(prior.full)
            }else received
            return full to validate(full,range)
        }
        val (bundle,value)=try{validated(response,known)}
        catch(e:Exception){
            if(known==null)throw e
            // Retry only invalid conditional read payloads, once, without a version.
            cache.remove(range);R93LocalStore.discardTransport(credential,diskGeneration,key)
            val full=load(null)
            check(current()){"Phiên báo cáo đã thay đổi."}
            validated(full,null)
        }
        check(current()){"Phiên báo cáo đã thay đổi."}
        val full=bundle.toString()
        if(full.toByteArray(Charsets.UTF_8).size<=1_100_000){
            cache.remove(range);cache[range]=Cached(credential,identity,value,full)
            while(cache.size>3)cache.remove(cache.keys.first())
        }else cache.remove(range)
        R93LocalStore.saveTransport(credential,diskGeneration,key,JSONObject().put("bundle",bundle))
        val metrics=R107OfflineReport.ownerSnapshot(range,value.bookings,value.visits,value.report)
        R93LocalStore.saveDisplay(credential,diskGeneration,"report:latest",metrics)
        R93LocalStore.saveDisplay(credential,diskGeneration,key,metrics)
        return value
    }
    fun previous(range: R93ParityPolicy.Range): Int {
        val value = ownerRead("adminReportOverviewCompare", JSONArray().put(range.from.toString()).put(range.to.toString()))
        val summary = value.getJSONObject("summary")
        require(number(value,"protocol")==1 && number(summary,"protocol")==1 &&
            text(value,"from")==range.from.toString() && text(value,"to")==range.to.toString() &&
            text(summary,"from")==range.from.toString() && text(summary,"to")==range.to.toString() &&
            R93ParityPolicy.validVersion(text(value,"snapshotVersion"))) { "Số liệu kỳ trước không hợp lệ." }
        val c=summary.getJSONObject("counts")
        val total=number(c,"serviceVisits"); val booking=number(c,"bookingVisits"); val direct=number(c,"directVisits")
        require(total>=0 && booking in 0..total && direct==total-booking)
        return total
    }
    private data class UsageCache(val ticket:HNNativeSession.Ticket,val scope:String,
        val value:R93ParityPolicy.Usage,val checkedAt:Long)
    private val usageLock=Any()
    private var usageCache:UsageCache?=null
    // Separate lock: account totals never block on a large period report.
    // Share only a short-lived, validated owner read; manual/reconnect reads bypass it.
    fun usage(force:Boolean=false):R93ParityPolicy.Usage=synchronized(usageLock){
        val ticket=HNNativeSession.current()
        val scope=HNNativeSession.verifiedScope(ticket)
        val now=android.os.SystemClock.elapsedRealtime()
        val prior=usageCache
        if(!force && scope?.startsWith("owner\n")==true && prior!=null && prior.scope==scope &&
            HNNativeSession.isCurrent(prior.ticket) && now>=prior.checkedAt && now-prior.checkedAt<10_000L)
            return@synchronized prior.value
        val j=ownerRead("adminCustomerAppUsage", JSONArray())
        val verified=HNNativeSession.verifiedScope(ticket)
        check(HNNativeSession.isCurrent(ticket)&&verified?.startsWith("owner\n")==true)
        val u=R93ParityPolicy.Usage(number(j,"version"),number(j,"totalAccounts"),number(j,"appAccounts"),
            number(j,"iosAccounts"),number(j,"androidAccounts"),number(j,"recentAppAccounts"),number(j,"webAccounts"),
            number(j,"bothAccounts"),number(j,"unclassifiedAccounts"))
        require(u.valid) { "Số liệu tài khoản không hợp lệ." }
        usageCache=UsageCache(ticket,requireNotNull(verified),u,android.os.SystemClock.elapsedRealtime())
        u
    }
    fun usagePage(ticket: HNNativeSession.Ticket, platform: String, after: String?): R158UsagePage {
        require(platform in R158UsagePage.allowedPlatforms && (after == null || after.isNotBlank()))
        val scope = HNNativeSession.verifiedScope(ticket) ?: throw ApiClient.AuthException()
        check(HNNativeSession.isCurrent(ticket) && scope.startsWith("owner\n"))
        val input = JSONObject().put("platform", platform)
        if (after != null) input.put("after", after)
        val wire = api.callForSession(ticket, "adminCustomerAppUsageList", JSONArray().put(input))
        check(HNNativeSession.isCurrent(ticket) && HNNativeSession.verifiedScope(ticket) == scope)
        fun optionalLong(j: JSONObject, key: String): Long? {
            if (j.isNull(key)) return null
            return when (val value = j.get(key)) {
                is Int -> value.toLong()
                is Long -> value
                else -> error("Invalid timestamp")
            }
        }
        val list = rows(wire.getJSONArray("rows")).map { row ->
            R158UsageRow(text(row, "id"), text(row, "name"),
                ids(row.getJSONArray("platforms")), optionalLong(row, "lastSeenAt"))
        }
        return R158UsagePage(number(wire, "version"), text(wire, "platform"), list,
            optionalText(wire, "next"), optionalLong(wire, "asOf")).also {
            require(it.valid(platform, after)) { "Danh sách tài khoản chưa hợp lệ." }
        }
    }

    companion object {
        internal fun rows(array: JSONArray): List<JSONObject> = (0 until array.length()).map { array.getJSONObject(it) }
        private fun ids(array: JSONArray): List<String> = (0 until array.length()).map { array.get(it) as? String ?: error("ID không hợp lệ.") }
        private fun number(j: JSONObject,k:String): Int {
            val value=j.get(k) as? Number ?: error("Trường số không hợp lệ: $k")
            val result=value.toLong()
            require(value.toDouble()==result.toDouble() && result in Int.MIN_VALUE.toLong()..Int.MAX_VALUE.toLong()) { "Trường số không hợp lệ: $k" }
            return result.toInt()
        }
        private fun text(j:JSONObject,k:String):String = j.get(k) as? String ?: error("Trường văn bản không hợp lệ: $k")
        private fun optionalText(j:JSONObject,k:String):String? = if(j.isNull(k)) null else text(j,k)
        private fun optionalNumber(j:JSONObject,k:String):Int? = if(j.isNull(k)) null else number(j,k)
        internal fun category(row:JSONObject)=R93ParityPolicy.category(text(row,"status"),optionalText(row,"attendanceOutcome"),optionalText(row,"serviceStage"))
        private fun people(row:JSONObject)=maxOf(1,optionalNumber(row,"guestCount") ?: 1)
        private fun key(row:JSONObject)=R93ParityPolicy.BookingKey(text(row,"id"),category(row),optionalText(row,"phone"),optionalText(row,"bookingSource").orEmpty())
        fun validate(bundle:JSONObject,range:R93ParityPolicy.Range):Entry {
            val from=range.from.toString(); val to=range.to.toString(); val version=text(bundle,"snapshotVersion")
            require(number(bundle,"protocol")==1 && text(bundle,"from")==from && text(bundle,"to")==to &&
                R93ParityPolicy.validVersion(version) && bundle.opt("unchanged")==false) { "Máy chủ chưa trả bản báo cáo đầy đủ hợp lệ." }
            val raw=rows(bundle.getJSONArray("bookings")); val report=bundle.getJSONObject("report")
            require(text(report,"from")==from && text(report,"to")==to)
            val unique=linkedMapOf<String,JSONObject>()
            for(b in raw) {
                val id=text(b,"id")
                require(id.isNotBlank() && range.contains(text(b,"date")) && b.opt("localSnapshotOnly")!=true)
                val old=unique.putIfAbsent(id,b)
                require(old==null || old.toString()==b.toString()) { "Lịch trùng hoặc mâu thuẫn." }
            }
            val bookings=unique.values.sortedWith(compareBy<JSONObject>{text(it,"date")}.thenBy{text(it,"time")}.thenBy{text(it,"id")})
            val completed=bookings.filter{category(it)=="Hoàn thành"}
            val v=report.getJSONObject("serviceVisits")
            require(text(v,"from")==from && text(v,"to")==to)
            val visits=rows(v.getJSONArray("items"))
            require(visits.map{text(it,"id")}.toSet().size==visits.size && visits.all{
                text(it,"id").isNotBlank() && range.contains(text(it,"date")) && text(it,"source")!="new_card" &&
                    number(it,"points")>=0 && (optionalNumber(it,"people")?.let{n->n>0}!=false)
            })
            val via=visits.filter{text(it,"source")=="booking"}
            require(number(v,"total")==visits.size && number(v,"bookingCount")==via.size &&
                number(v,"outsideCount")==visits.size-via.size && number(v,"recoveredCount")==visits.count{text(it,"source")=="recovered"} &&
                completed.size==via.size) { "Lịch và số lượt phục vụ chưa khớp." }
            if(via.all{text(it,"id").startsWith("booking:")}) require(via.map{text(it,"id").removePrefix("booking:")}.toSet()==completed.map{text(it,"id")}.toSet())
            val accounting=report.getJSONObject("accounting")
            val attendance=rows(accounting.getJSONArray("attendance"))
            val completedById=completed.associateBy{text(it,"id")}
            val actual=attendance.mapNotNull{optionalNumber(it,"actualPeople")}
            require(number(accounting,"version")==1 && number(accounting,"appointments")==bookings.size &&
                number(accounting,"bookedPeople").toLong()==bookings.sumOf{people(it).toLong()} &&
                number(accounting,"completedAppointments")==via.size && attendance.size==completed.size &&
                attendance.map{text(it,"bookingId")}.toSet()==completedById.keys &&
                number(accounting,"completedBookedPeople").toLong()==attendance.sumOf{number(it,"bookedPeople").toLong()} &&
                number(accounting,"confirmedAppointments")==actual.size &&
                number(accounting,"unknownActualAppointments")==attendance.size-actual.size &&
                number(accounting,"confirmedActualPeople").toLong()==actual.sumOf{it.toLong()} &&
                number(accounting,"loyaltyPoints")>=0 &&
                (optionalNumber(v,"points")?.let{it==number(accounting,"loyaltyPoints")}!=false))
            for(a in attendance) {
                val b=completedById.getValue(text(a,"bookingId")); val revision=number(a,"revision")
                val n=optionalNumber(a,"actualPeople")
                require(number(a,"bookedPeople")==people(b) && number(a,"version")==number(b,"version") &&
                    text(a,"completedAt")==text(b,"completedAt") && number(a,"version")>=0 && revision>=0 &&
                    (if(n==null) revision==0 else n in 1..100 && revision>0))
            }
            report.optJSONObject("staffAssignments")?.let{ assignment ->
                val staff=rows(assignment.getJSONArray("rows"))
                val staffIds=bookings.associate { text(it,"id") to ids(it.getJSONArray("staffIds")).toSet() }
                val assigned=bookings.filter{staffIds.getValue(text(it,"id")).isNotEmpty()}
                val staffKeys=staff.map{text(it,"id")}
                require(staffKeys.all{it.isNotBlank()} && staffKeys.toSet().size==staffKeys.size &&
                    number(assignment,"uniqueAssigned")==assigned.size && number(assignment,"unassigned")==bookings.size-assigned.size &&
                    number(assignment,"shared")==assigned.count{staffIds.getValue(text(it,"id")).size>1} &&
                    staffKeys.toSet().containsAll(staffIds.values.flatten()))
                // Index each assignment once rather than scan every appointment
                // for each staff member. A shared booking still belongs to each
                // assigned staff member exactly once.
                val byStaff=R93ParityPolicy.groupByAssignment(assigned){staffIds.getValue(text(it,"id"))}
                for(s in staff) {
                    val mine=byStaff[text(s,"id")].orEmpty()
                    val counts=mine.groupingBy(::category).eachCount()
                    fun count(label:String)=counts[label]?:0
                    require(number(s,"assigned")==mine.size && number(s,"completed")==count("Hoàn thành") &&
                        number(s,"remaining")==count("Đang chờ")+count("Đã đến")+count("Đang làm") &&
                        number(s,"noShow")==count("Không đến") && number(s,"cancelled")==count("Đã hủy") &&
                        number(s,"review")==count("Cần kiểm tra"))
                }
            }
            val keys=bookings.map(::key); val groups=report.optJSONObject("overviewGroups")
            val sources=runCatching {
                val group=groups!!.getJSONObject("sources")
                val result=R93ParityPolicy.SourceGroups(ids(group.getJSONArray("app")),ids(group.getJSONArray("web")),
                    ids(group.getJSONArray("management")),ids(group.getJSONArray("unknown")))
                require(R93ParityPolicy.validSources(keys,number(groups,"version"),result)); result
            }.getOrElse { R93ParityPolicy.fallbackSources(keys) }
            val contacts=runCatching {
                val newIds=ids(groups!!.getJSONArray("newContacts")); val returning=ids(groups.getJSONArray("returningContacts"))
                require(R93ParityPolicy.validContacts(keys,number(groups,"version"),newIds,returning))
                val byId=bookings.associateBy{text(it,"id")}
                newIds.map{byId.getValue(it)} to returning.map{byId.getValue(it)}
            }.getOrNull()
            val cards=report.optJSONObject("membership")?.optJSONArray("newCards")?.let(::rows)
            return Entry(range,report,bookings,visits,sources,contacts?.first,contacts?.second,cards,version,System.currentTimeMillis())
        }
    }
}
