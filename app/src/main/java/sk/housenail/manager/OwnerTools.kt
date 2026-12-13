@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)

package sk.housenail.manager

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.coroutines.launch
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.repeatOnLifecycle
import java.time.format.DateTimeFormatter
import org.json.JSONArray
import org.json.JSONObject
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId

private val ownerToolLabels = linkedMapOf(
    "hours" to "Giờ làm & ngày nghỉ",
    "duration" to "Thời lượng dịch vụ",
    "notice" to "Thông báo website",
    "theme" to "Chủ đề website",
    "loyalty" to "Đối chiếu tích điểm",
    "cleanup" to "Xóa lịch"
)

private data class OpeningHours(val enabled: Boolean, val start: String, val end: String)
private data class DurationInput(val id: String, val name: String, val minutes: String)

@Composable
internal fun OwnerTools(
    request: suspend (String, JSONArray) -> JSONObject,
    mode: String,
    choose: (String) -> Unit,
    onLogin: () -> Unit,
    onUpdated: () -> Unit
) {
    val scope = rememberCoroutineScope()
    val today = LocalDate.now(ZoneId.of("Europe/Bratislava")).toString()
    var busy by remember(mode) { mutableStateOf(false) }
    var loaded by remember(mode) { mutableStateOf(false) }
    var message by remember(mode) { mutableStateOf("") }
    var hours by remember(mode) { mutableStateOf(List(7) { OpeningHours(false, "09:00", "18:00") }) }
    var blocks by remember(mode) { mutableStateOf<List<JSONObject>>(emptyList()) }
    var blockDate by rememberSaveable { mutableStateOf(today) }
    var blockReason by rememberSaveable { mutableStateOf("") }
    var durations by remember(mode) { mutableStateOf<List<DurationInput>>(emptyList()) }
    var durationRevision by remember(mode) { mutableStateOf("") }
    var notice by remember(mode) { mutableStateOf(JSONObject()) }
    var noticeEnabled by remember(mode) { mutableStateOf(false) }
    var noticeType by remember(mode) { mutableStateOf("promotion") }
    var noticeExpires by remember(mode) { mutableStateOf("") }
    var language by rememberSaveable { mutableStateOf("sk") }
    var noticeTitle by remember(mode) { mutableStateOf("") }
    var noticeBody by remember(mode) { mutableStateOf("") }
    var theme by remember(mode) { mutableStateOf("default") }
    var stats by remember(mode) { mutableStateOf(JSONObject()) }
    var from by rememberSaveable { mutableStateOf(today) }
    var to by rememberSaveable { mutableStateOf(today) }
    var cleanupMode by rememberSaveable { mutableStateOf("range") }
    var cleanupPhone by rememberSaveable { mutableStateOf("") }
    var cleanupId by rememberSaveable { mutableStateOf("") }
    var cleanupFuture by rememberSaveable { mutableStateOf(false) }
    var confirmCleanup by remember { mutableStateOf(false) }
    val cleanupModes = linkedMapOf("range" to "Khoảng ngày", "phone" to "Theo khách", "booking" to "Một lịch", "all" to "Toàn bộ")
    val validCleanup = when (cleanupMode) {
        "range" -> runCatching { LocalDate.parse(from) <= LocalDate.parse(to) }.getOrDefault(false)
        "phone" -> cleanupPhone.matches(Regex("^[+0-9() .-]{8,25}$")) && cleanupPhone.count(Char::isDigit) in 8..15
        "booking" -> cleanupId.matches(Regex("^[a-zA-Z0-9_:-]{1,160}$"))
        else -> true
    }

    fun selectLanguage(code: String) {
        language = code
        val copy = notice.optJSONObject("translations")?.optJSONObject(code)
        noticeTitle = copy?.optString("title").orEmpty()
        noticeBody = copy?.optString("body").orEmpty()
    }

    suspend fun load() {
        val action = when (mode) {
            "hours" -> "adminConfig"
            "duration" -> "adminServiceDurations"
            "notice" -> "adminWebsiteNotice"
            "theme" -> "adminBookingConfig"
            "loyalty" -> "adminLoyaltyAccounting"
            else -> return
        }
        val data = request(action, JSONArray())
        when (mode) {
            "hours" -> {
                val week = data.optJSONObject("hours") ?: JSONObject()
                hours = (0..6).map { day ->
                    val entry = week.optJSONObject(day.toString())
                    OpeningHours(entry != null, entry?.optString("start") ?: "09:00", entry?.optString("end") ?: "18:00")
                }
                val rows = data.optJSONArray("blocks") ?: JSONArray()
                blocks = (0 until rows.length()).mapNotNull { rows.optJSONObject(it) }
            }
            "duration" -> {
                val rows = data.optJSONArray("services") ?: JSONArray()
                durations = (0 until rows.length()).mapNotNull { rows.optJSONObject(it) }.map {
                    DurationInput(it.getString("id"), it.optString("name"), it.getInt("minutes").toString())
                }
                durationRevision = data.getString("revision")
            }
            "notice" -> {
                notice = data
                noticeEnabled = data.optBoolean("enabled")
                noticeType = data.optString("type", "promotion")
                noticeExpires = data.optString("expires")
                selectLanguage(language)
            }
            "theme" -> theme = data.optString("campaignTheme", "default")
            "loyalty" -> stats = data
        }
        loaded = true
    }

    fun run(action: String? = null, args: JSONArray = JSONArray()) {
        if (busy) return
        busy = true
        message = ""
        scope.launch {
            try {
                val result = if (action != null) request(action, args) else null
                if (action == "adminCleanupDelete") {
                    message = "Đã xóa ${result?.optInt("deleted") ?: 0} lịch. Điểm tích lũy vẫn được giữ."
                } else {
                    load()
                    if (action != null) message = "Đã ghi và đọc lại dữ liệu trên máy chủ."
                }
                if (action != null) onUpdated()
            } catch (e: CancellationException) {
                throw e
            } catch (_: ApiClient.AuthException) {
                onLogin()
            } catch (e: Exception) {
                message = if (action == null) e.message ?: "Không tải được dữ liệu."
                    else "Chưa xác nhận được thay đổi. Hãy tải lại trước khi thử tiếp. " + e.message.orEmpty()
            } finally { busy = false }
        }
    }

    LaunchedEffect(mode) { if (mode in ownerToolLabels && mode != "cleanup") run() }

    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Text(ownerToolLabels[mode] ?: "Quản trị website", style = MaterialTheme.typography.headlineSmall)
        if (mode !in ownerToolLabels) {
            ownerToolLabels.forEach { (key, label) ->
                OutlinedButton(onClick = { choose(key) }, modifier = Modifier.fillMaxWidth()) { Text(label) }
            }
        } else {
            TextButton(onClick = { choose("") }, enabled = !busy) { Text("Về công cụ quản trị") }
        }
        if (message.isNotBlank()) Text(message)
        if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
        if (mode in ownerToolLabels && mode != "cleanup") {
            TextButton(onClick = { run() }, enabled = !busy) { Text("Tải lại từ website") }
        }
        when (mode) {
            "hours" -> if (loaded) {
                val names = listOf("Chủ Nhật", "Thứ Hai", "Thứ Ba", "Thứ Tư", "Thứ Năm", "Thứ Sáu", "Thứ Bảy")
                hours.forEachIndexed { index, entry ->
                    fun edit(next: OpeningHours) { hours = hours.toMutableList().apply { set(index, next) } }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(names[index], modifier = Modifier.weight(1f))
                        Switch(entry.enabled, { edit(entry.copy(enabled = it)) }, enabled = !busy)
                    }
                    if (entry.enabled) Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedTextField(entry.start, { edit(entry.copy(start = it)) }, modifier = Modifier.weight(1f), label = { Text("Mở cửa") }, singleLine = true, enabled = !busy)
                        OutlinedTextField(entry.end, { edit(entry.copy(end = it)) }, modifier = Modifier.weight(1f), label = { Text("Đóng cửa") }, singleLine = true, enabled = !busy)
                    }
                }
                val valid = hours.filter { it.enabled }.all { h ->
                    runCatching { LocalTime.parse(h.start) < LocalTime.parse(h.end) }.getOrDefault(false)
                }
                Button(enabled = !busy && valid, onClick = {
                    val payload = JSONObject()
                    hours.forEachIndexed { index, h ->
                        payload.put(index.toString(), if (h.enabled) JSONObject().put("start", h.start).put("end", h.end) else JSONObject.NULL)
                    }
                    run("adminHours", JSONArray().put(payload))
                }) { Text("Lưu giờ làm") }
                HorizontalDivider()
                Text("Khóa lịch theo ngày", style = MaterialTheme.typography.titleMedium)
                OutlinedTextField(blockDate, { blockDate = it }, label = { Text("Ngày · yyyy-MM-dd") }, enabled = !busy, singleLine = true)
                OutlinedTextField(blockReason, { blockReason = it.take(120) }, label = { Text("Lý do") }, enabled = !busy)
                Button(onClick = { run("adminBlock", JSONArray().put(blockDate).put("00:00").put("24:00").put(blockReason.trim())) },
                    enabled = !busy && runCatching { LocalDate.parse(blockDate) }.isSuccess) { Text("Khóa cả ngày") }
                blocks.forEach { block ->
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(block.optString("date") + " · " + block.optString("reason"), modifier = Modifier.weight(1f))
                        TextButton(enabled = !busy && block.optString("id").isNotBlank(), onClick = {
                            run("adminUnblock", JSONArray().put(block.optString("id")))
                        }) { Text("Mở khóa") }
                    }
                }
            }
            "duration" -> if (loaded) {
                durations.forEachIndexed { index, row ->
                    OutlinedTextField(row.minutes, { value ->
                        durations = durations.toMutableList().apply { set(index, row.copy(minutes = value.filter(Char::isDigit).take(3))) }
                    }, label = { Text(row.name + " · phút") }, singleLine = true, enabled = !busy, modifier = Modifier.fillMaxWidth())
                }
                val valid = durations.isNotEmpty() && durations.all { (it.minutes.toIntOrNull() ?: 0) in 5..720 }
                Button(enabled = !busy && valid && durationRevision.isNotBlank(), onClick = {
                    val rows = JSONArray()
                    durations.forEach { rows.put(JSONObject().put("id", it.id).put("minutes", it.minutes.toInt())) }
                    run("adminSetServiceDurations", JSONArray().put(JSONObject().put("revision", durationRevision).put("services", rows)))
                }) { Text("Lưu thời lượng") }
            }
            "notice" -> if (loaded) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Hiển thị trên web", modifier = Modifier.weight(1f))
                    Switch(noticeEnabled, { noticeEnabled = it }, enabled = !busy)
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf("sk", "en", "vi").forEach { code ->
                        FilterChip(selected = language == code, onClick = {
                            val translations = notice.optJSONObject("translations") ?: JSONObject()
                            translations.put(language, JSONObject().put("title", noticeTitle).put("body", noticeBody))
                            notice.put("translations", translations)
                            selectLanguage(code)
                        }, label = { Text(code.uppercase()) }, enabled = !busy)
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(noticeType == "promotion", { noticeType = "promotion" }, { Text("Khuyến mại") }, enabled = !busy)
                    FilterChip(noticeType == "service", { noticeType = "service" }, { Text("Dịch vụ") }, enabled = !busy)
                }
                OutlinedTextField(noticeExpires, { noticeExpires = it.take(10) }, label = { Text("Ngày kết thúc · yyyy-MM-dd") },
                    supportingText = { Text("Để trống nếu không giới hạn ngày.") }, singleLine = true, enabled = !busy, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(noticeTitle, { noticeTitle = it.take(100) }, label = { Text("Tiêu đề") }, enabled = !busy, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(noticeBody, { noticeBody = it.take(600) }, label = { Text("Nội dung") }, enabled = !busy, modifier = Modifier.fillMaxWidth())
                Button(enabled = !busy, onClick = {
                    val payload = JSONObject(notice.toString())
                    val translations = payload.optJSONObject("translations") ?: JSONObject()
                    translations.put(language, JSONObject().put("title", noticeTitle.trim()).put("body", noticeBody.trim()))
                    payload.put("translations", translations).put("enabled", noticeEnabled)
                        .put("type", noticeType).put("expires", noticeExpires.trim())
                        .put("revision", notice.optString("revision"))
                    run("adminSaveWebsiteNotice", JSONArray().put(payload))
                }) { Text("Lưu thông báo") }
            }
            "theme" -> if (loaded) {
                Text(if (theme == "christmas") "Đang dùng: Giáng sinh" else "Đang dùng: Mặc định")
                OutlinedButton(enabled = !busy && theme != "default", onClick = {
                    run("adminSetCampaignTheme", JSONArray().put("default"))
                }) { Text("Mặc định") }
                OutlinedButton(enabled = !busy && theme != "christmas", onClick = {
                    run("adminSetCampaignTheme", JSONArray().put("christmas"))
                }) { Text("Giáng sinh") }
            }
            "loyalty" -> if (loaded) {
                Text("Tổng lượt trên thẻ: " + stats.optInt("totalVisits"))
                Text("Lượt gắn lịch hoàn thành: " + stats.optInt("bookingLinkedVisits"))
                Text("Lượt chưa gắn lịch: " + stats.optInt("unlinkedVisits"))
                if (stats.optInt("overLinkedVisits") > 0) Text("Có chênh lệch cần đối chiếu.")
            }
            "cleanup" -> {
                Text("Chọn phạm vi xóa. Lịch đã xóa không thể khôi phục từ màn này.")
                cleanupModes.entries.chunked(2).forEach { group ->
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        group.forEach { (key, label) ->
                            FilterChip(cleanupMode == key, { cleanupMode = key }, { Text(label) }, enabled = !busy)
                        }
                    }
                }
                when (cleanupMode) {
                    "range" -> {
                        OutlinedTextField(from, { from = it }, label = { Text("Từ ngày · yyyy-MM-dd") }, enabled = !busy, singleLine = true)
                        OutlinedTextField(to, { to = it }, label = { Text("Đến ngày · yyyy-MM-dd") }, enabled = !busy, singleLine = true)
                    }
                    "phone" -> OutlinedTextField(cleanupPhone, { cleanupPhone = it }, label = { Text("Số điện thoại khách") }, enabled = !busy, singleLine = true)
                    "booking" -> OutlinedTextField(cleanupId, { cleanupId = it }, label = { Text("Mã lịch hẹn") }, enabled = !busy, singleLine = true)
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Bao gồm lịch sắp tới", modifier = Modifier.weight(1f))
                    Switch(cleanupFuture, { cleanupFuture = it }, enabled = !busy)
                }
                OutlinedButton(enabled = validCleanup && !busy, onClick = { confirmCleanup = true }) { Text("Xóa lịch") }
            }
        }
    }
    if (confirmCleanup) AlertDialog(
        onDismissRequest = { confirmCleanup = false },
        title = { Text("Xác nhận xóa lịch · " + cleanupModes[cleanupMode]) },
        text = { Text(if (cleanupFuture) "Phạm vi có thể bao gồm lịch sắp tới. Điểm và thẻ vẫn được giữ." else "Điểm và thẻ thành viên vẫn được giữ. Chỉ xử lý lịch đến hôm nay.") },
        confirmButton = {
            TextButton(onClick = {
                confirmCleanup = false
                val filter = JSONObject().put("mode", cleanupMode).put("includeFuture", cleanupFuture)
                when (cleanupMode) {
                    "range" -> filter.put("from", from).put("to", to)
                    "phone" -> filter.put("phone", cleanupPhone)
                    "booking" -> filter.put("bookingId", cleanupId)
                }
                run("adminCleanupDelete", JSONArray().put(filter))
            }) { Text("Xác nhận xóa", color = MaterialTheme.colorScheme.error) }
        },
        dismissButton = { TextButton(onClick = { confirmCleanup = false }) { Text("Quay lại") } }
    )
}

@Composable
internal fun OwnerCustomerHistory(
    phone:String, api:ApiClient, session:String, lifecycle:Lifecycle,
    onLogin:()->Unit,onOpenCard:(String)->Unit
) {
    val scope=rememberCoroutineScope()
    val key=R96CustomerHistoryPolicy.key(phone)
    val context=LocalContext.current
    val manager=remember(context){context.getSystemService(android.content.Context.CONNECTIVITY_SERVICE) as? android.net.ConnectivityManager}
    fun validatedNetwork():android.net.Network? {
        val m=manager?:return null
        val n=m.activeNetwork?:return null
        return n.takeIf{m.getNetworkCapabilities(it)?.hasCapability(android.net.NetworkCapabilities.NET_CAPABILITY_VALIDATED)==true}
    }
    var network by remember(session,key){mutableStateOf<android.net.Network?>(null)}
    var epoch by remember(session,key){mutableLongStateOf(0L)}
    var clock by remember(session,key){mutableLongStateOf(android.os.SystemClock.elapsedRealtime())}
    var ticket by remember(session,key){mutableStateOf<HNNativeSession.Ticket?>(null)}
    var confirmedAt by remember(session,key){mutableLongStateOf(-1L)}
    var confirmedEpoch by remember(session,key){mutableLongStateOf(-1L)}
    var summary by remember(session,key){mutableStateOf<JSONObject?>(null)}
    var rows by remember(session,key){mutableStateOf<List<JSONObject>>(emptyList())}
    var page by remember(session,key){mutableIntStateOf(1)}
    var hasMore by remember(session,key){mutableStateOf(false)}
    var busy by remember(session,key){mutableStateOf(false)}
    var error by remember(session,key){mutableStateOf("")}
    var note by remember(session,key){mutableStateOf("")}
    var baseNote by remember(session,key){mutableStateOf("")}
    var baseRevision by remember(session,key){mutableStateOf("")}
    var reason by remember(session,key){mutableStateOf("")}
    var days by remember(session,key){mutableIntStateOf(30)}
    var confirmRestriction by remember(session,key){mutableStateOf(false)}
    var refresh by remember(session,key){mutableIntStateOf(0)}
    val dateFormat=DateTimeFormatter.ofPattern("dd/MM/yyyy")
    fun invalidate(){ticket=null;confirmedAt=-1L;confirmRestriction=false}
    fun current():Boolean = key!=null&&!busy&&HNNativeSession.isCurrent(ticket)&&
        lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)&&
        R96ReadFreshness.current(network!=null&&validatedNetwork()==network,confirmedEpoch,epoch,confirmedAt,
            android.os.SystemClock.elapsedRealtime(),90_000L,error.isNotBlank())
    LaunchedEffect(session,key){
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED){
            try{
                while(true){
                    val next=validatedNetwork()
                    if(next!=network){network=next;epoch++;invalidate()}
                    clock=android.os.SystemClock.elapsedRealtime()
                    delay(1000L)
                }
            }finally{network=null;epoch++;invalidate()}
        }
    }
    suspend fun read(targetPage:Int){
        val normalized=key?:error("Số điện thoại không hợp lệ.")
        val expectedEpoch=epoch
        val expectedNetwork=validatedNetwork()?:throw java.io.IOException("No validated network")
        val credential=HNNativeSession.current()
        val disk=R93LocalStore.generation()
        val (profile,merged,actualPage,more)=withContext(Dispatchers.IO){
            val identity=api.verifiedSessionScope()
            check(identity.startsWith("owner\n")&&HNNativeSession.isCurrent(credential))
            var first:JSONObject?=null
            val resultRows=mutableListOf<JSONObject>()
            var last=0
            var hasNext=false
            for(requested in 1..targetPage.coerceIn(1,R96CustomerHistoryPolicy.maxPages)){
                val response=api.callForSession(credential,"adminCustomerHistory",JSONArray().put(normalized).put(requested))
                val customer=response.getJSONObject("summary")
                val next=response.opt("hasMore") as? Boolean
                require(R96CustomerHistoryPolicy.validPage(requested,response.optInt("page",-1),normalized,customer.opt("phoneKey") as? String,next))
                if(first==null)first=customer
                val items=response.getJSONArray("items")
                require(items.length()<=R96CustomerHistoryPolicy.maxRows-resultRows.size)
                for(i in 0 until items.length()){
                    val row=items.getJSONObject(i)
                    require(row.opt("localSnapshotOnly")!=true)
                    resultRows.add(row)
                }
                last=requested;hasNext=next==true
                if(!hasNext)break
            }
            require(R96CustomerHistoryPolicy.validRows(resultRows.map{it.optString("id")},resultRows.map{it.optString("date")}))
            check(HNNativeSession.isCurrent(credential)&&api.verifiedSessionScope()==identity&&HNNativeSession.isCurrent(credential))
            val customer=requireNotNull(first)
            val safeRows=JSONArray()
            resultRows.forEach{r->
                safeRows.put(JSONObject().put("date",r.optString("date")).put("time",r.optString("time"))
                    .put("endTime",r.optString("endTime")).put("service",r.optString("service"))
                    .put("category",R93ReportReader.category(r)).put("localSnapshotOnly",true))
            }
            val safe=JSONObject().put("label","•••• "+normalized.takeLast(4)).put("page",last).put("hasMore",hasNext)
                .put("rows",safeRows)
            listOf("total","arrived","noShows","cancelled").forEach{k->
                R107OfflineMember.nonnegative(customer,k)?.let{safe.put(k,it)}
            }
            val total=R107OfflineMember.nonnegative(customer,"total")
            val arrived=R107OfflineMember.nonnegative(customer,"arrived")
            val missed=R107OfflineMember.nonnegative(customer,"noShows")
            val cancelled=R107OfflineMember.nonnegative(customer,"cancelled")
            val checkedIn=R107OfflineMember.nonnegative(customer,"checkedIn")
            if(total!=null&&arrived!=null&&missed!=null&&cancelled!=null&&checkedIn!=null&&
                checkedIn>=arrived&&checkedIn.toLong()<=maxOf(0L,total.toLong()-missed-cancelled))
                safe.put("checkedIn",checkedIn)
            if(customer.optBoolean("ambiguous")!=true)customer.optJSONObject("card")?.let{card->
                R107OfflineMember.nonnegative(card,"cycleVisits")?.takeIf{it<=6}?.let{safe.put("cycleVisits",it)}
            }
            R93LocalStore.saveDisplay(credential,disk,"history:"+normalized,safe)
            R93LocalStore.saveDisplay(credential,disk,"history:latest",safe)
            HistoryRead(customer,resultRows,last,hasNext)
        }
        check(epoch==expectedEpoch&&validatedNetwork()==expectedNetwork&&HNNativeSession.isCurrent(credential))
        val nextControls=profile.optJSONObject("control")
        val nextNote=nextControls?.optString("note").orEmpty()
        if(note==baseNote||summary==null){note=nextNote;baseNote=nextNote;baseRevision=nextControls?.optString("revision").orEmpty()}
        else if(baseRevision!=nextControls?.optString("revision").orEmpty()){
            // A draft from an old revision may be kept but must be consciously reloaded.
            error="Ghi chú đã thay đổi ở thiết bị khác. Hãy tải lại trước khi lưu."
            invalidate()
            return
        }
        if(summary?.toString()!=profile.toString())summary=profile
        if(rows.map{it.toString()}!=merged.map{it.toString()})rows=merged
        page=actualPage;hasMore=more;error=""
        ticket=credential;confirmedEpoch=expectedEpoch;confirmedAt=android.os.SystemClock.elapsedRealtime()
    }
    fun launch(reset:Boolean=true,update:JSONObject?=null){
        if(busy||key==null)return
        val normalized=key
        val credential=ticket
        if(update!=null&&(!current()||credential==null))return
        busy=true
        scope.launch{
            try{
                if(update!=null){
                    invalidate()
                    withContext(Dispatchers.IO){
                        val expected=requireNotNull(credential)
                        check(HNNativeSession.isCurrent(expected)&&api.verifyOwnerSession()=="owner"&&HNNativeSession.isCurrent(expected))
                        api.callForSession(expected,"adminSetCustomerControls",JSONArray().put(normalized).put(update))
                    }
                    // Refresh all loaded pages and controls before permitting another write.
                    reason="";baseNote=note
                }
                read(if(reset)page else page+1)
            }catch(e:CancellationException){throw e}
            catch(_:ApiClient.AuthException){summary=null;rows=emptyList();invalidate();onLogin()}
            catch(e:Exception){
                invalidate()
                if(e !is java.io.IOException){summary=null;rows=emptyList();page=1;hasMore=false}
                error=if(update==null)"Chưa xác minh được hồ sơ. Hãy đồng bộ lại." else "Chưa xác nhận được thao tác. Tải lại và kiểm tra trước khi thử."
            }finally{busy=false}
        }
    }
    LaunchedEffect(session,key,epoch,refresh){
        if(key==null)return@LaunchedEffect
        if(network==null){invalidate();error="Ngoại tuyến · chỉ xem dữ liệu đã tải.";return@LaunchedEffect}
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED){
            while(true){if(!busy&&!confirmRestriction&&note==baseNote)launch();delay(45_000L)}
        }
    }
    val profile=summary
    val controls=profile?.optJSONObject("control")
    val blocked=controls?.optBoolean("blocked")==true
    // Reading the monotonic clock state makes expiration visible even without new network responses.
    val ready=clock>=0L&&current()
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement=Arrangement.spacedBy(10.dp)){
        Text("Hồ sơ khách",style=MaterialTheme.typography.headlineSmall)
        Text(phone)
        TextButton(onClick={if(!busy){note=baseNote;refresh++}},enabled=!busy){Text("Làm mới hồ sơ")}
        if(busy&&profile==null)LinearProgressIndicator(Modifier.fillMaxWidth())
        if(profile!=null&&!ready)Text("Bản xác nhận trước · chỉ xem",style=MaterialTheme.typography.bodySmall)
        if(error.isNotBlank())Text(error,color=MaterialTheme.colorScheme.error)
        if(profile!=null){
            Text("${profile.optInt("arrived")} hoàn thành · ${profile.optInt("noShows")} không đến · ${profile.optInt("cancelled")} đã hủy")
            val cardId=profile.optJSONObject("card")?.optString("cardId").orEmpty()
            if(cardId.isNotBlank()&&!profile.optBoolean("ambiguous")){
                OutlinedButton(onClick={if(current())onOpenCard(cardId)},enabled=ready){Text("Mở thẻ thành viên")}
            }
            if(controls!=null&&controls.has("revision")){
                OutlinedTextField(note,{note=it.take(500)},label={Text("Ghi chú nội bộ")},enabled=ready,modifier=Modifier.fillMaxWidth())
                Button(enabled=ready&&note!=baseNote&&baseRevision==controls.optString("revision"),onClick={
                    launch(update=JSONObject().put("scope","note").put("note",note).put("expectedRevision",baseRevision))
                }){Text("Lưu ghi chú")}
                Text(if(blocked)"Đang chặn đặt lịch" else "Được đặt lịch")
                if(!blocked){
                    OutlinedTextField(reason,{reason=it.take(500)},label={Text("Lý do chặn số")},enabled=ready)
                    Row(horizontalArrangement=Arrangement.spacedBy(6.dp)){
                        listOf(7,30,0).forEach{length->
                            FilterChip(selected=days==length,onClick={days=length},label={Text(if(length==0)"Đến khi mở" else "$length ngày")},enabled=ready)
                        }
                    }
                }
                OutlinedButton(onClick={if(current())confirmRestriction=true},enabled=ready&&(blocked||reason.isNotBlank())){
                    Text(if(blocked)"Mở chặn số" else "Chặn đặt lịch")
                }
            }
        }
        HorizontalDivider()
        Text("Lịch sử đặt hẹn",style=MaterialTheme.typography.titleMedium)
        rows.forEach{row->
            val date=runCatching{LocalDate.parse(row.optString("date")).format(dateFormat)}.getOrDefault(row.optString("date"))
            Text(date+" · "+row.optString("time")+" · "+row.optString("service"))
            Text(R93ReportReader.category(row),style=MaterialTheme.typography.bodySmall)
        }
        if(hasMore&&page<R96CustomerHistoryPolicy.maxPages)TextButton(onClick={if(current())launch(reset=false)},enabled=ready){Text("Tải thêm lịch")}
        if(hasMore&&page>=R96CustomerHistoryPolicy.maxPages)Text("Đã đến giới hạn lưu lịch sử trên thiết bị.")
    }
    if(confirmRestriction&&controls!=null&&ready)AlertDialog(
        onDismissRequest={confirmRestriction=false},
        title={Text(if(blocked)"Mở chặn số?" else "Chặn số đặt lịch?")},
        text={Text("Lịch hiện có vẫn được giữ.")},
        confirmButton={TextButton(onClick={
            confirmRestriction=false
            if(current())launch(update=JSONObject().put("scope","phone").put("locked",!blocked)
                .put("reason",if(blocked)"" else reason.trim()).put("days",if(blocked)0 else days)
                .put("expectedRevision",controls.optString("revision")))
        }){Text("Xác nhận")}},
        dismissButton={TextButton(onClick={confirmRestriction=false}){Text("Hủy")}})
}

private data class HistoryRead(val profile:JSONObject,val rows:List<JSONObject>,val page:Int,val more:Boolean)
