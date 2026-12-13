@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)

package sk.housenail.manager

import android.os.SystemClock
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter

private val salonZone128 = ZoneId.of("Europe/Bratislava")
private fun JSONObject.cleanText(key: String) = if (isNull(key)) "" else optString(key)
private fun activityTitle(kind: String): String = when (kind) {
    "points_added" -> "Tích điểm"
    "points_undone" -> "Hoàn tác tích điểm"
    "booking_created" -> "Tạo lịch hẹn"
    "booking_moved" -> "Đổi lịch hẹn"
    "booking_cancelled" -> "Hủy lịch hẹn"
    "booking_completed" -> "Hoàn thành lịch"
    "booking_completion_updated" -> "Điều chỉnh lịch đã hoàn thành"
    "booking_completion_undone" -> "Bỏ xác nhận hoàn thành"
    "booking_no_show" -> "Đánh dấu không đến"
    "booking_no_show_undone" -> "Bỏ đánh dấu không đến"
    "booking_arrived" -> "Xác nhận khách đã đến"
    "booking_serving" -> "Bắt đầu phục vụ"
    "booking_pending" -> "Đưa lịch về trạng thái chờ"
    "card_created" -> "Tạo thẻ thành viên"
    "paper_linked" -> "Liên kết thẻ giấy"
    else -> "Thay đổi dữ liệu"
}

private fun jsonRows(array: JSONArray): List<JSONObject> =
    (0 until array.length()).map { array.getJSONObject(it) }

@Composable
internal fun StaffActivity128(api: ApiClient, onLogin: () -> Unit) {
    val scope = rememberCoroutineScope()
    var roster by remember { mutableStateOf<List<JSONObject>>(emptyList()) }
    var rosterError by remember { mutableStateOf(false) }
    var rows by remember { mutableStateOf<List<JSONObject>>(emptyList()) }
    var staffId by remember { mutableStateOf("") }
    var category by remember { mutableStateOf("all") }
    var days by remember { mutableIntStateOf(7) }
    var refresh by remember { mutableIntStateOf(0) }
    var cursor by remember { mutableStateOf<Long?>(null) }
    var rangeFrom by remember { mutableLongStateOf(0L) }
    var rangeTo by remember { mutableLongStateOf(0L) }
    var busy by remember { mutableStateOf(false) }
    var loaded by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf("") }

    suspend fun load(before: Long?) {
        if (busy) return
        busy = true
        error = ""
        try {
            val fields = JSONObject().put("from", rangeFrom).put("to", rangeTo)
                .put("staffId", staffId).put("category", category)
            if (before != null) fields.put("before", before)
            val reply = withContext(Dispatchers.IO) {
                check(api.verifyOwnerSession() == "owner") { "Chỉ chủ tiệm được xem nhật ký." }
                api.staffAuthAction("staffActivity", fields)
            }
            val page = jsonRows(reply.getJSONArray("items"))
            val next = if (reply.isNull("nextBefore")) null else reply.getLong("nextBefore")
            require(Manager128Policy.validCursor(before, next, page.map { it.getLong("seq") })) {
                "Máy chủ trả về trang nhật ký không hợp lệ."
            }
            rows = ((if (before == null) emptyList() else rows) + page).distinctBy { it.getLong("seq") }
            cursor = next
            loaded = true
        } catch (e: CancellationException) { throw e }
        catch (_: ApiClient.AuthException) { onLogin() }
        catch (e: Exception) { error = e.message ?: "Chưa tải được nhật ký từ máy chủ." }
        finally { busy = false }
    }

    LaunchedEffect(refresh) {
        try {
            roster = withContext(Dispatchers.IO) {
                check(api.verifyOwnerSession() == "owner")
                jsonRows(api.staffAuthAction("staffList", JSONObject()).getJSONArray("items"))
            }
            rosterError = false
        } catch (e: CancellationException) { throw e }
        catch (_: ApiClient.AuthException) { onLogin() }
        catch (_: Exception) { rosterError = true }
    }
    LaunchedEffect(days, staffId, category, refresh) {
        busy = false
        rows = emptyList()
        cursor = null
        loaded = false
        error = ""
        val today = LocalDate.now(salonZone128)
        rangeFrom = today.minusDays((days - 1).toLong()).atStartOfDay(salonZone128).toEpochSecond()
        rangeTo = today.plusDays(1).atStartOfDay(salonZone128).toEpochSecond()
        load(null)
    }

    LazyColumn(contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        item {
            Text("Theo dõi thao tác nhân viên", fontSize = 23.sp, fontWeight = FontWeight.SemiBold)
            Text("Dữ liệu thật từ máy chủ · Giờ tiệm Europe/Bratislava. Không dựng lại lịch sử cũ.", fontSize = 12.sp)
        }
        item {
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf(1, 7, 30, 90).forEach { day ->
                    FilterChip(selected = days == day, enabled = !busy, onClick = { days = day },
                        label = { Text(if (day == 1) "Hôm nay" else "$day ngày") })
                }
            }
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(selected = staffId.isEmpty(), enabled = !busy, onClick = { staffId = "" },
                    label = { Text("Tất cả nhân viên") })
                roster.forEach { person ->
                    val id = person.cleanText("id")
                    if (id.isNotBlank()) FilterChip(selected = staffId == id, enabled = !busy,
                        onClick = { staffId = id },
                        label = { Text(person.cleanText("name").ifBlank { person.cleanText("email") }) })
                }
            }
            if (rosterError) Text("Chưa tải được danh sách nhân viên.", fontSize = 12.sp)
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf("all" to "Tất cả", "bookings" to "Lịch hẹn", "points" to "Tích điểm", "cards" to "Thẻ").forEach { (key, label) ->
                    FilterChip(selected = category == key, enabled = !busy, onClick = { category = key }, label = { Text(label) })
                }
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("${rows.size} bản ghi đã tải", modifier = Modifier.weight(1f))
                TextButton(enabled = !busy, onClick = { refresh++ }) { Text("Làm mới") }
            }
            if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
            if (error.isNotBlank()) {
                Text(error, color = MaterialTheme.colorScheme.error)
                Text("Nhật ký chi tiết cần API mới trên máy chủ.", fontSize = 12.sp)
            }
            if (loaded && rows.isEmpty() && !busy && error.isBlank()) Text("Không có hoạt động phù hợp bộ lọc.")
        }
        items(rows, key = { it.getLong("seq") }) { event ->
            val kind = event.cleanText("kind")
            val caution = kind in setOf("points_undone", "booking_no_show", "booking_cancelled", "booking_completion_undone", "booking_no_show_undone")
            Surface(shape = RoundedCornerShape(16.dp), color = MaterialTheme.colorScheme.surface, modifier = Modifier.fillMaxWidth()) {
                Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                    Text(activityTitle(kind), fontWeight = FontWeight.SemiBold,
                        color = if (caution) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary)
                    Text(event.cleanText("name").ifBlank { "Nhân viên" }, fontWeight = FontWeight.Medium)
                    event.cleanText("targetName").takeIf { it.isNotBlank() }?.let { Text("Khách: $it") }
                    event.cleanText("targetSuffix").takeIf { it.isNotBlank() }?.let { Text("Thẻ · …$it", fontSize = 12.sp) }
                    event.cleanText("bookingId").takeIf { it.isNotBlank() }?.let { Text("Lịch · ${it.takeLast(8)}", fontSize = 12.sp) }
                    if (listOf("pointsDelta", "pointsBefore", "pointsAfter").all { !event.isNull(it) }) {
                        val delta = event.optInt("pointsDelta")
                        Text("${if (delta > 0) "+" else ""}$delta lượt · Tổng ${event.optInt("pointsBefore")} → ${event.optInt("pointsAfter")}")
                    }
                    val from = event.cleanText("stageBefore")
                    val to = event.cleanText("stageAfter")
                    if (from.isNotBlank() && to.isNotBlank()) Text("Trạng thái: $from → $to", fontSize = 12.sp)
                    val time = runCatching {
                        Instant.ofEpochSecond(event.getLong("at")).atZone(salonZone128)
                            .format(DateTimeFormatter.ofPattern("dd/MM/yyyy · HH:mm:ss"))
                    }.getOrDefault("Chưa xác minh thời gian")
                    Text(time, fontSize = 12.sp)
                }
            }
        }
        cursor?.let { before ->
            item {
                OutlinedButton(enabled = !busy, onClick = { scope.launch { load(before) } }, modifier = Modifier.fillMaxWidth()) { Text("Tải thêm nhật ký") }
            }
        }
    }
}

private data class PaperPreview128(
    val cardId: String, val createdAt: String, val name: String, val last4: String,
    val cycle: Int, val total: Int, val deadline: Long
)

@Composable
internal fun SmartPrintedLink128(
    api: ApiClient, paper: String?, token: String?,
    scanPaper: () -> Unit, scanToken: () -> Unit,
    photoPaper: () -> Unit, photoToken: () -> Unit, clearToken: () -> Unit,
    onAssigned: (R93PaperPolicy.IssuedPaper) -> Unit, onLogin: () -> Unit
) {
    val scope = rememberCoroutineScope()
    val credential=remember(paper,token){runCatching{HNNativeSession.current()}.getOrNull()}
    var preview by remember(paper, token) { mutableStateOf<PaperPreview128?>(null) }
    var busy by remember { mutableStateOf(false) }
    var confirm by remember(paper, token) { mutableStateOf(false) }
    var status by remember { mutableStateOf("") }
    var now by remember { mutableLongStateOf(SystemClock.elapsedRealtime()) }
    LaunchedEffect(Unit) { while (true) { now = SystemClock.elapsedRealtime(); delay(250) } }
    LaunchedEffect(paper, token) {
        val code = paper?.let(Manager128Policy::paperCode) ?: return@LaunchedEffect
        val proof = token?.let(Manager128Policy::linkProof) ?: return@LaunchedEffect
        busy = true
        status = "Đang kiểm tra thẻ và mã ghép…"
        try {
            val t=credential?:throw ApiClient.AuthException()
            val requestedAt=SystemClock.elapsedRealtime()
            val result = withContext(Dispatchers.IO) {
                api.verifiedSessionScope();check(HNNativeSession.isCurrent(t))
                require(R93PaperPolicy.unused(R93PaperReads.inspect(api,t,code),code)){"Thẻ không còn chưa sử dụng."}
                api.callForSession(t,"adminSmartPrintedPreview", JSONArray().put(code).put(proof))
            }
            check(HNNativeSession.isCurrent(t))
            val seconds = result.getInt("expiresIn")
            require(Manager128Policy.validExpiry(seconds))
            val cardId = result.getString("cardId")
            val createdAt = result.getString("createdAt")
            require(cardId.isNotBlank() && createdAt.isNotBlank())
            val cycle = result.getInt("cycleVisits")
            val total = result.getInt("totalVisits")
            require(cycle in 0..5 && total >= cycle&&SystemClock.elapsedRealtime()<requestedAt+seconds*1000L)
            preview = PaperPreview128(cardId, createdAt, result.getString("name"), result.getString("phoneLast4"),
                cycle, total, requestedAt + seconds * 1000L)
            status = "Kiểm tra tên khách và xác nhận ghép thẻ."
        } catch (e: CancellationException) { throw e }
        catch (_: ApiClient.AuthException) { onLogin() }
        catch (_: Exception) { status = "Không xác minh được mã ghép. Có thể mã đã hết hạn hoặc API chưa hỗ trợ. Yêu cầu khách tạo mã mới." }
        finally { busy = false }
    }
    val selected = preview
    val remaining = selected?.let { ((it.deadline - now + 999L) / 1000L).coerceAtLeast(0L) } ?: 0L
    if (confirm && selected != null) {
        AlertDialog(onDismissRequest = { confirm = false },
            title = { Text("Xác nhận ghép thẻ giấy") },
            text = { Text("Ghép thẻ giấy với tài khoản ${selected.name}? Điểm tích lũy hiện có được giữ nguyên.") },
            dismissButton = { TextButton(onClick = { confirm = false }) { Text("Hủy") } },
            confirmButton = {
                TextButton(enabled = !busy && remaining > 0, onClick = {
                    confirm = false
                    val code = paper?.let(Manager128Policy::paperCode)
                    val proof = token?.let(Manager128Policy::linkProof)
                    if (code == null || proof == null || SystemClock.elapsedRealtime() >= selected.deadline) {
                        clearToken()
                        status = "Mã hết hạn. Quét mã mới."
                    } else {
                        busy = true
                        scope.launch {
                            try {
                                withContext(Dispatchers.IO) {
                                    val t=credential?:throw ApiClient.AuthException()
                                    val identity=api.verifiedSessionScope();check(HNNativeSession.isCurrent(t))
                                    try{
                                        require(R93PaperPolicy.unused(R93PaperReads.inspect(api,t,code),code))
                                        check(SystemClock.elapsedRealtime()<selected.deadline)
                                        val receipt=api.callForSession(t,"adminSmartPrintedCommit",JSONArray().put(code).put(proof))
                                        require(receipt.getString("cardId")==selected.cardId &&
                                            receipt.getString("createdAt")==selected.createdAt &&
                                            receipt.optJSONObject("active")?.optString("code")==code)
                                        val stock=R93PaperReads.inspect(api,t,code)
                                        require(stock.state=="active"&&stock.cardId==selected.cardId&&stock.createdAt==selected.createdAt&&
                                            HNNativeSession.isCurrent(t)&&api.verifiedSessionScope()==identity)
                                    }catch(original:Exception){
                                        if(original is CancellationException||original is ApiClient.AuthException)throw original
                                        if(R93PaperReads.reconcile(api,t,code,selected.cardId,selected.createdAt,null,identity)==null)throw original
                                    }
                                }
                                check(credential?.let(HNNativeSession::isCurrent)==true)
                                clearToken()
                                onAssigned(R93PaperPolicy.IssuedPaper(code,selected.cardId,selected.createdAt))
                            } catch (e: CancellationException) { throw e }
                            catch (_: ApiClient.AuthException) { onLogin() }
                            catch (_: Exception) {
                                clearToken()
                                status = "Chưa xác nhận được liên kết. Quét lại thẻ giấy để kiểm tra trước khi thử lại."
                            } finally { busy = false }
                        }
                    }
                }) { Text("Ghép thẻ") }
            })
    }
    LazyColumn(contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
        item {
            Text("Ghép thẻ giấy thông minh", fontSize = 24.sp, fontWeight = FontWeight.SemiBold)
            Text("1. Quét QR trên thẻ giấy. 2. Khách mở Liên kết thẻ giấy trong app. 3. Quét mã ghép dùng một lần, kiểm tra và xác nhận.")
        }
        item {
            OutlinedButton(enabled = !busy, onClick = scanPaper, modifier = Modifier.fillMaxWidth()) {
                Text(if (paper == null) "1 · Quét thẻ giấy" else "1 · Đã quét thẻ giấy · Quét lại")
            }
            Button(enabled = !busy && paper != null, onClick = scanToken, modifier = Modifier.fillMaxWidth()) {
                Text("2 · Quét QR ghép thẻ từ app khách")
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(enabled = !busy, onClick = photoPaper, modifier = Modifier.weight(1f)) { Text("Ảnh thẻ giấy") }
                OutlinedButton(enabled = !busy && paper != null, onClick = photoToken, modifier = Modifier.weight(1f)) { Text("Ảnh mã ghép") }
            }
            Text("Mã ghép có hiệu lực tối đa 2 phút và chỉ dùng một lần.", fontSize = 12.sp)
            if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
            if (status.isNotBlank()) Text(status, fontSize = 13.sp)
        }
        if (selected != null) item {
            Surface(shape = RoundedCornerShape(16.dp), modifier = Modifier.fillMaxWidth()) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(selected.name.ifBlank { "Khách hàng" }, fontSize = 20.sp, fontWeight = FontWeight.SemiBold)
                    Text("Điện thoại · …${selected.last4}")
                    Text("Tiến độ: ${selected.cycle}/6 · Tổng lượt: ${selected.total}")
                    Text(if (remaining > 0) "Mã còn $remaining giây" else "Mã đã hết hạn. Quét mã mới.",
                        color = if (remaining > 0) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error)
                    Button(enabled = remaining > 0 && !busy, onClick = { confirm = true }, modifier = Modifier.fillMaxWidth()) { Text("3 · Xác nhận ghép thẻ") }
                }
            }
        }
    }
}
