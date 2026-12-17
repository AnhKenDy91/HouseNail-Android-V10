@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)

package sk.housenail.manager

import android.Manifest
import android.app.Activity
import android.app.DatePickerDialog
import android.app.KeyguardManager
import android.hardware.biometrics.BiometricPrompt
import android.os.Build
import android.os.CancellationSignal
import android.content.Context
import android.graphics.Bitmap
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color as AndroidColor
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.Image
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.text.input.KeyboardType
import java.time.Instant
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import com.google.zxing.integration.android.IntentIntegrator
import com.google.zxing.BarcodeFormat
import com.google.zxing.qrcode.QRCodeWriter
import com.google.zxing.integration.android.IntentResult
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.time.Duration
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import java.util.UUID

class MainActivity : ComponentActivity() {
    private val api = ApiClient()
    private val r93ReportReader = R93ReportReader(api)
    private var r93Session by mutableStateOf(UUID.randomUUID().toString())
    private val zone = ZoneId.of("Europe/Bratislava")
    private val dayFmt = DateTimeFormatter.ofPattern("yyyy-MM-dd", Locale.US)

    private var authenticated by mutableStateOf(false)
    private var offlineCandidate by mutableStateOf<R93LocalStore.Grant?>(null)
    private var offlineAccess by mutableStateOf<R93LocalStore.Grant?>(null)
    private var loginInFlight = false
    private var sessionCheckGeneration = 0
    private var retrySessionWhenOnline = false
    private var nextSessionRetryElapsed = 0L
    private var feedbackMessage by mutableStateOf<String?>(null)
    private var feedbackSession by mutableStateOf<String?>(null)
    private var staffAccount by mutableStateOf(false)
    private var bookingLoadGeneration = 0
    private val tabBookingDetails = mutableMapOf<Int, JSONObject>()
    private val tabMemberDetails = mutableMapOf<Int, String>()
    private val tabScreens = mutableMapOf<Int, String>()
    private var lockEnabled by mutableStateOf(false)
    private var deviceUnlocked by mutableStateOf(true)
    private var authenticating = false
    private var pendingDeviceUnlock: (() -> Unit)? = null
    private var actionLoading by mutableStateOf(false)
    private var dayLoading by mutableStateOf(false)
    private var dayRequestActive = false
    private val loading get() = actionLoading || dayLoading
    private var tab by mutableIntStateOf(0)
    private var selectedDay by mutableStateOf(LocalDate.now(zone))
    private var bookings by mutableStateOf<List<JSONObject>>(emptyList())
    private var members by mutableStateOf<List<JSONObject>>(emptyList())
    private var memberPage by mutableIntStateOf(1)
    private var memberTotal by mutableIntStateOf(0)
    private var memberQuery = ""
    private var memberLoading by mutableStateOf(false)
    private var memberRequest = 0
    private var memberHasMore by mutableStateOf(false)
    private var memberRefresh by mutableIntStateOf(0)
    private var bookingFilter by mutableStateOf("Cần phục vụ")
    private var bookingSearch by mutableStateOf("")
    private var timelineMode by mutableStateOf(true)
    private var selectedBooking by mutableStateOf<JSONObject?>(null)
    private var selectedMember by mutableStateOf<String?>(null)
    private var themeName by mutableStateOf("mint")
    private var lastSync by mutableStateOf<String?>(null)
    private var dayReadError by mutableStateOf(false)
    private var calendarNetwork: android.net.Network? = null
    private var calendarConnectionEpoch by mutableLongStateOf(0L)
    private var dayConfirmedEpoch = -1L
    private var dayConfirmedRevision = -1L
    private var dayConfirmedAt = -1L
    private var dayConfirmedTicket: HNNativeSession.Ticket? = null
    private var dayEventVersionR102: R102LiveVersion? = null
    private var daySnapshotReadAtR102 = -1L
    private var eventRevisionR102 by mutableLongStateOf(0L)
    private var dayFresh by mutableStateOf(false)
    private fun validatedCalendarNetwork():android.net.Network? {
        val manager=getSystemService(Context.CONNECTIVITY_SERVICE) as? android.net.ConnectivityManager ?: return null
        val network=manager.activeNetwork ?: return null
        return network.takeIf{manager.getNetworkCapabilities(it)?.hasCapability(android.net.NetworkCapabilities.NET_CAPABILITY_VALIDATED)==true}
    }
    private fun dayCurrent():Boolean = authenticated && deviceUnlocked &&
        HNNativeSession.isCurrent(dayConfirmedTicket) && dayConfirmedRevision == eventRevisionR102 &&
        R96ReadFreshness.current(calendarNetwork!=null&&validatedCalendarNetwork()==calendarNetwork,
            dayConfirmedEpoch,calendarConnectionEpoch,dayConfirmedAt,android.os.SystemClock.elapsedRealtime(),90_000L,dayReadError)
    private fun invalidateDayAuthority(){dayConfirmedRevision=-1L;dayConfirmedAt=-1L;dayConfirmedTicket=null;dayEventVersionR102=null;daySnapshotReadAtR102=-1L;dayFresh=false}
    private fun currentBooking(b:JSONObject):Boolean = dayCurrent() && b.opt("localSnapshotOnly") != true && b.optString("date")==selectedDay.format(dayFmt) &&
        bookings.any{it.optString("id")==b.optString("id")&&it.toString()==b.toString()}
    private fun openVerifiedBooking(b:JSONObject) {
        if(!authenticated||!deviceUnlocked||actionLoading)return
        val id=b.optString("id");val date=runCatching{LocalDate.parse(b.optString("date"))}.getOrNull()
        if(id.isBlank()||date==null){toast("Lịch chưa hợp lệ.");return}
        if(currentBooking(b)){selectedBooking=b;selectedMember=null;return}
        selectedBooking=null;selectedMember=null;tabBookingDetails.remove(1)
        screen="main";tab=1;selectCalendarDay(date);pendingAlertBookingId=id;reloadDay()
    }
    private fun dayCount(value: Int): String = if (lastSync == null) "—" else value.toString()
    private fun daySyncText(): String = when {
        dayReadError && lastSync!=null -> "Bản xác nhận lúc $lastSync · chỉ xem"
        dayReadError -> "Chưa tải được lịch. Hãy đồng bộ lại."
        lastSync == null -> "Đang kết nối dữ liệu"
        !dayFresh -> "Bản xác nhận lúc $lastSync · chỉ xem"
        else -> "Đồng bộ lúc $lastSync"
    }
    private var screen by mutableStateOf("main")
    private var printedCodeToBind by mutableStateOf<String?>(null)
    private var printedDigitalScan by mutableStateOf<String?>(null)
    private var paperHandoff by mutableStateOf<R93PaperPolicy.IssuedPaper?>(null)
    private fun openPaperAssignment(paper:String){
        if(!authenticated||!deviceUnlocked||Manager128Policy.paperCode(paper)!=paper)return
        paperHandoff=null
        smartPaper=null;smartProof=null;printedDigitalScan=null;printedCodeToBind=paper
        selectedMember=null;selectedBooking=null
        tab=3;screen="printed-cards"
    }
    private fun openAssignedPaper(issued:R93PaperPolicy.IssuedPaper){
        if(!authenticated||!deviceUnlocked||!R93PaperPolicy.matchesIssued(issued,issued.paper,issued.cardId,issued.createdAt))return
        paperHandoff=issued
        printedCodeToBind=null;printedDigitalScan=null;smartPaper=null;smartProof=null
        screen="main";selectedBooking=null;selectedMember=issued.paper;tab=3
        memberRefresh++;loadMembers()
    }
    private var memberPaperScan by mutableStateOf<Pair<String,String>?>(null)
    private var smartPaper by mutableStateOf<String?>(null)
    private var smartProof by mutableStateOf<String?>(null)
    private var qrPurpose = "member"
    private data class QrRequest(val session: String, val purpose: String, val paper: String?, val route: String, val tabIndex: Int)
    private var qrRequest by mutableStateOf<QrRequest?>(null)

    private fun openSmartLink(paper: String? = null) {
        if (!authenticated || !deviceUnlocked) return
        printedDigitalScan=null
        printedCodeToBind=null
        smartPaper = paper?.let(Manager128Policy::paperCode)
        smartProof = null
        selectedMember = null
        selectedBooking = null
        screen = "smart-printed-link"
    }
    private var reportPeriod by mutableStateOf("Tháng")
    private var reportAnchor by mutableStateOf(LocalDate.now(zone))
    private var staffReportInitialAnchor by mutableStateOf<LocalDate?>(null)
    private var staffReportOpenRevision by mutableIntStateOf(0)
    private var reportCustom by mutableStateOf<Pair<LocalDate, LocalDate>?>(null)
    private var reportTab by mutableStateOf("Tổng quan")
    private data class PendingReportExport(val csv:String,val range:R93ParityPolicy.Range,val version:String,val ticket:HNNativeSession.Ticket,val session:String)
    private var pendingReportExport: PendingReportExport? = null
    private var reportRows by mutableStateOf<List<JSONObject>>(emptyList())
    private var reportVisits by mutableStateOf<ServiceVisitSummary?>(null)
    private var r93FullReport by mutableStateOf<R93ReportReader.Entry?>(null)
    private var reportVisitError by mutableStateOf("")
    private var reportGeneration = 0
    private var insightGeneration = 0
    private var reportRange: Pair<LocalDate, LocalDate>? = null
    private var reportBusy by mutableStateOf(false)
    private var reportError by mutableStateOf("")
    private var reportConfirmedTicket:HNNativeSession.Ticket?=null
    private var reportConfirmedEpoch=-1L
    private var reportConfirmedAt=-1L
    private var reportConfirmed by mutableStateOf(false)
    private fun invalidateReportAuthority(){
        reportConfirmedTicket=null;reportConfirmedAt=-1L;reportConfirmed=false
    }
    private fun reportCurrent():Boolean = authenticated&&!staffAccount&&deviceUnlocked&&
        HNNativeSession.isCurrent(reportConfirmedTicket)&&
        R96ReadFreshness.current(calendarNetwork!=null&&validatedCalendarNetwork()==calendarNetwork,
            reportConfirmedEpoch,calendarConnectionEpoch,reportConfirmedAt,android.os.SystemClock.elapsedRealtime(),90_000L,reportError.isNotBlank())
    private var reportSelected by mutableStateOf<String?>(null)
    private var reportRefresh by mutableIntStateOf(0)
    private var insightRows by mutableStateOf<List<JSONObject>>(emptyList())
    private var insightVisits by mutableStateOf<ServiceVisitSummary?>(null)
    private var insightVisitError by mutableStateOf("")
    private var insightBusy by mutableStateOf(false)
    private var insightError by mutableStateOf("")
    private var insightSelected by mutableStateOf<String?>(null)
    private var insightRefresh by mutableIntStateOf(0)
    private var diagnostics by mutableStateOf("Chưa kiểm tra")
    private var diagnosticBusy by mutableStateOf(false)
    private var editorOpen by mutableStateOf(false)
    private var editorMoving by mutableStateOf<JSONObject?>(null)
    private var editorServiceId by mutableStateOf("")
    private var editorServices by mutableStateOf<List<JSONObject>>(emptyList())
    private var editorSlots by mutableStateOf<List<String>>(emptyList())
    private var editorDate by mutableStateOf(LocalDate.now(zone))
    private var editorTime by mutableStateOf("")
    private var editorName by mutableStateOf("")
    private var editorPhone by mutableStateOf("")
    private var editorEmail by mutableStateOf("")
    private var editorNote by mutableStateOf("")
    private var editorGuests by mutableStateOf(1)
    private var editorGuestLimit by mutableStateOf(1)
    private var editorNeedsVerification by mutableStateOf(false)

    private fun guestLimit(config: JSONObject): Int {
        val policy = config.optJSONObject("bookingCapacity") ?: return 1
        return if (!policy.optBoolean("groupEnabled", true)) 1
        else minOf(policy.optInt("capacity", 2), policy.optInt("maxGroupSize", 5)).coerceIn(1, 5)
    }
    private var editorBusy by mutableStateOf(false)
    private var editorSlotsBusy by mutableStateOf(false)
    private var editorCatalogBusy by mutableStateOf(false)
    private var editorSlotsEpoch by mutableLongStateOf(-1L)
    private var editorSlotsRevision by mutableLongStateOf(-1L)
    private var editorSlotsCheckedAt by mutableLongStateOf(-1L)
    private var editorReadAttempt = -1L
    private var editorCatalogEpoch = -1L
    private var editorCatalogRevision = -1L
    private var editorCatalogCheckedAt = -1L
    private var editorError by mutableStateOf("")
    private var editorRequestId = UUID.randomUUID().toString()
    private var editorRequestGeneration = 0
    private var bookingReviewEntry by mutableStateOf<HNBookingJournalR10824.Pending?>(null)
    private var bookingReviewSession by mutableStateOf("")
    private var bookingReviewVisible by mutableStateOf(false)
    private var bookingReviewBusy by mutableStateOf(false)
    private var bookingReviewMessage by mutableStateOf("")
    private var bookingReviewObserved by mutableStateOf<HNBookingContractR10824.Schedule?>(null)
    private var bookingReviewFirst: Long? = null
    private var bookingReviewChecked by mutableStateOf(-1L)
    private var bookingReviewEpoch = -1L
    private var bookingReviewRevision = -1L
    private var bookingReviewManual by mutableStateOf(false)
    private var bookingReviewClock by mutableStateOf(0L)

    private fun resetBookingReview() {
        bookingReviewEntry = null; bookingReviewSession = ""; bookingReviewVisible = false
        bookingReviewBusy = false; bookingReviewMessage = ""; bookingReviewObserved = null
        bookingReviewFirst = null; bookingReviewChecked = -1L; bookingReviewEpoch = -1L; bookingReviewRevision = -1L
        bookingReviewManual = false
    }

    // Only the verified account may access its encrypted unresolved write. Never resend it automatically.
    private fun inspectBookingReview(onClear: (() -> Unit)? = null) {
        if (!authenticated || !deviceUnlocked || bookingReviewBusy) return
        val ticket = runCatching { HNNativeSession.current() }.getOrElse { openLogin(); return }
        val session = r93Session
        bookingReviewBusy = true
        lifecycleScope.launch {
            try {
                val entry = withContext(Dispatchers.IO) { HNBookingJournalR10824.read(ticket) }
                if (session != r93Session || !authenticated || !HNNativeSession.isCurrent(ticket)) return@launch
                if (entry == null) {
                    resetBookingReview()
                    if (deviceUnlocked) onClear?.invoke()
                } else {
                    if (bookingReviewEntry != entry || bookingReviewSession != session) {
                        resetBookingReview()
                        bookingReviewEntry = entry
                        bookingReviewSession = session
                    }
                    editorOpen = false
                    bookingReviewVisible = true
                }
            } catch (e: kotlinx.coroutines.CancellationException) { throw e }
            catch (_: ApiClient.AuthException) { if (session == r93Session) openLogin() }
            catch (_: Exception) {
                if (session == r93Session) toast("Chưa đọc được nhật ký bảo vệ giao dịch. Không gửi thêm lịch; hãy liên hệ quản lý.")
            } finally { if (session == r93Session) bookingReviewBusy = false }
        }
    }

    private fun bookingReviewCanAcknowledge(): Boolean {
        val entry = bookingReviewEntry ?: return false
        return bookingReviewSession == r93Session && HNBookingContractR10824.evidenceCurrent(bookingReviewEpoch, calendarConnectionEpoch, bookingReviewRevision, eventRevisionR102) &&
            validatedCalendarNetwork() != null && lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED) &&
            HNBookingContractR10824.manualReviewReady(entry.createdAt, System.currentTimeMillis(),
                bookingReviewFirst, bookingReviewChecked, android.os.SystemClock.elapsedRealtime())
    }

    private fun recoverBookingReview(acknowledge: Boolean = false) {
        val entry = bookingReviewEntry ?: return
        if (!authenticated || !deviceUnlocked || editorBusy || actionLoading || bookingReviewBusy || bookingReviewSession != r93Session ||
            validatedCalendarNetwork() == null) return
        if (acknowledge && (!bookingReviewManual || !bookingReviewCanAcknowledge())) return
        val ticket = runCatching { HNNativeSession.current() }.getOrElse { openLogin(); return }
        val session = r93Session
        val epoch = calendarConnectionEpoch
        val network = validatedCalendarNetwork()
        val evidenceRevision = eventRevisionR102
        val previous = bookingReviewObserved
        bookingReviewBusy = true
        bookingReviewMessage = ""
        lifecycleScope.launch {
            try {
                val current = withContext(Dispatchers.IO) { HNBookingJournalR10824.lookup(api, ticket, entry) }
                if (!authenticated || !deviceUnlocked || session != r93Session || bookingReviewEntry != entry ||
                    !HNNativeSession.isCurrent(ticket) || epoch != calendarConnectionEpoch || network != validatedCalendarNetwork() ||
                    evidenceRevision != eventRevisionR102) {
                    if (session == r93Session) {
                        bookingReviewFirst = null; bookingReviewChecked = -1L; bookingReviewManual = false
                    }
                    return@launch
                }
                val matched = current != null && entry.matchesCurrent(current)
                val reviewed = acknowledge && previous == current && bookingReviewManual && bookingReviewCanAcknowledge()
                if (matched || reviewed) {
                    withContext(Dispatchers.IO) { HNBookingJournalR10824.finish(ticket, entry) }
                    if (session != r93Session || !HNNativeSession.isCurrent(ticket)) return@launch
                    resetBookingReview()
                    invalidateDayAuthority(); invalidateReportAuthority(); reportRefresh++; eventRevisionR102++
                    if (current != null) {
                        screen = "main"; tab = 1; selectedMember = null; selectedBooking = null
                        selectCalendarDay(LocalDate.parse(current.date))
                        pendingAlertBookingId = current.id
                    }
                    toast(if (matched) "Đã đối chiếu lịch với máy chủ. Không cần gửi lại."
                        else "Đã ghi nhận đối chiếu thủ công. Không tự gửi lại giao dịch cũ.")
                    reloadDay()
                } else {
                    val now = android.os.SystemClock.elapsedRealtime()
                    if (!HNBookingContractR10824.evidenceCurrent(bookingReviewEpoch, epoch, bookingReviewRevision, evidenceRevision) || bookingReviewFirst == null || previous != current)
                        bookingReviewFirst = now
                    bookingReviewEpoch = epoch; bookingReviewRevision = evidenceRevision; bookingReviewChecked = now; bookingReviewObserved = current
                    bookingReviewManual = false
                    bookingReviewMessage = if (current == null)
                        "Chưa tìm thấy mã lịch trong phạm vi kiểm tra. Điều này không chứng minh yêu cầu trước thất bại."
                        else "Lịch hiện tại khác yêu cầu ban đầu. Đối chiếu với lịch thực tế trước khi mở khóa."
                }
            } catch (e: kotlinx.coroutines.CancellationException) { throw e }
            catch (_: ApiClient.AuthException) { if (session == r93Session) openLogin() }
            catch (_: Exception) {
                if (session == r93Session) {
                    bookingReviewFirst = null; bookingReviewChecked = -1L; bookingReviewManual = false
                    bookingReviewMessage = "Chưa xác minh được giao dịch. Giữ nguyên nhật ký; hãy kiểm tra lại."
                }
            } finally { if (session == r93Session) bookingReviewBusy = false }
        }
    }

    @Composable
    private fun BookingRecoveryDialog() {
        val entry = bookingReviewEntry ?: return
        LaunchedEffect(entry.key, bookingReviewVisible) {
            while (bookingReviewVisible) { bookingReviewClock = android.os.SystemClock.elapsedRealtime(); delay(1000L) }
        }
        LaunchedEffect(entry.key, calendarConnectionEpoch) {
            if (!bookingReviewBusy && validatedCalendarNetwork() != null) recoverBookingReview()
        }
        LaunchedEffect(entry.key, calendarConnectionEpoch, eventRevisionR102) {
            if (!HNBookingContractR10824.evidenceCurrent(bookingReviewEpoch, calendarConnectionEpoch, bookingReviewRevision, eventRevisionR102)) {
                bookingReviewFirst = null; bookingReviewChecked = -1L; bookingReviewManual = false
            }
        }
        val ready = bookingReviewClock >= 0L && bookingReviewCanAcknowledge()
        AlertDialog(
            onDismissRequest = { if (!bookingReviewBusy) bookingReviewVisible = false },
            title = { Text("Đối chiếu giao dịch lịch hẹn") },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Không tạo, đổi hoặc hủy lại lịch khi chưa kiểm tra yêu cầu trước.")
                    Text(entry.expected.date + " · " + entry.expected.time)
                    Text("Mã lịch: " + entry.expected.id, fontSize = 11.sp)
                    if (bookingReviewBusy) LinearProgressIndicator(Modifier.fillMaxWidth())
                    if (bookingReviewMessage.isNotBlank()) Text(bookingReviewMessage, fontSize = 13.sp)
                    bookingReviewObserved?.let {
                        Text("Lịch hiện tại: " + it.date + " · " + it.time + " · " + when (it.status) {
                            "active" -> "Đã đặt"; "cancelled" -> "Đã hủy"; "completed" -> "Hoàn thành"; else -> "Không đến"
                        }, fontSize = 13.sp)
                    }
                    if (ready) Row(verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(checked = bookingReviewManual, onCheckedChange = { bookingReviewManual = it }, enabled = !bookingReviewBusy)
                        Text("Tôi đã kiểm tra và hiểu rằng kết quả yêu cầu cũ chưa được xác nhận.", fontSize = 12.sp)
                    } else if (bookingReviewChecked >= 0L) {
                        Text("Cần hai lần đọc cách nhau ít nhất 30 giây, sau tối thiểu 2 phút từ lúc gửi.", fontSize = 12.sp)
                    }
                }
            },
            confirmButton = {
                Column {
                    TextButton(onClick = { recoverBookingReview() }, enabled = !bookingReviewBusy && validatedCalendarNetwork() != null) { Text("Đối chiếu với máy chủ") }
                    if (ready) TextButton(onClick = { recoverBookingReview(true) },
                        enabled = bookingReviewManual && !bookingReviewBusy) { Text("Đã đối chiếu · mở khóa") }
                }
            },
            dismissButton = { TextButton(onClick = { bookingReviewVisible = false }, enabled = !bookingReviewBusy) { Text("Để sau") } }
        )
    }

    private fun performScheduleWrite(ticket: HNNativeSession.Ticket, entry: HNBookingJournalR10824.Pending,
                                     action: String, args: JSONArray): JSONObject {
        HNBookingJournalR10824.begin(ticket, entry)
        try {
            val receipt = api.callForSession(ticket, action, args)
            check(HNNativeSession.isCurrent(ticket) && entry.matchesReceipt(receipt)) { "Chưa đối chiếu được biên nhận lịch." }
            HNBookingJournalR10824.finish(ticket, entry)
            return receipt
        } catch (e: ApiClient.BookingRejected) {
            HNBookingJournalR10824.finish(ticket, entry)
            throw e
        }
    }

    // The verified schedule receipt is a display update, never a new edit authority.
    private fun scheduleDisplay(snapshot: JSONObject?, receipt: JSONObject): JSONObject? = runCatching {
        val source = receipt.optJSONObject("booking") ?: snapshot ?: return@runCatching null
        val row = JSONObject(source.toString())
        for (key in listOf("id", "date", "time", "endTime", "serviceId", "service", "guestCount", "status")) {
            if (receipt.has(key) && !receipt.isNull(key)) row.put(key, receipt.get(key))
        }
        row.put("localSnapshotOnly", true)
        row.takeIf { HNBookingJournalR10824.schedule(it) != null }
    }.getOrNull()

    private fun publishScheduleReceipt(row: JSONObject?, previousDay: String?) {
        bookingLoadGeneration++; dayRequestActive = false; dayLoading = false
        invalidateDayAuthority(); invalidateReportAuthority()
        val day = selectedDay.format(dayFmt)
        if (row != null) {
            val id = row.optString("id")
            val old = bookings.firstOrNull { it.optString("id") == id }
            val newer = old != null && (old.optInt("version", -1) > row.optInt("version", -1) ||
                old.optInt("operationRevision", -1) > row.optInt("operationRevision", -1))
            if (!newer) {
                val kept = bookings.filterNot { it.optString("id") == id }
                if (row.optString("date") == day) {
                    bookings = (kept + row).sortedWith(compareBy<JSONObject> { it.optString("time") }.thenBy { it.optString("id") })
                } else if (previousDay == day) bookings = kept
            }
        }
        reportRefresh++; eventRevisionR102++
        reloadDay()
    }
    private var pendingAlertBookingId: String? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val themePrefs = getSharedPreferences("housenail_v10", MODE_PRIVATE)
        val oldTheme = themePrefs.getString("theme", "mint")
        themeName = if (!themePrefs.getBoolean("iosPaletteMigrated", false) && oldTheme == "pearl") "mint"
            else R93ParityPolicy.managerTheme(oldTheme)
        themePrefs.edit().putString("theme", themeName).putBoolean("iosPaletteMigrated", true).apply()
        lockEnabled = getSharedPreferences("housenail_v10", MODE_PRIVATE).getBoolean("deviceLock", false)
        deviceUnlocked = !lockEnabled
        // Persist only exception classes and code locations; never Throwable.message.
        val crashPrefs = getSharedPreferences("hn_startup_diagnostics", MODE_PRIVATE)
        if (!crashPrefs.getBoolean("sanitized_v2", false)) {
            crashPrefs.edit().remove("last_crash").putBoolean("sanitized_v2", true).apply()
        }
        R108StartupCrashRecorder.install(crashPrefs)
        val previousCrash = crashPrefs.getString("last_crash", null)
        if (!previousCrash.isNullOrBlank()) {
            setContent {
                MaterialTheme {
                    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(20.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        Text("HouseNail · Chẩn đoán khởi động", fontSize = 22.sp, fontWeight = FontWeight.Bold)
                        Text("Ứng dụng đã gặp lỗi ở lần mở trước. Chụp màn hình hoặc sao chép thông tin này để sửa chính xác.")
                        SelectionContainer { Text(previousCrash, fontSize = 11.sp) }
                        Button(onClick = {
                            crashPrefs.edit().remove("last_crash").apply()
                            recreate()
                        }) { Text("Thử mở lại ứng dụng") }
                    }
                }
            }
            return
        }
        try {
            BookingAlerts.createChannel(this)
            handleBookingAlert(intent)
        } catch (e: Exception) {
            android.util.Log.e("HouseNailStartup", "Notification startup failed: " + e.javaClass.simpleName)
        }
        calendarNetwork=validatedCalendarNetwork()
        setContent { HouseNailV10() }
        verifySession()
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED){
                while(true){
                    val next=validatedCalendarNetwork()
                    if(next!=calendarNetwork){
                        calendarNetwork=next;calendarConnectionEpoch++
                        R93SmartReads.clear()
                        invalidateDayAuthority();invalidateReportAuthority()
                        if(authenticated&&deviceUnlocked&&next!=null)reloadDay()
                    }
                    if(R108StartupPolicy.shouldRetry(retrySessionWhenOnline,next!=null,
                        authenticated,loginInFlight,actionLoading,offlineAccess!=null,
                        android.os.SystemClock.elapsedRealtime(),nextSessionRetryElapsed))verifySession()
                    dayFresh=dayCurrent()
                    reportConfirmed=reportCurrent()
                    delay(1000L)
                }
            }
        }
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                val live = R102ManagerLive()
                var pending = true
                var nextCalendar = 0L
                var nextNotices = 0L
                var nextWidget = 0L
                try {
                    while (true) {
                        val eligible = authenticated && deviceUnlocked && validatedCalendarNetwork() != null
                        val ticket = if (eligible) runCatching { HNNativeSession.current() }.getOrNull() else null
                        live.tick(ticket)
                        val hint = live.consumeHint()
                        val now = android.os.SystemClock.elapsedRealtime()
                        if (hint) {
                            pending = true
                            eventRevisionR102++
                            invalidateDayAuthority()
                            invalidateReportAuthority()
                            R97SharedInboxReader.signal()
                        }
                        if (ticket != null && (pending || now >= nextCalendar || (dayConfirmedRevision != eventRevisionR102 && now >= nextCalendar - 50_000L)) &&
                            !dayRequestActive && !actionLoading) {
                            pending = false
                            nextCalendar = now + 60_000L
                            reloadDay(background = true)
                        }
                        if (ticket != null && (hint || now >= nextNotices) &&
                            BookingAlerts.enabled(this@MainActivity)) {
                            nextNotices = now + 120_000L
                            withContext(Dispatchers.IO) {
                                try { BookingAlerts.checkNow(this@MainActivity) }
                                catch (_: Exception) { /* No immediate retry on a failed version check. */ }
                            }
                        }
                        if (ticket != null && (hint || now >= nextWidget) && !staffAccount &&
                            selectedDay != LocalDate.now(zone) && HouseNailTodayWidget.installed(this@MainActivity)) {
                            nextWidget = now + 300_000L
                            refreshWidgetToday()
                        }
                        delay(1000L) // Local clock; D1 requests are separately gated.
                    }
                } finally { live.close() }
            }
        }
    }

    private fun verifySession() {
        if(!R108StartupPolicy.canVerify(authenticated,loginInFlight,actionLoading))return
        retrySessionWhenOnline=false
        offlineCandidate=null
        offlineAccess=null
        val generation=++sessionCheckGeneration
        actionLoading = true
        lifecycleScope.launch(Dispatchers.IO) {
            val expected=runCatching{HNNativeSession.current()}.getOrNull()
            try {
                // A missing token is still an authentication failure. Only skip
                // the network request when Android confirms there is no active network.
                if(expected!=null){
                    val networkManager=getSystemService(Context.CONNECTIVITY_SERVICE) as? android.net.ConnectivityManager
                    if(networkManager!=null&&networkManager.activeNetwork==null)
                        throw java.net.NoRouteToHostException()
                }
                val role = api.verifyOwnerSession()
                withContext(Dispatchers.Main) {
                    if(generation!=sessionCheckGeneration || loginInFlight) return@withContext
                    r93Session = UUID.randomUUID().toString()
                    staffAccount = role == "staff"
                    if (staffAccount) HouseNailTodayWidget.clear(this@MainActivity)
                    authenticated = true
                    BookingAlerts.start(this@MainActivity, staffAccount)
                    // Cold-start notification routes wait for a verified account.
                    handleBookingAlert(intent)
                    BookingAlerts.requestPermissionIfNeeded(this@MainActivity)
                    lifecycleScope.launch(Dispatchers.IO) {
                        try { BookingAlerts.checkNow(this@MainActivity) } catch (_: Exception) {}
                    }
                    reloadDay()
                }
            } catch (_: ApiClient.AuthException) {
                withContext(Dispatchers.Main) { if(generation==sessionCheckGeneration) openLogin() }
            } catch (e: kotlinx.coroutines.CancellationException) { throw e }
            catch (e: Exception) {
                val connectivity=e is java.net.UnknownHostException||e is java.net.ConnectException||
                    e is java.net.SocketTimeoutException||e is java.net.NoRouteToHostException
                val grant=if(connectivity&&HNNativeSession.isCurrent(expected))R93LocalStore.grant() else null
                withContext(Dispatchers.Main) {
                    if(generation==sessionCheckGeneration&&!loginInFlight&&HNNativeSession.isCurrent(expected)){
                        if(!connectivity)R93LocalStore.invalidateGrant()
                        offlineCandidate=grant
                        retrySessionWhenOnline=connectivity
                        nextSessionRetryElapsed=android.os.SystemClock.elapsedRealtime()+30_000L
                        if(grant==null)toast("Không xác minh được phiên. Kiểm tra mạng và thử lại.")
                    }
                }
            } finally {
                withContext(Dispatchers.Main) { if(generation==sessionCheckGeneration) actionLoading = false }
            }
        }
    }

    private fun clearCalendarSnapshot() {
        invalidateDayAuthority()
        bookings = emptyList()
        lastSync = null
        selectedBooking = null
        tabBookingDetails.clear()
    }

    private fun selectCalendarDay(day: LocalDate) {
        if (day == selectedDay) return
        bookingLoadGeneration++
        dayRequestActive = false
        dayLoading = false
        dayReadError = false
        pendingAlertBookingId = null
        clearCalendarSnapshot()
        selectedDay = day
    }

    private fun validatedDayRows(day: String, rows: JSONArray): List<JSONObject> {
        val list = (0 until rows.length()).map { index ->
            rows.optJSONObject(index) ?: throw IllegalArgumentException("Dữ liệu lịch không hợp lệ.")
        }
        return HNCalendarReadPolicy.validate(day, list, { it.opt("id") as? String }, { it.opt("date") as? String })
    }

    private fun reloadDay(background: Boolean = false) {
        if (!authenticated) return
        if (background && (dayRequestActive || actionLoading)) return
        dayRequestActive = true
        dayLoading = lastSync == null
        val day = selectedDay.format(dayFmt)
        val generation = ++bookingLoadGeneration
        val requestedRevision = eventRevisionR102
        val session=r93Session
        val epoch=calendarConnectionEpoch
        val network=validatedCalendarNetwork()
        val startingTicket=runCatching{HNNativeSession.current()}.getOrElse{dayRequestActive=false;dayLoading=false;openLogin();return}
        if(network==null){
            invalidateDayAuthority();dayReadError=true;dayRequestActive=false;dayLoading=false
            if(!background)toast("Mất kết nối. Dữ liệu đã xác minh chỉ để xem.")
            return
        }
        val priorVersionR102 = dayEventVersionR102
        val priorRowsR102 = bookings
        // Time-dependent booking permissions must be re-evaluated even when
        // no row changed. Never extend the age of a full snapshot on a probe.
        val ageR102 = android.os.SystemClock.elapsedRealtime() - daySnapshotReadAtR102
        val mayReuseR102 = background && priorVersionR102 != null && lastSync != null &&
            daySnapshotReadAtR102 >= 0L && ageR102 in 0L until 300_000L &&
            !dayReadError && dayConfirmedEpoch == epoch && HNNativeSession.isCurrent(dayConfirmedTicket)
        lifecycleScope.launch(Dispatchers.IO) {
            try {
                check(HNNativeSession.isCurrent(startingTicket))
                val identity=api.verifiedSessionScope()
                check(HNNativeSession.isCurrent(startingTicket))
                fun version(): R102LiveVersion? = try { R102LiveVersion.read(api, startingTicket, identity) }
                    catch (e: java.io.IOException) { if (background) throw e else null }
                val beforeR102 = version()
                val reuseR102 = mayReuseR102 && beforeR102 != null && priorVersionR102 == beforeR102
                val list = if (reuseR102) priorRowsR102 else validatedDayRows(day, R93SmartReads.calendar(api,day,day))
                val afterR102 = if (reuseR102) beforeR102 else try { version() } catch (_: java.io.IOException) { null }
                check(HNNativeSession.isCurrent(startingTicket)&&api.verifiedSessionScope()==identity&&HNNativeSession.isCurrent(startingTicket))
                withContext(Dispatchers.Main) {
                    if (!HNCalendarReadPolicy.accepts(day, selectedDay.format(dayFmt), generation, bookingLoadGeneration, authenticated)||
                        session!=r93Session||epoch!=calendarConnectionEpoch||network!=validatedCalendarNetwork()||!HNNativeSession.isCurrent(startingTicket)) return@withContext
                    if (requestedRevision != eventRevisionR102 || (beforeR102 != null && afterR102 != null && beforeR102 != afterR102)) {
                        invalidateDayAuthority()
                        dayRequestActive = false; dayLoading = false
                        return@withContext
                    }
                    if(bookings.map{it.toString()}!=list.map{it.toString()})bookings=list
                    dayReadError = false
                    dayEventVersionR102 = beforeR102?.takeIf { it == afterR102 }
                    if (!reuseR102) daySnapshotReadAtR102 = android.os.SystemClock.elapsedRealtime()
                    dayConfirmedTicket=startingTicket;dayConfirmedAt=android.os.SystemClock.elapsedRealtime();dayConfirmedEpoch=epoch;dayConfirmedRevision=requestedRevision;dayFresh=dayCurrent()
                    if (!staffAccount) HouseNailTodayWidget.save(this@MainActivity, day, list)
                    val openID = selectedBooking?.optString("id")
                    if (!openID.isNullOrEmpty()) {
                        val latest=list.firstOrNull { it.optString("id") == openID }
                        if(selectedBooking?.toString()!=latest?.toString())selectedBooking=latest
                    }
                    val latestById = list.associateBy { it.optString("id") }
                    for (key in tabBookingDetails.keys.toList()) {
                        val latest = latestById[tabBookingDetails[key]?.optString("id")]
                        if (latest == null) tabBookingDetails.remove(key) else tabBookingDetails[key] = latest
                    }
                    lastSync = java.time.LocalTime.now(zone).format(DateTimeFormatter.ofPattern("HH:mm"))
                    val id = pendingAlertBookingId
                    if (!id.isNullOrBlank()) {
                        pendingAlertBookingId = null
                        if(tab==1&&screen=="main"){
                            selectedBooking = list.firstOrNull { it.optString("id") == id }
                            selectedBooking?.let { bookingFilter = bookingCategory(it) }
                            if(selectedBooking==null)toast("Lịch không còn trong ngày đã xác minh hoặc bạn không có quyền xem.")
                            bookingSearch = ""
                        }
                    }
                }
            } catch (_: ApiClient.AuthException) {
                withContext(Dispatchers.Main) { if (generation == bookingLoadGeneration && authenticated) openLogin() }
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                withContext(Dispatchers.Main) {
                    if (HNCalendarReadPolicy.accepts(day, selectedDay.format(dayFmt), generation, bookingLoadGeneration, authenticated)) {
                        val retain=R96ReadFreshness.retainTransportFailure(session==r93Session&&HNNativeSession.isCurrent(startingTicket),e is java.io.IOException)
                        invalidateDayAuthority()
                        if(!retain)clearCalendarSnapshot()
                        dayReadError = true
                        if (!background) toast("Không tải được lịch. Hãy đồng bộ lại.")
                    }
                }
            } finally {
                withContext(Dispatchers.Main) { if (generation == bookingLoadGeneration) {
                    dayRequestActive = false
                    dayLoading = false
                } }
            }
        }
    }

    private suspend fun refreshWidgetToday() {
        val today = LocalDate.now(zone)
        if (selectedDay == today) {
            reloadDay(background = true)
            return
        }
        val generation = bookingLoadGeneration
        val day = today.format(dayFmt)
        try {
            val rows = withContext(Dispatchers.IO) { validatedDayRows(day, api.callArray("adminList", JSONArray().put(day).put(day))) }
            if (authenticated && !staffAccount && generation == bookingLoadGeneration && selectedDay != today) {
                HouseNailTodayWidget.save(this, day, rows)
            }
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (_: Exception) {
            // Keep the last widget snapshot until another successful read.
        }
    }

    private fun loadMembers(query: String = memberQuery, loadMore: Boolean = false, preservePages: Boolean = true, silent: Boolean = false) {
        if (loadMore && (memberLoading || !memberHasMore)) return
        val request = ++memberRequest
        memberLoading = true
        val requested = if (loadMore) memberQuery else query
        val lastPage = if (!loadMore && preservePages && requested == memberQuery) memberPage else 1
        val firstPage = if (loadMore) memberPage + 1 else 1
        val current = if (loadMore) members else emptyList()
        lifecycleScope.launch {
            try {
                val loaded = current.toMutableList()
                var page = firstPage
                var result: JSONObject
                do {
                    result = withContext(Dispatchers.IO) {
                        R93SmartReads.members(api,page,requested)
                    }
                    if (request != memberRequest) return@launch
                    val items = result.optJSONArray("items") ?: JSONArray()
                    loaded += (0 until items.length()).mapNotNull { items.optJSONObject(it) }
                    page = result.optInt("page", page) + 1
                } while (page <= lastPage && (page - 1) * result.optInt("pageSize", 250) < result.optInt("total"))
                members = loaded.distinctBy { it.optString("cardId") }
                memberTotal = result.optInt("total", members.size)
                memberPage = page - 1
                memberHasMore = memberPage * result.optInt("pageSize", 250) < memberTotal
                memberQuery = requested
            } catch (_: ApiClient.AuthException) {
                if (request == memberRequest) openLogin()
            } catch (e: Exception) {
                if (request == memberRequest && !silent) toast(e.message ?: "Không tải được khách hàng.")
            } finally {
                if (request == memberRequest) memberLoading = false
            }
        }
    }

    private fun effectiveTier(card: JSONObject): String {
        val saved = card.optString("vipTier")
        if (saved in listOf("standard", "silver", "gold", "vip")) return saved
        return when (card.optInt("totalVisits")) {
            in 0..4 -> "standard"
            in 5..14 -> "silver"
            in 15..29 -> "gold"
            else -> "vip"
        }
    }

    private fun mutateMember(action: String, args: JSONArray, success: String, expectedSession: String, returnToList: Boolean = false) {
        if (expectedSession != r93Session || !authenticated || !deviceUnlocked || staffAccount || actionLoading || editorBusy || bookingReviewBusy || validatedCalendarNetwork() == null) return
        val ticket = runCatching { HNNativeSession.current() }.getOrElse { openLogin(); return }
        val identity = HNNativeSession.verifiedScope(ticket) ?: return
        if (!identity.startsWith("owner\n")) return
        val session = r93Session
        val member = selectedMember ?: return
        val id = args.optString(0)
        if (id.isBlank()) return
        actionLoading = true
        lifecycleScope.launch(Dispatchers.IO) {
            try {
                check(HNNativeSession.isCurrent(ticket) && api.verifiedSessionScope() == identity && HNNativeSession.isCurrent(ticket))
                val before = api.callForSession(ticket, "adminLoyaltyFind", JSONArray().put(id)).getJSONArray("_value")
                check(before.length() == 1)
                val row = before.getJSONObject(0)
                check(row.opt("cardId") == id)
                val issued = row.optString("createdAt")
                check(issued.isNotBlank() && issued != "null")
                fun tier(value: JSONObject) = value.optString("vipTier").takeIf { it in listOf("standard","silver","gold","vip") } ?: "auto"
                fun lock(value: JSONObject) = value.optString("lockStatus","active").ifBlank { "active" }
                when (action) {
                    "adminLoyaltySetVipTier" -> check(args.opt(3) == issued && args.opt(2) == tier(row))
                    "adminLoyaltySetLock" -> check(args.opt(3) == issued && args.opt(4) == lock(row))
                    "adminLoyaltyDeleteCard" -> {
                        val expected = args.getJSONObject(1)
                        check(expected.opt("cardId") == id && expected.opt("createdAt") == issued &&
                            HNBookingContractR10824.nonnegativeInt(expected.opt("totalVisits")) != null &&
                            HNBookingContractR10824.nonnegativeInt(row.opt("totalVisits")) ==
                                HNBookingContractR10824.nonnegativeInt(expected.opt("totalVisits")))
                    }
                    else -> error("Unsupported member mutation")
                }
                check(HNNativeSession.isCurrent(ticket) && HNNativeSession.verifiedScope(ticket) == identity)
                api.callForSession(ticket, action, args)
                val after = api.callForSession(ticket, "adminLoyaltyFind", JSONArray().put(id)).getJSONArray("_value")
                if (action == "adminLoyaltyDeleteCard") check(after.length() == 0)
                else {
                    check(after.length() == 1)
                    val updated = after.getJSONObject(0)
                    check(updated.opt("cardId") == id && updated.opt("createdAt") == issued)
                    if (action == "adminLoyaltySetVipTier") check(tier(updated) == args.optString(1))
                    else check(lock(updated) == if (args.opt(1) == true) "locked" else "active")
                }
                withContext(Dispatchers.Main) {
                    if (session != r93Session || !authenticated || !HNNativeSession.isCurrent(ticket)) return@withContext
                    if (returnToList && selectedMember == member) selectedMember = null
                    memberRefresh++; eventRevisionR102++; invalidateDayAuthority(); invalidateReportAuthority()
                    loadMembers(memberQuery)
                    toast(success)
                }
            } catch (e: kotlinx.coroutines.CancellationException) { throw e }
            catch (_: ApiClient.AuthException) {
                withContext(Dispatchers.Main) { if (session == r93Session && authenticated) openLogin() }
            } catch (_: Exception) {
                withContext(Dispatchers.Main) {
                    if (session == r93Session && authenticated) {
                        memberRefresh++; eventRevisionR102++; invalidateDayAuthority(); invalidateReportAuthority()
                        toast("Chưa xác nhận được thay đổi thẻ. Hãy đối chiếu dữ liệu mới nhất trước khi thử lại.")
                    }
                }
            } finally {
                withContext(Dispatchers.Main) { if (session == r93Session) actionLoading = false }
            }
        }
    }

    private fun verifiedAttendanceRow(ticket: HNNativeSession.Ticket, snapshot: JSONObject, projection: JSONObject?): JSONObject {
        val day = snapshot.getString("date")
        val id = snapshot.getString("id")
        val version = requireNotNull(HNBookingContractR10824.nonnegativeInt(snapshot.opt("version")))
        val revision = HNBookingContractR10824.nonnegativeInt(snapshot.opt("operationRevision")) ?: -1
        val row = projection ?: run {
            val rows = api.fullSmartRead(ticket, "adminList", JSONArray().put(day).put(day)).getJSONArray("_value")
            validatedDayRows(day, rows).single { it.opt("id") == id }
        }
        check(HNNativeSession.isCurrent(ticket) && row.opt("id") == id && row.opt("date") == day &&
            row.opt("localSnapshotOnly") != true &&
            (HNBookingContractR10824.nonnegativeInt(row.opt("version")) ?: -1) >= version &&
            (HNBookingContractR10824.nonnegativeInt(row.opt("operationRevision")) ?: -1) >= revision)
        return row
    }

    private fun publishAttendanceRow(row: JSONObject) {
        bookingLoadGeneration++; dayRequestActive = false; dayLoading = false
        invalidateDayAuthority(); invalidateReportAuthority()
        if (row.opt("date") == selectedDay.format(dayFmt)) {
            bookings = bookings.map { old ->
                if (old.opt("id") == row.opt("id") &&
                    (old.optInt("version", -1) <= row.optInt("version", -1)) &&
                    (old.optInt("operationRevision", -1) <= row.optInt("operationRevision", -1))) row else old
            }
            if (selectedBooking?.opt("id") == row.opt("id")) selectedBooking = bookings.firstOrNull { it.opt("id") == row.opt("id") }
        }
        reportRefresh++; eventRevisionR102++
        reloadDay()
    }

    private fun mutate(action: String, args: JSONArray, success: String, snapshot: JSONObject, expectedSession: String) {
        if (expectedSession != r93Session) return
        val booking=selectedBooking ?: return
        if (booking.toString() != snapshot.toString()) { toast("Lịch đã thay đổi. Hãy xác nhận lại."); return }
        val ticket=dayConfirmedTicket
        val version = HNBookingContractR10824.nonnegativeInt(booking.opt("version"))
        if(actionLoading||editorBusy||bookingReviewBusy||ticket==null||version==null||!currentBooking(booking)||args.optString(0)!=booking.optString("id")){
            toast("Hãy đồng bộ lịch trước khi thao tác.");return
        }
        val cancel = action == "adminEdit" && args.optString(1) == "cancel"
        val expectedVersion = if (cancel) args.opt(4) else args.optJSONObject(if (action == "adminUndoAttendance") 1 else 2)?.opt("version")
        if (HNBookingContractR10824.nonnegativeInt(expectedVersion) != version) {
            toast("Lịch đã thay đổi. Hãy mở lại xác nhận."); reloadDay(); return
        }
        val session=r93Session
        actionLoading = true
        invalidateDayAuthority()
        lifecycleScope.launch(Dispatchers.IO) {
            try {
                val entry = if (cancel) {
                    val prior = requireNotNull(HNBookingJournalR10824.schedule(booking))
                    HNBookingJournalR10824.newEntry("cancel", prior.copy(status = "cancelled"), prior.date, prior.time, version)
                } else null
                val receipt = if (entry != null) performScheduleWrite(ticket, entry, action, args)
                    else api.callForSession(ticket,action,args)
                val row = if (cancel) scheduleDisplay(booking, receipt) else {
                    check(receipt.opt("ok") == true && receipt.opt("id") == booking.opt("id"))
                    val updated = verifiedAttendanceRow(ticket, booking, receipt.optJSONObject("booking"))
                    when (action) {
                        "adminSetBookingOutcome" -> {
                            val expected = if (booking.noShow()) "" else "no_show"
                            check(receipt.opt("attendanceOutcome") == expected && updated.noShow() != booking.noShow())
                        }
                        "adminUndoAttendance" -> check(!updated.completed())
                        else -> error("Unsupported booking mutation")
                    }
                    updated
                }
                withContext(Dispatchers.Main) {
                    if(session!=r93Session||!HNNativeSession.isCurrent(ticket))return@withContext
                    toast(success)
                    if (selectedBooking?.optString("id") == booking.optString("id")) selectedBooking = null
                    if (cancel) publishScheduleReceipt(row, booking.optString("date"))
                    else publishAttendanceRow(requireNotNull(row))
                }
            } catch (_: ApiClient.AuthException) {
                withContext(Dispatchers.Main) { if(session==r93Session)openLogin() }
            } catch(e:kotlinx.coroutines.CancellationException){throw e}
            catch (_: Exception) {
                withContext(Dispatchers.Main) {
                    if(session==r93Session){
                        toast("Chưa xác nhận được thao tác. Đối chiếu lịch trước khi thử lại.")
                        reloadDay()
                        if (cancel) inspectBookingReview()
                    }
                }
            } finally {
                withContext(Dispatchers.Main) { if(session==r93Session)actionLoading = false }
            }
        }
    }

    private fun openLogin() {
        if(loginInFlight) return
        loginInFlight=true
        retrySessionWhenOnline=false
        offlineCandidate=null
        offlineAccess=null
        sessionCheckGeneration++
        actionLoading=false
        feedbackMessage=null
        feedbackSession=null
        r93Session = UUID.randomUUID().toString()
        authenticated = false
        HNNativeSession.invalidate()
        R93SmartReads.clear()
        R93LocalStore.invalidateGrant()
        R93LocalStore.clearData()
        HNVerifiedCache.clear()
        resetBookingReview()
        editorRequestGeneration++
        editorOpen = false
        editorMoving = null
        editorServices = emptyList()
        editorSlots = emptyList()
        editorBusy = false
        editorSlotsBusy = false
        editorCatalogBusy = false
        editorSlotsEpoch = -1L; editorSlotsCheckedAt = -1L
        editorName = ""
        editorPhone = ""
        editorEmail = ""
        editorNote = ""
        printedCodeToBind = null; printedDigitalScan=null;memberPaperScan=null;paperHandoff=null
        smartPaper = null
        smartProof = null
        qrPurpose = "member"
        qrRequest = null
        reportSelected = null
        insightSelected = null
        dayLoading = false
        dayRequestActive = false
        bookingLoadGeneration++
        reportGeneration++
        invalidateReportAuthority()
        insightGeneration++
        reportRange = null
        pendingReportExport = null
        reportCustom = null
        reportPeriod = "Tháng"
        reportAnchor = LocalDate.now(zone)
        staffReportInitialAnchor = null
        staffReportOpenRevision = 0
        reportTab = "Tổng quan"
        reportRows = emptyList()
        insightRows = emptyList()
        reportVisits = null
        r93FullReport = null
        insightVisits = null
        reportVisitError = ""
        insightVisitError = ""
        reportBusy = false
        insightBusy = false
        reportError = ""
        insightError = ""
        memberRequest++
        memberLoading = false
        clearCalendarSnapshot()
        dayReadError = false
        staffAccount = false
        members = emptyList()
        memberPage = 1
        memberTotal = 0
        memberHasMore = false
        memberQuery = ""
        selectedBooking = null
        selectedMember = null
        tabBookingDetails.clear()
        tabMemberDetails.clear()
        tabScreens.clear()
        bookingSearch = ""
        bookingFilter = "Cần phục vụ"
        screen = "main"
        pendingAlertBookingId=null
        clearAlertIntent(intent)
        tab = if (intent.action == HouseNailTodayWidget.OPEN_TODAY) 1 else 0
        HouseNailTodayWidget.clear(this)
        BookingAlerts.markLoggedOut(this)
        startActivityForResult(Intent(this, LoginActivity::class.java), 4101)
    }

    private fun clearAlertIntent(next:Intent?){
        next?.removeExtra("hn_open_manager_inbox")
        next?.removeExtra("hn_from_booking_alert")
        next?.removeExtra("hn_alert_scope")
        next?.removeExtra("hn_booking_date")
        next?.removeExtra("hn_booking_id")
    }
    private fun handleBookingAlert(next: Intent?) {
        val fromNotice=next?.getBooleanExtra("hn_open_manager_inbox",false)==true||
            next?.getBooleanExtra("hn_from_booking_alert",false)==true
        if(fromNotice){
            if(!authenticated)return
            if(!BookingAlerts.matchesCurrentAlert(this,next?.getStringExtra("hn_alert_scope"))){
                clearAlertIntent(next);return
            }
        }
        if(next?.getBooleanExtra("hn_open_manager_inbox",false)==true){
            clearAlertIntent(next)
            pendingAlertBookingId=null;selectedBooking=null;selectedMember=null
            screen="inbox"
            return
        }
        if (next?.action == HouseNailTodayWidget.OPEN_TODAY) {
            pendingAlertBookingId = null
            selectCalendarDay(LocalDate.now(zone))
            bookingFilter = "Cần phục vụ"
            bookingSearch = ""
            tab = 1
            screen = "main"
            selectedBooking = null
            selectedMember = null
            tabBookingDetails.remove(1)
            return
        }
        if (next?.getBooleanExtra("hn_from_booking_alert", false) != true) return
        val date = next.getStringExtra("hn_booking_date")
        val bookingId = next.getStringExtra("hn_booking_id")
        val parsed = runCatching { LocalDate.parse(date) }.getOrNull()
        if (parsed != null) selectCalendarDay(parsed)
        if (!bookingId.isNullOrBlank() && !bookingId.startsWith("summary_") && !bookingId.startsWith("test_")) {
            pendingAlertBookingId = bookingId
        }
        tab = 1
        screen = "main"
        selectedBooking = null
        selectedMember = null
        clearAlertIntent(next)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleBookingAlert(intent)
        if (authenticated) reloadDay()
    }

    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        if (requestCode == 4104) {
            val pending = pendingReportExport
            pendingReportExport = null
            val uri = data?.data
            if (resultCode == Activity.RESULT_OK && uri != null && pending != null && authenticated && !staffAccount &&
                pending.session==r93Session&&HNNativeSession.isCurrent(pending.ticket)) {
                lifecycleScope.launch {
                    try {
                        val verified=withContext(Dispatchers.IO){
                            check(HNNativeSession.isCurrent(pending.ticket)&&api.verifyOwnerSession()=="owner")
                            r93ReportReader.read(pending.range,force=true)
                        }
                        check(pending.session==r93Session&&authenticated&&!staffAccount&&HNNativeSession.isCurrent(pending.ticket))
                        if(verified.version!=pending.version){toast("Báo cáo đã thay đổi. Hãy xuất lại bản mới.");reportRefresh++;return@launch}
                        withContext(Dispatchers.IO){
                            check(HNNativeSession.isCurrent(pending.ticket))
                            requireNotNull(contentResolver.openOutputStream(uri,"wt")).use{out->
                                check(HNNativeSession.isCurrent(pending.ticket))
                                out.write(pending.csv.toByteArray(Charsets.UTF_8))
                            }
                        }
                        toast("Đã xuất báo cáo CSV.")
                    }catch(e:kotlinx.coroutines.CancellationException){throw e}
                    catch(_:Exception){toast("Chưa xuất được báo cáo. Hãy xác minh lại dữ liệu.")}
                }
            }
            return
        }
        if (requestCode == 4103) {
            authenticating = false
            if (resultCode == Activity.RESULT_OK) {
                deviceUnlocked = true
                val callback = pendingDeviceUnlock
                pendingDeviceUnlock = null
                callback?.invoke()
            } else pendingDeviceUnlock = null
            return
        }
        if (requestCode == 4105) {
            val request = qrRequest ?: return
            val uri = data?.data
            if (resultCode != Activity.RESULT_OK || uri == null || !qrCurrent(request)) {
                if (qrRequest === request) qrRequest = null
                return
            }
            lifecycleScope.launch {
                try {
                    val raw = withContext(Dispatchers.IO) { R93QrPhotoReader.read(contentResolver, uri) }
                    if (qrRequest === request && qrCurrent(request)) acceptQrResult(raw, request)
                } catch (e: kotlinx.coroutines.CancellationException) { throw e }
                catch (_: Exception) {
                    if (qrRequest === request && qrCurrent(request)) toast("Không đọc được một mã QR duy nhất trong ảnh. Hãy chọn ảnh rõ hơn.")
                } finally {
                    if (qrRequest === request) qrRequest = null
                }
            }
            return
        }
        val scan = IntentIntegrator.parseActivityResult(requestCode, resultCode, data)
        if (scan != null) {
            val request = qrRequest
            qrRequest = null
            qrPurpose = "member"
            if (request != null && qrCurrent(request)) scan.contents?.let { acceptQrResult(it, request) }
            return
        }
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == 4101) {
            loginInFlight=false
            // A native sign-in result alone does not establish a server-verified role.
            if(resultCode == Activity.RESULT_OK) verifySession()
        }
    }

    private fun qrCurrent(request: QrRequest): Boolean =
        authenticated && r93Session == request.session && screen == request.route &&
            tab == request.tabIndex && (request.purpose != "proof" || smartPaper == request.paper) &&
            (request.purpose != "assignment-digital" || printedCodeToBind==request.paper) &&
            (request.purpose != "member-paper" || (selectedMember!=null&&selectedMember==request.paper))

    private fun acceptQrResult(raw: String, request: QrRequest) {
        if (!qrCurrent(request)) return
        when (request.purpose) {
            "member-paper" -> {
                val lookup=selectedMember?:return
                val code=memberIdentifier(raw)?.let(Manager128Policy::paperCode)
                if(code==null)toast("Hãy quét mã QR thẻ giấy HouseNail.")else memberPaperScan=lookup to code
            }
            "assignment-paper" -> {
                if(screen!="printed-cards"||staffAccount)return
                val paper=memberIdentifier(raw)?.let(Manager128Policy::paperCode)
                if(paper==null)toast("Hãy quét QR thẻ giấy HouseNail.")else{printedDigitalScan=null;printedCodeToBind=paper}
            }
            "assignment-digital" -> {
                if(screen!="printed-cards"||printedCodeToBind==null)return
                val proof=Manager128Policy.linkProof(raw)
                if(proof!=null){val paper=printedCodeToBind;openSmartLink(paper);smartProof=proof}
                else{
                    val digital=memberIdentifier(raw)?.takeIf{it.matches(Regex("HN[A-F0-9]{32}"))}
                    if(digital==null)toast("Hãy quét QR điện tử trong tài khoản khách.")else printedDigitalScan=digital
                }
            }
            "paper" -> {
                if (screen != "smart-printed-link") return
                smartProof = null
                val paper = memberIdentifier(raw)?.let(Manager128Policy::paperCode)
                if (paper == null) toast("Hãy quét mã QR trên thẻ giấy HouseNail.") else smartPaper = paper
            }
            "proof" -> {
                if (screen != "smart-printed-link" || smartPaper == null) return
                val proof = Manager128Policy.linkProof(raw)
                if (proof == null) toast("Khách cần mở mã Liên kết thẻ giấy trong app.") else smartProof = proof
            }
            else -> {
                val phone = memberIdentifier(raw)
                if (phone == null) toast("Mã QR không hợp lệ.")
                else { paperHandoff=null;selectedBooking=null;screen="main";selectedMember = phone; tab = 3 }
            }
        }
    }
    private fun startQrPhoto(purpose: String = "member") {
        if (!authenticated || !deviceUnlocked) return
        qrRequest = QrRequest(r93Session, purpose, when(purpose){"assignment-digital"->printedCodeToBind;"member-paper"->selectedMember;else->smartPaper}, screen, tab)
        try {
            startActivityForResult(Intent(Intent.ACTION_GET_CONTENT).apply {
                type = "image/*"
                addCategory(Intent.CATEGORY_OPENABLE)
            }, 4105)
        } catch (_: Exception) {
            qrRequest = null
            toast("Không mở được thư viện ảnh.")
        }
    }
    private fun startQr(purpose: String = "member") {
        if (!authenticated || !deviceUnlocked) return
        qrPurpose = purpose
        qrRequest = QrRequest(r93Session, purpose, when(purpose){"assignment-digital"->printedCodeToBind;"member-paper"->selectedMember;else->smartPaper}, screen, tab)
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(arrayOf(Manifest.permission.CAMERA), 4102)
            return
        }
        IntentIntegrator(this).apply {
            setDesiredBarcodeFormats(IntentIntegrator.QR_CODE)
            setPrompt(when (purpose) {
                "paper" -> "Quét QR trên thẻ giấy HouseNail"
                "proof" -> "Quét mã GHÉP THẺ từ app khách"
                else -> "Quét mã HouseNail"
            })
            setBeepEnabled(true)
            setOrientationLocked(false)
            initiateScan()
        }
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<String>, results: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, results)
        if (requestCode == 4102) {
            val request = qrRequest
            if (results.firstOrNull() == PackageManager.PERMISSION_GRANTED && request != null && qrCurrent(request)) startQr(request.purpose)
            else { qrPurpose = "member"; qrRequest = null }
        }
        if (requestCode == BookingAlerts.PERMISSION_CODE &&
            results.firstOrNull() == PackageManager.PERMISSION_GRANTED) {
            toast("Đã bật thông báo lịch hẹn mới.")
        }
    }

    @Composable
    private fun HouseNailV10() {
        val p = palette(themeName)
        val dark = themeName == "obsidian"

        // A security operation may invalidate the native credential while its screen is gone.
        LaunchedEffect(authenticated,r93Session,deviceUnlocked) {
            if (authenticated && deviceUnlocked) inspectBookingReview()
        }
        LaunchedEffect(authenticated,r93Session) {
            while(authenticated){
                if(!HNNativeSession.hasVerifiedIdentity()) { openLogin(); break }
                delay(500L)
            }
        }
        SideEffect {
            window.statusBarColor = p.paper.toArgbCompat()
            window.navigationBarColor = p.surface.toArgbCompat()
        }

        MaterialTheme(
            colorScheme = if (dark) darkColorScheme(
                background = p.paper,
                surface = p.surface,
                primary = p.accent,
                onBackground = p.ink,
                onSurface = p.ink
            ) else lightColorScheme(
                background = p.paper,
                surface = p.surface,
                primary = p.accent,
                onBackground = p.ink,
                onSurface = p.ink
            )
        ) {
            Surface(Modifier.fillMaxSize(), color = p.paper) {
                if (lockEnabled && !deviceUnlocked) {
                    DeviceLockScreen(p)
                } else if (!authenticated && offlineAccess!=null) {
                    R93OfflineScreen(p,offlineAccess!!,{offlineAccess=null},{offlineAccess=null;verifySession()})
                } else if (!authenticated) {
                    LoginWaiting(p)
                } else {
                    Scaffold(
                        containerColor = p.paper,
                        topBar = { V10TopBar(p) },
                        bottomBar = { V10TabBar(p) }
                    ) { pad ->
                        val tabState = rememberSaveableStateHolder()
                        Box(Modifier.padding(pad).fillMaxSize()) {
                            when {
                                screen == "password" -> R93PasswordScreen(api,p,r93Session,lifecycle,window,::openLogin)
                                screen == "sessions" -> R93SessionsScreen(api,p,r93Session,lifecycle,::openLogin)
                                screen == "inbox" -> R97InboxScreen(api,p,r93Session,lifecycle,::openLogin,{card->
                                    if(authenticated&&deviceUnlocked&&memberIdentifier(card)==card){
                                        screen="main";selectedBooking=null;selectedMember=card;tab=3
                                    }
                                }){row->
                                    if(authenticated&&deviceUnlocked){
                                        val day=runCatching{LocalDate.parse(row.optString("date"))}.getOrNull()
                                        if(day!=null){
                                            screen="main";tab=1;selectedMember=null;selectCalendarDay(day)
                                            pendingAlertBookingId=row.optString("id");reloadDay()
                                        }
                                    }
                                }
                                selectedBooking != null -> BookingDetail(p, selectedBooking!!)
                                selectedMember != null -> MemberDetail(p, selectedMember!!)
                                screen == "smart-printed-link" -> SmartPrintedLink128(
                                    api, smartPaper, smartProof,
                                    { smartProof = null; startQr("paper") },
                                    { smartProof = null; startQr("proof") },
                                    { smartProof = null; startQrPhoto("paper") },
                                    { smartProof = null; startQrPhoto("proof") },
                                    { smartProof = null },
                                    ::openAssignedPaper, ::openLogin
                                )
                                !staffAccount && screen == "staff-activity" -> StaffActivity128(api, ::openLogin)
                                screen == "printed-cards" && printedCodeToBind?.let(Manager128Policy::paperCode)!=null ->
                                    R93PaperAssignment(api,p,printedCodeToBind!!,printedDigitalScan,r93Session,lifecycle,
                                        ::memberIdentifier,::normalizePhone,
                                        {printedDigitalScan=null;startQr("assignment-digital")},
                                        {printedDigitalScan=null;startQrPhoto("assignment-digital")},
                                        {printedDigitalScan=null},{openSmartLink(printedCodeToBind)},
                                        ::openAssignedPaper,::openLogin)
                                !staffAccount && screen == "printed-cards" ->
                                    PrintedCards(api,::memberIdentifier,
                                        {paper->printedDigitalScan=null;printedCodeToBind=paper},
                                        {startQr("assignment-paper")},{startQrPhoto("assignment-paper")},::openLogin)
                                !staffAccount && screen == "marketing" -> R93MarketingScreen(api,p,lifecycle,r93Session,::openLogin)
                                !staffAccount && screen == "staff-management" -> StaffManagementScreen(api, ::openLogin)
                                !staffAccount && screen == "booking-hub" -> BookingOperationsHub(p)
                                !staffAccount && screen == "booking-capacity" -> Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp)) { BookingCapacitySettings(p) }
                                screen == "booking-control" -> BookingControlScreen(p)
                                screen == "website-access" -> WebsiteAccessScreen(p)
                                !staffAccount && screen.startsWith("customer-history:") -> OwnerCustomerHistory(
                                    screen.substringAfter(':'),api,r93Session,lifecycle,
                                    ::openLogin, { selectedMember = it }
                                )
                                !staffAccount && screen.startsWith("owner-tools:") -> OwnerTools(
                                    { action, args -> withContext(Dispatchers.IO) { api.call(action, args) } },
                                    screen.substringAfter(':'), { screen = "owner-tools:" + it },
                                    ::openLogin, ::reloadDay
                                )
                                screen == "services" -> ServiceVisibilityScreen(p)
                                screen == "waitlist" -> WaitlistScreen(p)
                                screen == "history" -> BookingHistory(p)
                                screen == "availability" -> R93AvailabilityScreen(api, p, lifecycle, selectedDay, r93Session, eventRevisionR102, { screen = "main" }, ::openAvailabilityBooking, ::openLogin)
                                staffAccount && screen == "staff-directory" -> StaffDirectory(p)
                                staffAccount && screen == "staff-account" -> R93StaffAccount(p)
                                !staffAccount && screen == "reports" -> Reports(p)
                                !staffAccount && screen == "insights" -> Insights(p)
                                !staffAccount && screen == "system-health" -> R93HealthScreen(api,p,r93Session,lifecycle,::openLogin)
                                screen == "diagnostics" -> Diagnostics(p)
                                screen == "sync" -> SyncCenter(p)
                                tab == 0 -> tabState.SaveableStateProvider(0) { Dashboard(p) }
                                tab == 1 -> tabState.SaveableStateProvider(1) { Appointments(p) }
                                tab == 2 -> tabState.SaveableStateProvider(2) { QuickScan(p) }
                                tab == 3 -> tabState.SaveableStateProvider(3) { Customers(p) }
                                else -> tabState.SaveableStateProvider(4) {
                                    if (staffAccount) R93StaffWorkReport(api, p, lifecycle, r93Session,
                                        staffReportInitialAnchor, staffReportOpenRevision,
                                        { screen = "staff-directory" }, ::openLogin) { id, day ->
                                        if(authenticated&&staffAccount&&deviceUnlocked&&!actionLoading&&id.isNotBlank()){
                                            selectedBooking=null;selectedMember=null;tabBookingDetails.remove(1)
                                            screen="main";tab=1;selectCalendarDay(day)
                                            pendingAlertBookingId=id;reloadDay()
                                        }
                                    }
                                    else MoreScreen(p)
                                }
                            }
                            if (loading) {
                                LinearProgressIndicator(
                                    modifier = Modifier.fillMaxWidth().align(Alignment.TopCenter),
                                    color = p.accent
                                )
                            }
                        }
                    }
                }
                if (editorOpen && authenticated && deviceUnlocked) BookingEditor(p)
                if (bookingReviewVisible && bookingReviewSession == r93Session && authenticated && deviceUnlocked) BookingRecoveryDialog()
                val message=feedbackMessage
                if(message!=null && feedbackSession==r93Session && deviceUnlocked && !loginInFlight) {
                    R105FeedbackDialog(p,message){feedbackMessage=null}
                }
            }
        }
    }

    @Composable
    private fun LoginWaiting(p: Palette) {
        Box(Modifier.fillMaxSize().background(p.paper), contentAlignment = Alignment.Center) {
            Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(18.dp)) {
                Icon(Icons.Default.CalendarMonth, null, tint = p.accent, modifier = Modifier.size(58.dp))
                Text("HOUSE NAIL", fontSize = 30.sp, fontFamily = FontFamily.Serif, letterSpacing = 4.sp, color = p.ink)
                if(actionLoading) {
                    CircularProgressIndicator(color = p.accent)
                    Text("Đang khôi phục đăng nhập…", color = p.secondary)
                } else {
                    Button(onClick={verifySession()}) { Text("Kiểm tra phiên") }
                    if(offlineCandidate!=null) {
                        OutlinedButton(onClick={
                            val expected=offlineCandidate
                            requestDeviceAuthentication {
                                lifecycleScope.launch {
                                    val actual=withContext(Dispatchers.IO){R93LocalStore.grant()}
                                    if(!authenticated&&!loginInFlight&&expected!=null&&actual!=null&&expected.same(actual)){
                                        offlineAccess=actual
                                    }else{offlineCandidate=null;toast("Phiên xem ngoại tuyến không còn hiệu lực.")}
                                }
                            }
                        }) { Text("Mở dữ liệu đã lưu · chỉ xem") }
                        Text("Cần xác thực thiết bị. Không thể đặt lịch, tích điểm hay sửa dữ liệu khi ngoại tuyến.",fontSize=12.sp,color=p.secondary,modifier=Modifier.padding(horizontal=24.dp),textAlign=TextAlign.Center)
                    }
                    TextButton(onClick={openLogin()}) { Text("Đăng nhập") }
                }
            }
        }
    }

    @Composable
    private fun V10TopBar(p: Palette) {
        val title = when {
            selectedBooking != null -> "Chi tiết lịch"
            selectedMember?.let(Manager128Policy::paperCode)!=null -> "Thẻ giấy HouseNail"
            selectedMember != null -> "Thẻ khách"
            screen == "smart-printed-link" -> "Ghép thẻ giấy"
            screen == "staff-activity" -> "Nhật ký nhân viên"
            screen == "printed-cards" && printedCodeToBind!=null -> "Kích hoạt thẻ giấy"
            screen == "printed-cards" -> "Thẻ QR in sẵn"
            screen == "reports" -> if(reportSelected==null)"Báo cáo tuần · tháng · năm" else reportSelected!!
            screen == "insights" -> if(insightSelected==null)"Khách hàng 360°" else insightSelected!!
            screen == "diagnostics" -> "Chẩn đoán kết nối"
            screen == "system-health" -> "Sức khỏe hệ thống"
            screen == "sync" -> "Bộ nhớ & đồng bộ"
            screen == "inbox" -> "Thông báo"
            screen == "password" -> "Đổi mật khẩu"
            screen == "sessions" -> "Phiên đăng nhập"
            screen == "marketing" -> "Smart Marketing"
            screen == "staff-management" -> "Quản lý nhân viên"
            screen == "booking-hub" -> "Quản lý website & lịch"
            screen == "booking-capacity" -> "Sức chứa & đặt lịch nhóm"
            screen == "services" -> "Dịch vụ nhận lịch"
            screen == "waitlist" -> "Danh sách chờ"
            screen == "availability" -> "Giờ trống"
            screen == "staff-directory" -> "Tra cứu khách theo lịch"
            screen == "staff-account" -> "Cài đặt cá nhân"
            tab == 0 -> "Trang chủ"
            tab == 1 -> "Lịch hẹn"
            tab == 2 -> "Quét QR"
            tab == 3 -> "Khách hàng"
            else -> if (staffAccount) "Báo cáo công việc" else "Cài đặt"
        }
        val online by produceState<Boolean?>(initialValue = null) {
            val cm = getSystemService(Context.CONNECTIVITY_SERVICE) as android.net.ConnectivityManager
            while (true) {
                val caps = cm.getNetworkCapabilities(cm.activeNetwork)
                value = caps?.hasCapability(android.net.NetworkCapabilities.NET_CAPABILITY_VALIDATED) == true
                delay(2000)
            }
        }
        val detail = selectedBooking != null || selectedMember != null || screen != "main"
        Column(Modifier.fillMaxWidth().background(p.paper).statusBarsPadding()) {
            Row(Modifier.fillMaxWidth().padding(start = 17.dp, end = 17.dp, top = 9.dp, bottom = 11.dp),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(9.dp)) {
                Box(Modifier.size(46.dp).clip(RoundedCornerShape(15.dp)).background(p.accent)
                    .clickable {
                        if (!detail) {
                            if (staffAccount) screen = "staff-account" else tab = 4
                        } else when {
                            selectedBooking != null -> selectedBooking = null
                            selectedMember != null -> selectedMember = null
                            reportSelected != null -> reportSelected = null
                            insightSelected != null -> insightSelected = null
                            else -> {
                                smartProof = null; smartPaper = null; printedCodeToBind = null; printedDigitalScan=null
                                screen = "main"
                            }
                        }
                    }, contentAlignment = Alignment.Center) {
                    Icon(if (detail) Icons.Default.ArrowBack else Icons.Default.Eco,
                        if (detail) "Quay lại" else "HouseNail", tint = p.paper, modifier = Modifier.size(23.dp))
                }
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(if (staffAccount) "HOUSE NAIL · NHÂN VIÊN" else "HOUSE NAIL · MANAGER",
                        fontSize = 10.sp, letterSpacing = 1.5.sp, color = p.accent, fontWeight = FontWeight.Bold, maxLines = 1)
                    Text(title, fontSize = 22.sp, fontWeight = FontWeight.SemiBold,
                        color = p.ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                Row(Modifier.clip(CircleShape).background(p.accent.copy(alpha = .10f))
                    .clickable { if (tab == 3) loadMembers() else reloadDay() }
                    .padding(horizontal = 9.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                    Box(Modifier.size(7.dp).clip(CircleShape).background(when(online){true->Color(0xFF34A853);false->Color(0xFFF59E0B);null->Color.Gray}))
                    Text(when(online){true->"Có mạng";false->"Mất mạng";null->"Kiểm tra"}, fontSize = 10.sp, fontWeight = FontWeight.SemiBold, color = p.ink)
                }
                R97InboxButton(api,p,r93Session,lifecycle){
                    if(authenticated&&deviceUnlocked&&!editorOpen){
                        selectedBooking=null;selectedMember=null;reportSelected=null;insightSelected=null
                        smartPaper=null;smartProof=null;printedCodeToBind=null;printedDigitalScan=null;screen="inbox"
                    }
                }
            }
            HorizontalDivider(color = p.accent.copy(alpha = .12f))
        }
    }

    @Composable
    private fun V10TabBar(p: Palette) {
        val labels = if (staffAccount) listOf("Trang chủ", "Lịch", "Quét QR", "Khách", "Báo cáo")
            else listOf("Trang chủ", "Lịch", "Quét QR", "Khách", "Cài đặt")
        val icons = if (staffAccount) listOf(Icons.Default.Home, Icons.Default.CalendarMonth, Icons.Default.QrCodeScanner, Icons.Default.Groups, Icons.Default.BarChart)
            else listOf(Icons.Default.Home, Icons.Default.CalendarMonth, Icons.Default.QrCodeScanner, Icons.Default.Groups, Icons.Default.Settings)
        Surface(color = p.surface, shadowElevation = 6.dp) {
            Row(
                Modifier.fillMaxWidth().navigationBarsPadding().padding(start = 11.dp, end = 11.dp, top = 8.dp, bottom = 7.dp),
                horizontalArrangement = Arrangement.spacedBy(5.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                labels.forEachIndexed { i, label ->
                    val active = tab == i
                    Column(
                        Modifier.weight(1f).heightIn(min=49.dp)
                            .clip(RoundedCornerShape(15.dp))
                            .background(if (active) p.accent.copy(alpha = .12f) else p.surface)
                            .border(1.dp, p.accent.copy(alpha = if (active) .12f else 0f), RoundedCornerShape(15.dp)).clickable {
                            if (tab != i) {
                                selectedBooking.let { if (it == null) tabBookingDetails.remove(tab) else tabBookingDetails[tab] = it }
                                selectedMember.let { if (it == null) tabMemberDetails.remove(tab) else tabMemberDetails[tab] = it }
                                tabScreens[tab] = if (screen == "inbox" || screen == "smart-printed-link" || (screen == "printed-cards" && printedCodeToBind != null)) "main" else screen
                                smartPaper = null; smartProof = null; printedCodeToBind = null; printedDigitalScan=null
                                tab = i
                                screen = tabScreens[i] ?: "main"
                                selectedBooking = tabBookingDetails[i]
                                selectedMember = tabMemberDetails[i]
                                if (i == 3 && members.isEmpty() && !memberLoading) loadMembers()
                            }
                        }.padding(vertical = 4.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(4.dp, Alignment.CenterVertically)
                    ) {
                        Icon(icons[i], label, modifier = Modifier.size(if (i == 2) 24.dp else 20.dp), tint = if (active) p.accent else p.ink.copy(alpha = .63f))
                        Text(label, fontSize = 10.sp, maxLines = 1, color = if (active) p.accent else p.ink.copy(alpha = .63f), fontWeight = if (active) FontWeight.Bold else FontWeight.Medium)
                    }
                }
            }
        }
    }

        @Composable
    private fun Dashboard(p: Palette) {
        val active = bookings.filter { !it.cancelled() }
        val completed = active.count { matchesCalendarFilter(it, "Hoàn thành") }
        val remaining = bookings.filter { matchesCalendarFilter(it, "Lịch còn lại") }
            .sortedWith(compareBy<JSONObject>{it.optString("time")}.thenBy{it.optString("id")})
        val noShows = active.count { matchesCalendarFilter(it, "Không đến") }
        val cancelled = bookings.count { it.cancelled() }
        var now by remember { mutableStateOf(LocalDateTime.now(zone)) }
        LaunchedEffect(Unit) { while(true) { now=LocalDateTime.now(zone); delay(30_000L) } }
        fun openFilter(filter:String) {
            bookingFilter=filter; bookingSearch=""; selectedBooking=null; selectedMember=null
            screen="main"; tab=1
        }
        val overdue=active.count{ R93ParityPolicy.matches(bookingCategory(it),"Quá giờ",it.optString("date"),it.optString("time"),it.optString("endTime"),now)}
        val soon=active.filter{R93ParityPolicy.matches(bookingCategory(it),"Sắp đến",it.optString("date"),it.optString("time"),it.optString("endTime"),now)}.sumOf{it.optInt("guestCount",1).coerceAtLeast(1)}
        val arrived=active.count{bookingCategory(it)=="Đã đến"}
        val review=active.count{bookingCategory(it)=="Cần kiểm tra"}
        LazyColumn(contentPadding=PaddingValues(start=14.dp,end=14.dp,top=6.dp,bottom=28.dp),
            verticalArrangement=Arrangement.spacedBy(15.dp)) {
            item {
                Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(19.dp)).background(p.surface)
                    .border(.8.dp,p.ink.copy(alpha=.08f),RoundedCornerShape(19.dp)).padding(horizontal=12.dp,vertical=8.dp),
                    verticalArrangement=Arrangement.spacedBy(7.dp)) {
                    DaySelector(p); SyncBanner(p)
                }
            }
            if(dayReadError) item { Text("Chưa xác minh được lịch. Hãy đồng bộ lại.",fontSize=12.sp,color=Color(0xFFD98C28)) }
            item {
                Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(22.dp)).background(Brush.linearGradient(
                    listOf(Color(0xFF0E4230),Color(0xFF266E4F)))).padding(15.dp),
                    verticalArrangement=Arrangement.spacedBy(10.dp)) {
                    Row(verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(10.dp)) {
                        Column(Modifier.weight(1f).clickable{openFilter("Lịch đã đặt")},verticalArrangement=Arrangement.spacedBy(5.dp)) {
                            Text("LỊCH TRONG NGÀY",fontSize=10.sp,fontWeight=FontWeight.Bold,letterSpacing=1.7.sp,color=Color.White.copy(alpha=.78f))
                            Row(verticalAlignment=Alignment.Bottom,horizontalArrangement=Arrangement.spacedBy(5.dp)){
                                Text(dayCount(bookings.size),fontSize=40.sp,fontWeight=FontWeight.SemiBold,color=Color.White)
                                Text("lịch đã đặt",fontSize=13.sp,color=Color.White,modifier=Modifier.padding(bottom=6.dp))
                            }
                            Text("Tổng số lịch trong ngày",fontSize=10.sp,color=Color.White.copy(alpha=.78f))
                        }
                        val fraction=if(lastSync!=null&&active.isNotEmpty())completed.toFloat()/active.size else 0f
                        Box(Modifier.size(94.dp).clickable{openFilter("Hoàn thành")},contentAlignment=Alignment.Center){
                            CircularProgressIndicator(progress={fraction},modifier=Modifier.fillMaxSize(),color=Color(0xFFDECFA3),
                                trackColor=Color.White.copy(alpha=.20f),strokeWidth=6.dp)
                            Column(horizontalAlignment=Alignment.CenterHorizontally){
                                Text(if(lastSync==null||active.isEmpty())"—" else java.text.NumberFormat.getPercentInstance().apply{maximumFractionDigits=1}.format(fraction),
                                    color=Color.White,fontWeight=FontWeight.SemiBold,fontSize=20.sp)
                                Text(if(lastSync==null)"—" else "$completed/${active.size} lịch",color=Color.White,fontSize=9.sp)
                                Text("Hoàn thành",color=Color.White.copy(alpha=.85f),fontSize=9.sp)
                            }
                        }
                    }
                    HorizontalDivider(color=Color.White.copy(alpha=.24f))
                    Row(horizontalArrangement=Arrangement.spacedBy(7.dp)) {
                        listOf(Triple("Lịch còn lại",remaining.size,Color(0xFFE0C48A)),
                            Triple("Không đến",noShows,Color(0xFFFFCCA1)),Triple("Đã hủy",cancelled,Color(0xFFFFB8A3))).forEach{(label,n,tint)->
                            Column(Modifier.weight(1f).heightIn(min=44.dp).clickable{openFilter(label)},verticalArrangement=Arrangement.spacedBy(4.dp)) {
                                Text(dayCount(n),fontSize=24.sp,fontWeight=FontWeight.Bold,color=tint)
                                Text(label,fontSize=11.sp,color=Color.White.copy(alpha=.85f))
                            }
                        }
                    }
                }
            }
            item {
                Row(horizontalArrangement=Arrangement.spacedBy(8.dp)){
                    ActionTile(p,"Tạo lịch",Icons.Default.EventAvailable,false,Modifier.weight(1f)){openBookingEditor()}
                    ActionTile(p,"Giờ trống",Icons.Default.Schedule,false,Modifier.weight(1f)){screen="availability";tab=1}
                    ActionTile(p,"Báo cáo",Icons.Default.BarChart,false,Modifier.weight(1f)){
                        if(staffAccount){staffReportInitialAnchor=selectedDay;staffReportOpenRevision++;screen="main";tab=4}else{reportPeriod="Tháng";reportAnchor=selectedDay;reportCustom=null;reportSelected=null;screen="reports"}
                    }
                }
            }
            if(lastSync!=null&&(overdue+soon+arrived+review>0)) item {
                SectionTitle(p,"Cần xử lý",if(dayReadError||!dayFresh)"Dữ liệu lần xác nhận trước" else "")
                VIPPanel(p){
                    listOf(Triple("$overdue lịch quá giờ","Quá giờ",overdue),Triple("$soon khách sắp đến","Sắp đến",soon),
                        Triple("$arrived lịch khách đã đến","Đã đến",arrived),Triple("$review lịch cần kiểm tra","Cần kiểm tra",review)).filter{it.third>0}.forEach{(title,filter,_)->
                        val warning=filter=="Quá giờ"||filter=="Cần kiểm tra"
                        val tint=if(warning)Color(0xFFD98C28) else p.accent
                        val symbol=when(filter){"Quá giờ"->Icons.Default.Schedule;"Sắp đến"->Icons.Default.Groups;"Đã đến"->Icons.Default.CheckCircle;else->Icons.Default.Warning}
                        val subtitle=when(filter){"Quá giờ"->"Xem đúng lịch đã quá giờ";"Sắp đến"->"Trong 30 phút tới";"Đã đến"->"Chờ phục vụ";else->"Xác minh trạng thái"}
                        Row(Modifier.fillMaxWidth().clickable{openFilter(filter)}.padding(vertical=9.dp),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(10.dp)){
                            Box(Modifier.size(34.dp).clip(RoundedCornerShape(10.dp)).background(tint.copy(alpha=.12f)),contentAlignment=Alignment.Center){Icon(symbol,null,tint=tint,modifier=Modifier.size(20.dp))}
                            Column(Modifier.weight(1f),verticalArrangement=Arrangement.spacedBy(3.dp)){
                                Text(title,fontWeight=FontWeight.SemiBold,color=p.ink,fontSize=14.sp)
                                Text(subtitle,fontSize=12.sp,color=p.secondary)
                            }
                            Icon(Icons.Default.ChevronRight,null,tint=p.secondary)
                        }
                    }
                }
            }
            item {
                Row(verticalAlignment=Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)){SectionTitle(p,"Lịch còn lại",selectedDay.format(DateTimeFormatter.ofPattern("dd/MM/yyyy"))+" · "+dayCount(remaining.size)+" lịch")}
                    TextButton(onClick={openFilter("Lịch còn lại")}){Text("Xem tất cả",fontSize=12.sp)}
                }
                VIPPanel(p){
                    if(dayLoading&&bookings.isEmpty()) {
                        Row(Modifier.fillMaxWidth().padding(19.dp),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(9.dp)){
                            CircularProgressIndicator(Modifier.size(18.dp),strokeWidth=2.dp,color=p.accent)
                            Text("Đang tải lịch hẹn…",color=p.secondary,fontSize=13.sp)
                        }
                    } else if(lastSync==null||(dayReadError&&remaining.isEmpty())) EmptyBlock(p,"Chưa xác minh được lịch",daySyncText())
                    else if(remaining.isEmpty()) EmptyBlock(p,"Không còn lịch cần phục vụ","Bạn có thể chọn ngày khác hoặc thêm lịch.")
                    else remaining.take(4).forEachIndexed{i,b->
                        UpcomingRow(p,b)
                        Row(Modifier.fillMaxWidth().padding(horizontal=10.dp).padding(bottom=8.dp),horizontalArrangement=Arrangement.End){
                            OutlinedButton(onClick={openVerifiedBooking(b)},enabled=!loading&&currentBooking(b)){
                                Icon(Icons.Default.CheckCircle,null,modifier=Modifier.size(16.dp));Spacer(Modifier.width(5.dp));Text("Xử lý lịch",fontSize=12.sp)
                            }
                        }
                        if(i<minOf(4,remaining.size)-1)HorizontalDivider(Modifier.padding(start=80.dp),color=p.border)
                    }
                }
            }
            if(!staffAccount&&authenticated&&!editorOpen) item {
                R93OwnerOverview(r93ReportReader,p,lifecycle,r93Session,
                    {period,anchor->reportPeriod=period;reportAnchor=anchor;reportCustom=null;reportSelected=null;screen="reports"},::openLogin)
            }
            if(!staffAccount) item { VIPPanel(p) { SettingsLink(p,"Smart Marketing · Chiến dịch & ưu đãi",Icons.Default.Campaign){screen="marketing"} } }
            item {Text("HOUSE NAIL",fontSize=10.sp,letterSpacing=2.sp,color=p.secondary,
                textAlign=TextAlign.Center,modifier=Modifier.fillMaxWidth().padding(top=5.dp))}
        }
    }

    @Composable
    private fun R93StaffAccount(p: Palette) {
        var confirm by remember { mutableStateOf(false) }
        LazyColumn(contentPadding=PaddingValues(16.dp),verticalArrangement=Arrangement.spacedBy(12.dp)){
            item {SettingsGroup(p,"Thiết bị"){
                LabelLine(p,"Phiên bản",BuildConfig.VERSION_NAME)
                LabelLine(p,"Build",BuildConfig.VERSION_CODE.toString())
                LabelLine(p,"Đồng bộ",lastSync?:"Chưa có")
                TextButton(onClick={reloadDay()}){Text("Đồng bộ ngay")}
                SettingsLink(p,"Bộ nhớ & đồng bộ",Icons.Default.Storage){screen="sync"}
            }}
            item {SettingsGroup(p,"Giao diện"){
                ThemePreview(p)
                Row(Modifier.horizontalScroll(rememberScrollState()),horizontalArrangement=Arrangement.spacedBy(5.dp)){
                    R93ParityPolicy.managerThemes.forEach{(value,label)->FilterChip(selected=themeName==value,onClick={setTheme(value)},label={Text(label,fontSize=11.sp)})}
                }
            }}
            item {SettingsGroup(p,"Bảo mật & tài khoản"){
                SettingsLink(p,"Đổi mật khẩu",Icons.Default.Lock){screen="password"}
                SettingsLink(p,"Phiên đăng nhập",Icons.Default.Devices){screen="sessions"}
                Row(verticalAlignment=Alignment.CenterVertically){Text("Khóa ứng dụng",modifier=Modifier.weight(1f));Switch(lockEnabled,::setDeviceLock)}
                TextButton(onClick={confirm=true}){Text("Đăng xuất")}
            }}
        }
        if(confirm)AlertDialog(onDismissRequest={confirm=false},title={Text("Đăng xuất tài khoản nhân viên?")},
            confirmButton={TextButton(onClick={confirm=false;logout()}){Text("Đăng xuất")}},
            dismissButton={TextButton(onClick={confirm=false}){Text("Bỏ qua")}})
    }

    @Composable
    private fun VIPHero(p: Palette) {
        val image by produceState<Bitmap?>(initialValue = null) {
            value = withContext(Dispatchers.IO) {
                try {
                    val connection = java.net.URL("https://housenail.sk/images/hn-gallery-manicure-v9.webp")
                        .openConnection() as java.net.HttpURLConnection
                    connection.connectTimeout = 5000
                    connection.readTimeout = 5000
                    try {
                        if (connection.responseCode == 200) connection.inputStream.use { android.graphics.BitmapFactory.decodeStream(it) } else null
                    } finally { connection.disconnect() }
                } catch (e: kotlinx.coroutines.CancellationException) { throw e }
                catch (_: Exception) { null }
            }
        }
        Box(Modifier.fillMaxWidth().height(225.dp).clip(RoundedCornerShape(27.dp))
            .background(Brush.linearGradient(listOf(p.accent.copy(alpha = .12f), p.paper)))
            .border(1.dp, p.ink.copy(alpha = .10f), RoundedCornerShape(27.dp))) {
            Box(Modifier.align(Alignment.CenterEnd).fillMaxWidth(.68f).fillMaxHeight().background(p.surface),
                contentAlignment = Alignment.Center) {
                val bitmap = image
                if (bitmap != null) Image(bitmap.asImageBitmap(), contentDescription = null, modifier = Modifier.fillMaxSize(),
                    contentScale = androidx.compose.ui.layout.ContentScale.Crop)
                else Icon(Icons.Default.AutoAwesome, null, tint = p.accent.copy(alpha = .40f), modifier = Modifier.size(82.dp))
            }
            Box(Modifier.matchParentSize().background(Brush.horizontalGradient(
                0f to p.paper.copy(alpha = .98f), .43f to p.paper.copy(alpha = .95f),
                .79f to p.paper.copy(alpha = .16f), 1f to Color.Transparent)))
            Column(Modifier.fillMaxSize().padding(21.dp), verticalArrangement = Arrangement.spacedBy(9.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                    Icon(Icons.Default.AutoAwesome, null, tint = p.accent, modifier = Modifier.size(12.dp))
                    Text("HOUSE NAIL", fontSize = 10.sp, letterSpacing = 2.sp, fontWeight = FontWeight.Bold, color = p.accent)
                }
                Spacer(Modifier.weight(1f))
                Text("Xin chào,\nHouseNail", fontSize = 32.sp, lineHeight = 33.sp,
                    fontFamily = FontFamily.Serif, fontWeight = FontWeight.Medium, color = p.ink)
                Text("Một ngày thật đẹp\nbắt đầu từ những chi tiết nhỏ.", fontSize = 12.sp, color = p.ink.copy(alpha = .75f))
                Spacer(Modifier.weight(1f))
                Row(Modifier.clip(CircleShape).background(p.ink).clickable { openBookingEditor() }.padding(horizontal = 15.dp, vertical = 11.dp),
                    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                    Icon(Icons.Default.AddCircle, null, tint = p.paper, modifier = Modifier.size(14.dp))
                    Text("Thêm lịch hẹn", fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = p.paper)
                }
            }
        }
    }

        @Composable
    private fun DaySelector(p: Palette) {
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = { selectCalendarDay(selectedDay.minusDays(1)); reloadDay() }) { Icon(Icons.Default.ChevronLeft, "Ngày trước", tint = p.ink) }
                Box(Modifier.weight(1f).clip(CircleShape).background(p.paper).clickable { chooseDate() }.padding(horizontal = 14.dp, vertical = 10.dp), contentAlignment = Alignment.Center) {
                    Text(selectedDay.format(DateTimeFormatter.ofPattern("d MMMM yyyy", Locale("vi", "VN"))), fontSize = 14.sp, fontWeight = FontWeight.Medium, color = p.ink)
                }
                IconButton(onClick = { selectCalendarDay(selectedDay.plusDays(1)); reloadDay() }) { Icon(Icons.Default.ChevronRight, "Ngày sau", tint = p.ink) }
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Default.Schedule, null, tint = p.secondary, modifier = Modifier.size(15.dp))
                Spacer(Modifier.width(5.dp))
                Text("Giờ Slovakia", fontSize = 12.sp, color = p.secondary)
                Spacer(Modifier.weight(1f))
                TextButton(onClick = { selectCalendarDay(LocalDate.now(zone)); reloadDay() }) { Text("Hôm nay", color = p.accent, fontWeight = FontWeight.SemiBold) }
            }
        }
    }

    private fun chooseDate() {
        DatePickerDialog(this, { _, year, month, day ->
            selectCalendarDay(LocalDate.of(year, month + 1, day))
            reloadDay()
        }, selectedDay.year, selectedDay.monthValue - 1, selectedDay.dayOfMonth).show()
    }

    @Composable
    private fun SyncBanner(p: Palette) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (loading) {
                CircularProgressIndicator(Modifier.size(12.dp), strokeWidth = 1.5.dp, color = p.accent)
            } else {
                Box(Modifier.size(7.dp).clip(CircleShape).background(if (lastSync != null) p.accent else Color(0xFFFFA200)))
            }
            Spacer(Modifier.width(8.dp))
            Text(daySyncText(),
                color = p.secondary, fontSize = 12.sp, modifier = Modifier.weight(1f))
            IconButton(onClick = { reloadDay() }, modifier = Modifier.size(28.dp), enabled = !loading) {
                Icon(Icons.Default.Refresh, "Đồng bộ lại", tint = p.accent, modifier = Modifier.size(18.dp))
            }
        }
    }


    private fun openBookingEditor(moving: JSONObject? = null, afterOpen: (() -> Unit)? = null) {
        if (!authenticated || !deviceUnlocked || actionLoading || editorBusy || bookingReviewBusy) return
        inspectBookingReview {
            if (!authenticated || !deviceUnlocked || actionLoading || editorBusy) return@inspectBookingReview
            if (moving != null && !currentBooking(moving)) { toast("Hãy đồng bộ lịch trước khi đổi giờ."); return@inspectBookingReview }
            openBookingEditorChecked(moving)
            if (editorOpen) afterOpen?.invoke()
        }
    }

    private fun openBookingEditorChecked(moving: JSONObject?) {
        editorRequestGeneration++
        editorMoving = moving
        editorDate = moving?.optString("date")?.let { runCatching { LocalDate.parse(it) }.getOrNull() } ?: selectedDay
        editorServiceId = moving?.optString("serviceId").orEmpty()
        editorServices = emptyList()
        editorSlots = emptyList()
        editorTime = ""
        editorName = ""
        editorPhone = ""
        editorEmail = ""
        editorNote = ""
        editorGuests = moving?.optInt("guestCount", 1) ?: 1
        editorGuestLimit = 1
        editorCatalogBusy = false; editorSlotsBusy = false
        editorSlotsEpoch = -1L; editorSlotsRevision = -1L; editorSlotsCheckedAt = -1L
        editorReadAttempt = -1L
        editorCatalogEpoch = -1L; editorCatalogRevision = -1L; editorCatalogCheckedAt = -1L
        editorNeedsVerification = false
        editorError = ""
        editorBusy = false
        editorRequestId = UUID.randomUUID().toString()
        editorOpen = true
        if (moving == null) loadEditorCatalog() else loadEditorSlots()
    }

    private fun loadEditorCatalog(force: Boolean = false) {
        if (!editorOpen || !authenticated || !deviceUnlocked || editorBusy || editorNeedsVerification ||
            editorMoving != null || editorServiceId.isNotBlank()) return
        editorReadAttempt = android.os.SystemClock.elapsedRealtime()
        val generation = ++editorRequestGeneration
        val session = r93Session
        val epoch = calendarConnectionEpoch
        val revision = eventRevisionR102
        val network = validatedCalendarNetwork()
        editorCatalogBusy = false; editorSlotsBusy = false
        if (network == null) { editorError = "Mất kết nối. Danh mục đã tải chỉ dùng để xem."; return }
        editorCatalogBusy = true
        lifecycleScope.launch(Dispatchers.IO) {
            try {
                val ticket = HNNativeSession.current()
                val config = R93SmartReads.catalog(api, force = force)
                val rows = config.getJSONArray("services")
                val services = (0 until rows.length()).map { rows.getJSONObject(it) }
                withContext(Dispatchers.Main) {
                    if (editorOpen && session == r93Session && generation == editorRequestGeneration &&
                        epoch == calendarConnectionEpoch && revision == eventRevisionR102 && network == validatedCalendarNetwork() &&
                        HNNativeSession.isCurrent(ticket) && editorServiceId.isBlank()) {
                        if (editorServices.map { it.toString() } != services.map { it.toString() }) editorServices = services
                        editorGuestLimit = guestLimit(config)
                        editorCatalogEpoch = epoch; editorCatalogRevision = revision
                        editorCatalogCheckedAt = android.os.SystemClock.elapsedRealtime()
                        editorError = if (services.isEmpty()) "Máy chủ chưa có dịch vụ nhận lịch. Có thể tải lại ngay tại đây." else ""
                    }
                }
            } catch (e: kotlinx.coroutines.CancellationException) { throw e }
            catch (_: ApiClient.AuthException) {
                withContext(Dispatchers.Main) { if (session == r93Session && generation == editorRequestGeneration) openLogin() }
            } catch (_: Exception) {
                withContext(Dispatchers.Main) {
                    if (editorOpen && session == r93Session && generation == editorRequestGeneration)
                        editorError = "Chưa tải được dịch vụ. Hãy tải lại."
                }
            } finally {
                withContext(Dispatchers.Main) {
                    if (session == r93Session && generation == editorRequestGeneration) editorCatalogBusy = false
                }
            }
        }
    }

    private fun editorSlotsCurrent(now: Long = android.os.SystemClock.elapsedRealtime()): Boolean =
        HNBookingContractR10824.slotProofCurrent(editorSlotsEpoch, calendarConnectionEpoch,
            editorSlotsRevision, eventRevisionR102, editorSlotsCheckedAt, now) &&
        validatedCalendarNetwork() != null

    private fun refreshEditorAvailability(force: Boolean = false) {
        if (!editorOpen || editorBusy || editorNeedsVerification || editorSlotsBusy || editorCatalogBusy) return
        if (editorServiceId.isBlank()) {
            loadEditorCatalog(force = force)
        } else {
            val selected = editorTime.takeIf { it.isNotBlank() }
            val minutes = editorServices.firstOrNull { it.optString("id") == editorServiceId }?.optInt("minutes")
            loadEditorSlots(selected, minutes, forceCatalog = force, keepDisplay = true)
        }
    }

    private fun openAvailabilityBooking(date: LocalDate, service: String, guests: Int, time: String, minutes: Int) {
        if (!authenticated || !deviceUnlocked || actionLoading || date < LocalDate.now(zone)) return
        openBookingEditor {
            editorDate = date
            editorServiceId = service
            editorGuests = guests
            loadEditorSlots(time, minutes)
        }
    }

    private fun loadEditorSlots(prefillTime: String? = null, prefillMinutes: Int? = null,
                                forceCatalog: Boolean = false, keepDisplay: Boolean = false) {
        if (!editorOpen || !authenticated || !deviceUnlocked || editorBusy || editorNeedsVerification) return
        editorReadAttempt = android.os.SystemClock.elapsedRealtime()
        val gen = ++editorRequestGeneration
        val service = editorServiceId
        val day = editorDate.format(dayFmt)
        val movingId = editorMoving?.optString("id")
        val guests = editorGuests
        val session = r93Session
        val epoch = calendarConnectionEpoch
        val revision = eventRevisionR102
        val network = validatedCalendarNetwork()
        if (!keepDisplay) { editorTime = ""; editorSlots = emptyList(); editorError = "" }
        editorSlotsEpoch = -1L; editorSlotsRevision = -1L; editorSlotsCheckedAt = -1L
        editorCatalogBusy = false; editorSlotsBusy = false
        if (service.isBlank()) { loadEditorCatalog(force = forceCatalog || editorServices.isEmpty()); return }
        if (network == null) { editorError = "Mất kết nối. Giờ trống chưa được xác minh."; return }
        val ticket = runCatching { HNNativeSession.current() }.getOrElse { openLogin(); return }
        fun current(): Boolean = editorOpen && authenticated && deviceUnlocked && editorRequestGeneration == gen &&
            session == r93Session && epoch == calendarConnectionEpoch && revision == eventRevisionR102 &&
            network == validatedCalendarNetwork() && HNNativeSession.isCurrent(ticket)
        editorSlotsBusy = true
        lifecycleScope.launch(Dispatchers.IO) {
            try {
                val config = R93SmartReads.catalog(api, force = forceCatalog)
                val serviceRows = config.getJSONArray("services")
                val freshServices = (0 until serviceRows.length()).map { serviceRows.getJSONObject(it) }
                val limit = guestLimit(config)
                val freshMinutes = freshServices.firstOrNull { it.optString("id") == service }?.optInt("minutes") ?: 0
                val proceed = withContext(Dispatchers.Main) {
                    if (!current()) false
                    else {
                        if (editorServices.map { it.toString() } != freshServices.map { it.toString() }) editorServices = freshServices
                        editorGuestLimit = limit
                        editorCatalogEpoch = epoch; editorCatalogRevision = revision
                        editorCatalogCheckedAt = android.os.SystemClock.elapsedRealtime()
                        when {
                            freshMinutes <= 0 -> {
                                editorSlots = emptyList(); editorTime = ""
                                if (movingId == null) editorServiceId = ""
                                editorError = if (movingId == null) "Dịch vụ đã thay đổi. Chọn lại hoặc tải lại danh mục."
                                    else "Dịch vụ của lịch không còn nhận đặt lịch. Kiểm tra cấu hình trước khi đổi giờ."
                                false
                            }
                            movingId == null && guests > limit -> {
                                editorSlots = emptyList(); editorTime = ""
                                editorError = "Tiệm hiện nhận tối đa $limit khách mỗi lịch. Hãy chọn lại số khách."
                                false
                            }
                            else -> true
                        }
                    }
                }
                if (!proceed) return@launch
                val args = JSONArray().put(day).put(service)
                if (movingId != null) args.put(JSONObject().put("bookingId", movingId))
                else if (guests > 1) args.put(JSONObject().put("guestCount", guests))
                val rows = api.callForSession(ticket, "adminAvailability", args).getJSONArray("_value")
                val rawSlots = (0 until rows.length()).map { rows.get(it) as? String ?: error("Giờ không hợp lệ.") }
                require(rawSlots.all(HNBookingContractR10824::validTime))
                val slots = R93ParityPolicy.validSlots(LocalDate.parse(day), rawSlots, LocalDateTime.now(zone))
                withContext(Dispatchers.Main) {
                    if (current()) {
                        if (editorSlots != slots) editorSlots = slots
                        editorSlotsEpoch = epoch; editorSlotsRevision = revision
                        editorSlotsCheckedAt = android.os.SystemClock.elapsedRealtime()
                        if (prefillTime != null && prefillMinutes == freshMinutes && prefillTime in slots) {
                            editorTime = prefillTime
                            editorError = ""
                        } else {
                            editorTime = ""
                            editorError = if (prefillTime != null) "Khung giờ hoặc thời lượng đã thay đổi. Hãy chọn lại." else ""
                        }
                    }
                }
            } catch (e: kotlinx.coroutines.CancellationException) { throw e }
            catch (_: ApiClient.AuthException) {
                withContext(Dispatchers.Main) { if (session == r93Session && editorRequestGeneration == gen) openLogin() }
            } catch (_: Exception) {
                withContext(Dispatchers.Main) {
                    if (current()) editorError = "Chưa tải được dịch vụ hoặc giờ trống. Bấm tải lại để kiểm tra."
                }
            } finally {
                withContext(Dispatchers.Main) {
                    if (session == r93Session && editorRequestGeneration == gen) editorSlotsBusy = false
                }
            }
        }
    }

    private fun submitBookingEditor() {
        val moving = editorMoving
        val name = HNBookingContractR10824.trim(editorName)
        val phone = HNBookingContractR10824.trim(editorPhone)
        if (!authenticated || !deviceUnlocked || actionLoading || bookingReviewBusy || editorBusy || editorNeedsVerification || editorSlotsBusy || editorTime !in editorSlots) return
        val minutes = editorServices.firstOrNull { it.optString("id") == editorServiceId }?.optInt("minutes") ?: 0
        if (!editorSlotsCurrent() ||
            editorTime !in R93ParityPolicy.validSlots(editorDate, listOf(editorTime), LocalDateTime.now(zone))) {
            refreshEditorAvailability(force = true); return
        }
        if (moving != null && (HNBookingContractR10824.nonnegativeInt(moving.opt("version")) == null || !currentBooking(moving))) {
            editorError = "Hãy tải lại lịch trước khi đổi giờ."
            return
        }
        if (moving == null && (minutes <= 0 || editorGuests > editorGuestLimit)) return
        if (moving == null && (name.length < 2 || normalizePhone(phone) == null)) {
            editorError = "Nhập tên và số điện thoại hợp lệ."
            return
        }
        val ticket=runCatching{HNNativeSession.current()}.getOrElse{openLogin();return}
        editorBusy = true
        editorError = ""
        val day = editorDate.format(dayFmt)
        val date = editorDate
        val time = editorTime
        val action: String
        val args: JSONArray
        val generation = editorRequestGeneration
        val expectedService = editorServiceId
        val expectedGuests = if (moving == null) editorGuests else moving.optInt("guestCount", 1)
        val cleanEmail = HNBookingContractR10824.trim(editorEmail)
        val cleanNote = HNBookingContractR10824.trim(editorNote)
        val entry = try {
            val id = moving?.optString("id") ?: HNBookingContractR10824.expectedID(editorRequestId, day, time,
                expectedService, name, phone, cleanEmail, cleanNote, expectedGuests)
            HNBookingJournalR10824.newEntry(if (moving == null) "create" else "move",
                HNBookingContractR10824.Schedule(id, day, time, expectedService, expectedGuests, "active"),
                moving?.optString("date").orEmpty(), moving?.optString("time").orEmpty(),
                moving?.let { HNBookingContractR10824.nonnegativeInt(it.opt("version")) })
        } catch (_: Exception) {
            editorBusy = false; editorError = "Dữ liệu lịch chưa hợp lệ. Hãy kiểm tra lại."; return
        }
        if (moving != null) {
            action = "adminEdit"
            args = JSONArray().put(moving.optString("id")).put("move").put(day).put(time).put(moving.optInt("version"))
        } else {
            action = "adminCreateBooking"
            val payload = JSONObject().apply {
                put("serviceId", editorServiceId); put("date", day); put("time", time)
                put("name", name); put("phone", phone); put("email", cleanEmail)
                put("note", cleanNote); put("guestCount", editorGuests)
                put("expectedServiceMinutes", minutes)
                put("website", ""); put("lang", "vi"); put("requestId", editorRequestId)
            }
            args = JSONArray().put(payload)
        }
        val session = r93Session
        invalidateDayAuthority()
        lifecycleScope.launch(Dispatchers.IO) {
            try {
                val receipt = performScheduleWrite(ticket, entry, action, args)
                val row = scheduleDisplay(moving, receipt)
                withContext(Dispatchers.Main) {
                    if (!authenticated || session != r93Session || !HNNativeSession.isCurrent(ticket) ||
                        !editorOpen || generation != editorRequestGeneration) return@withContext
                    editorOpen = false
                    editorMoving = null
                    selectedBooking = null
                    screen = "main"; tab = 1
                    selectCalendarDay(date)
                    toast(if (moving == null) "Đã tạo lịch khách gọi đến." else "Đã đổi lịch hẹn.")
                    publishScheduleReceipt(row, moving?.optString("date"))
                }
            } catch (e: kotlinx.coroutines.CancellationException) { throw e }
            catch (e: ApiClient.BookingRejected) {
                withContext(Dispatchers.Main) {
                    if (session == r93Session && generation == editorRequestGeneration) {
                        editorRequestId = UUID.randomUUID().toString()
                        editorBusy = false
                        loadEditorSlots(forceCatalog = true)
                        editorError = e.message ?: "Dịch vụ đã thay đổi. Chọn lại giờ."
                    }
                }
            } catch (_: ApiClient.AuthException) {
                withContext(Dispatchers.Main) { if (session == r93Session) openLogin() }
            } catch (_: Exception) {
                withContext(Dispatchers.Main) {
                    if (!authenticated || session != r93Session || generation != editorRequestGeneration) return@withContext
                    editorNeedsVerification = true
                    editorError = "Chưa xác nhận được thao tác. Không gửi lại trước khi đối chiếu."
                    invalidateDayAuthority(); reloadDay()
                    inspectBookingReview()
                }
            } finally {
                withContext(Dispatchers.Main) { if (session == r93Session) editorBusy = false }
            }
        }
    }

    @Composable
    private fun BookingEditor(p: Palette) {
        val moving = editorMoving
        var slotClock by remember { mutableLongStateOf(android.os.SystemClock.elapsedRealtime()) }
        LaunchedEffect(editorOpen, r93Session) {
            lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
                while (editorOpen) {
                    slotClock = android.os.SystemClock.elapsedRealtime()
                    if (authenticated && deviceUnlocked && !editorBusy && !editorNeedsVerification &&
                        !editorCatalogBusy && !editorSlotsBusy && validatedCalendarNetwork() != null) {
                        val missingService = editorServiceId.isBlank()
                        val checked = if (missingService) editorCatalogCheckedAt else editorSlotsCheckedAt
                        val stale = if (missingService) editorCatalogEpoch != calendarConnectionEpoch ||
                            editorCatalogRevision != eventRevisionR102 else !editorSlotsCurrent(slotClock)
                        val due = checked < 0L || slotClock - checked >= 45_000L || stale
                        val retryDelay = if (checked < 0L || editorServices.isEmpty()) 15_000L else 3_000L
                        if (due && (editorReadAttempt < 0L || slotClock - editorReadAttempt >= retryDelay))
                            refreshEditorAvailability(force = editorServices.isEmpty())
                    }
                    delay(1_000L)
                }
            }
        }
        val slotsFresh = editorSlotsCurrent(slotClock)
        val canSave = !actionLoading && !bookingReviewBusy && !editorBusy && !editorNeedsVerification && !editorSlotsBusy && slotsFresh &&
            editorTime in editorSlots &&
            (moving != null || (editorName.trim().length >= 2 && normalizePhone(editorPhone) != null))
        Dialog(onDismissRequest = { if (!editorBusy) editorOpen = false },
            properties = DialogProperties(usePlatformDefaultWidth = false)) {
            Surface(Modifier.fillMaxWidth(.96f).fillMaxHeight(.88f),
                shape = RoundedCornerShape(24.dp), color = p.paper) {
                Column(Modifier.padding(18.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(if (moving != null) "Đổi lịch" else "Thêm lịch", fontSize = 23.sp,
                            fontFamily = FontFamily.Serif, fontWeight = FontWeight.SemiBold, color = p.ink,
                            modifier = Modifier.weight(1f))
                        TextButton(onClick = { editorOpen = false }, enabled = !editorBusy) { Text("Đóng") }
                    }
                    HorizontalDivider(color = p.border)
                    Column(Modifier.weight(1f).verticalScroll(rememberScrollState()),
                        verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Spacer(Modifier.height(4.dp))
                        Text("Lịch hẹn", fontWeight = FontWeight.SemiBold, color = p.ink)
                        if (moving != null) {
                            Text(moving.optString("service"), color = p.ink)
                            Text("Hiện tại: " + moving.optString("date") + " · " + moving.optString("time"),
                                fontSize = 12.sp, color = p.secondary)
                        } else {
                            Text("Chọn dịch vụ", fontSize = 12.sp, color = p.secondary)
                            if (editorCatalogBusy && editorServices.isEmpty()) {
                                LinearProgressIndicator(Modifier.fillMaxWidth(), color = p.accent)
                            }
                            if (editorServices.isEmpty()) TextButton(
                                onClick = { refreshEditorAvailability(force = true) },
                                enabled = !editorBusy && !editorCatalogBusy && !editorSlotsBusy && !editorNeedsVerification
                            ) { Text("Tải lại dịch vụ") }
                            editorServices.forEach { service ->
                                val id = service.optString("id")
                                val name = service.optString("vi").ifBlank { service.optString("sk") }
                                FilterChip(
                                    selected = editorServiceId == id,
                                    onClick = { editorServiceId = id; loadEditorSlots() },
                                    enabled = !editorBusy && !editorNeedsVerification,
                                    label = { Text(name + " · " + service.optInt("minutes") + " phút") }
                                )
                            }
                        }
                        OutlinedButton(onClick = {
                            DatePickerDialog(this@MainActivity, { _, year, month, dayOfMonth ->
                                editorDate = LocalDate.of(year, month + 1, dayOfMonth)
                                loadEditorSlots()
                            }, editorDate.year, editorDate.monthValue - 1, editorDate.dayOfMonth).show()
                        }, enabled = !editorBusy && !editorNeedsVerification, modifier = Modifier.fillMaxWidth()) {
                            Icon(Icons.Default.CalendarMonth, null)
                            Spacer(Modifier.width(8.dp))
                            Text(editorDate.format(DateTimeFormatter.ofPattern("dd/MM/yyyy")))
                        }
                        if (moving == null && (editorGuestLimit > 1 || editorGuests > editorGuestLimit)) {
                            Text("Số khách: $editorGuests", color = p.ink)
                            Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                                horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                                (1..editorGuestLimit).forEach { count ->
                                    FilterChip(selected = editorGuests == count,
                                        onClick = { editorGuests = count; loadEditorSlots() },
                                        enabled = !editorBusy && !editorNeedsVerification,
                                        label = { Text("$count khách") })
                                }
                            }
                        }
                        Text("Giờ trống từ website", color = p.secondary, fontSize = 12.sp)
                        if (editorSlotsBusy) LinearProgressIndicator(Modifier.fillMaxWidth())
                        if (!slotsFresh && !editorSlotsBusy) Text("Giờ trống chưa xác minh · chỉ xem", fontSize = 12.sp, color = p.secondary)
                        if (slotsFresh && editorSlots.isEmpty()) Text("Chưa có giờ trống cho dịch vụ và ngày đã chọn.", fontSize = 12.sp, color = p.secondary)
                        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                            editorSlots.forEach { slot ->
                                FilterChip(selected = editorTime == slot, onClick = { if (editorSlotsCurrent()) editorTime = slot },
                                    enabled = slotsFresh && !editorBusy && !editorNeedsVerification, label = { Text(slot) })
                            }
                        }
                        TextButton(onClick = { refreshEditorAvailability(force = true) },
                            enabled = !editorBusy && !editorNeedsVerification && !editorCatalogBusy && !editorSlotsBusy) { Text("Tải lại dịch vụ và giờ trống") }
                        if (moving == null) {
                            OutlinedTextField(editorName, { editorName = it }, enabled = !editorBusy && !editorNeedsVerification, label = { Text("Tên khách") },
                                singleLine = true, modifier = Modifier.fillMaxWidth())
                            OutlinedTextField(editorPhone, { editorPhone = it }, enabled = !editorBusy && !editorNeedsVerification, label = { Text("Số điện thoại") },
                                singleLine = true, modifier = Modifier.fillMaxWidth())
                            OutlinedTextField(editorEmail, { editorEmail = it }, enabled = !editorBusy && !editorNeedsVerification, label = { Text("Email (không bắt buộc)") },
                                singleLine = true, modifier = Modifier.fillMaxWidth())
                            OutlinedTextField(editorNote, { editorNote = it }, enabled = !editorBusy && !editorNeedsVerification, label = { Text("Ghi chú") },
                                maxLines = 4, modifier = Modifier.fillMaxWidth())
                        }
                        if (editorError.isNotBlank()) Text(editorError, color = MaterialTheme.colorScheme.error, fontSize = 12.sp)
                        if (editorNeedsVerification) TextButton(onClick = { inspectBookingReview() },
                            enabled = !editorBusy && !bookingReviewBusy) { Text("Đối chiếu giao dịch") }
                    }
                    HorizontalDivider(color = p.border)
                    Button(onClick = { submitBookingEditor() }, enabled = canSave,
                        modifier = Modifier.fillMaxWidth()) {
                        if (editorBusy) CircularProgressIndicator(Modifier.size(16.dp),
                            strokeWidth = 2.dp, color = Color.White)
                        else Text(if (moving != null) "Lưu giờ hẹn mới" else "Tạo lịch hẹn")
                    }
                }
            }
        }
    }

    @Composable
    private fun Appointments(p: Palette) {
        val filtered = bookings.filter { b ->
            val ok = matchesCalendarFilter(b, bookingFilter)
            val hay = listOf(b.optString("name"), b.optString("phone"), b.optString("service")).joinToString(" ").lowercase()
            ok && (bookingSearch.isBlank() || hay.contains(bookingSearch.lowercase()))
        }.sortedWith(compareBy<JSONObject> { it.optString("time") }.thenBy { displayName(it) }.thenBy { it.optString("id") })
        val names = listOf("Lịch đã đặt", "Lịch còn lại", "Cần phục vụ", "Đang chờ", "Đã đến", "Đang làm", "Hoàn thành", "Không đến", "Đã hủy", "Tất cả", "Cần kiểm tra", "Đã đến (tổng)", "Quá giờ", "Sắp đến")
        LazyColumn(contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)) {
            item {
                Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(8.dp)){
                    Button(onClick={},enabled=false,modifier=Modifier.weight(1f)){Text("Lịch hẹn")}
                    OutlinedButton(onClick={screen="availability"},modifier=Modifier.weight(1f)){Text("Giờ trống")}
                }
                VIPPanel(p) {
                    Row(verticalAlignment = Alignment.Top) {
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Text("LỊCH HẸN · HOUSE NAIL", fontSize = 10.sp, letterSpacing = 2.4.sp,
                                color = p.accent, fontWeight = FontWeight.SemiBold)
                            Text("Lịch hẹn trong ngày", fontSize = 22.sp,
                                fontFamily = FontFamily.Serif, color = p.ink)
                        }
                        Icon(Icons.Default.Event, null, tint = p.champagne, modifier = Modifier.size(26.dp))
                    }
                    Spacer(Modifier.height(14.dp))
                    DaySelector(p)
                    Spacer(Modifier.height(14.dp))
                    HorizontalDivider(color = p.border)
                    Spacer(Modifier.height(10.dp))
                    SyncBanner(p)
                    Spacer(Modifier.height(12.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        if (!staffAccount) OutlinedButton(onClick = { screen = "waitlist" }, modifier = Modifier.weight(1f)) {
                            Text("Danh sách chờ", fontSize = 12.sp, maxLines = 1)
                        }
                        Button(onClick = { openBookingEditor() }, modifier = Modifier.weight(1f)) {
                            Icon(Icons.Default.AddCircle, null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("Thêm lịch")
                        }
                    }
                }
            }
            if (staffAccount) item {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf("Đang chờ" to "pending", "Đang làm" to "serving", "Hoàn thành" to "completed").forEach { (label, stage) ->
                        val count = bookings.count { matchesCalendarFilter(it, label) }
                        StaffStatusTile(p, label, count, if (stage == "completed") Icons.Default.CheckCircle else Icons.Default.Schedule, Modifier.weight(1f)) { bookingFilter = label }
                    }
                }
            }
            item {
                OutlinedTextField(value = bookingSearch, onValueChange = { bookingSearch = it },
                    modifier = Modifier.fillMaxWidth(), singleLine = true,
                    placeholder = { Text("Tên khách, số điện thoại hoặc dịch vụ") },
                    leadingIcon = { Icon(Icons.Default.Search, null, tint = p.accent) },
                    trailingIcon = { if (bookingSearch.isNotEmpty()) IconButton(onClick = { bookingSearch = "" }) { Icon(Icons.Default.Cancel, "Xóa tìm kiếm") } },
                    shape = RoundedCornerShape(15.dp))
            }
            item {
                SectionTitle(p, "Trạng thái lịch", "Chọn để xem đúng những lịch cần xử lý")
                Spacer(Modifier.height(10.dp))
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    names.forEach { name ->
                        val count = bookings.count { matchesCalendarFilter(it, name) }
                        val selected = bookingFilter == name
                        Row(Modifier.clip(CircleShape).background(if(selected) p.accent else p.surface)
                            .border(.8.dp, p.border, CircleShape).clickable { bookingFilter=name }
                            .padding(horizontal = 13.dp, vertical = 10.dp), horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                            Text(name, fontSize = 13.sp, color = if(selected) Color.White else p.ink)
                            Text(dayCount(count), fontSize = 10.sp, fontWeight = FontWeight.Bold,
                                color = if(selected) Color.White else p.ink)
                        }
                    }
                }
            }
            item {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(dayCount(filtered.size) + " lịch phù hợp", fontSize = 17.sp,
                        fontFamily = FontFamily.Serif, color = p.ink, modifier = Modifier.weight(1f))
                    Row(Modifier.clip(RoundedCornerShape(10.dp)).background(p.surface),
                        horizontalArrangement = Arrangement.spacedBy(1.dp)) {
                        listOf("Timeline" to true, "Danh sách" to false).forEach { (name, mode) ->
                            Text(name, fontSize = 12.sp,
                                color = if(timelineMode==mode) Color.White else p.ink,
                                modifier = Modifier.clip(RoundedCornerShape(9.dp))
                                    .background(if(timelineMode==mode) p.accent else p.surface)
                                    .clickable { timelineMode=mode }
                                    .padding(horizontal = 10.dp, vertical = 9.dp))
                        }
                    }
                }
            }
            if (loading && bookings.isEmpty()) item {
                Row(Modifier.padding(20.dp), horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                    CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                    Text("Đang cập nhật lịch từ website…", color = p.secondary)
                }
            }
            if (filtered.isEmpty() && !loading) item {
                VIPPanel(p) {
                    if (lastSync == null) EmptyBlock(p, "Chưa có dữ liệu xác nhận", daySyncText())
                    else EmptyBlock(p, "Chưa có lịch phù hợp", "Đổi bộ lọc, chọn ngày khác hoặc tạo lịch mới.")
                }
            }
            items(filtered, key = { it.optString("id") }) { b -> BookingCard(p, b) }
            item {
                Text(daySyncText(),
                    color = p.secondary, fontSize = 12.sp,
                    modifier = Modifier.fillMaxWidth(), textAlign = TextAlign.Center)
            }
        }
    }

    @Composable
    private fun BookingCard(p: Palette, b: JSONObject) {
        VIPPanel(p) {
            if(timelineMode) {
                Row(verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                    Box(Modifier.size(8.dp).clip(CircleShape).background(
                        if(b.cancelled()) p.secondary else if(b.completed()) Color(0xFF478C70) else if(b.noShow()) Color.Red else p.accent))
                    Text(b.optString("time") + " – " + b.optString("endTime"),
                        fontSize = 12.sp, fontWeight = FontWeight.SemiBold,
                        color = p.accent, modifier = Modifier.weight(1f))
                    Text(bookingCategory(b),
                        fontSize = 11.sp, color = p.accent)
                }
                Spacer(Modifier.height(10.dp))
                HorizontalDivider(color = p.border)
                Spacer(Modifier.height(10.dp))
            }
            Row(Modifier.clickable { openVerifiedBooking(b) }, horizontalArrangement = Arrangement.spacedBy(14.dp),
                verticalAlignment = Alignment.Top) {
                Column(Modifier.width(60.dp).clip(RoundedCornerShape(14.dp))
                        .background(p.accent.copy(alpha=.08f)).padding(vertical=12.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(b.optString("time"), fontSize = 19.sp, fontWeight = FontWeight.Bold, color=p.accent)
                    Box(Modifier.width(1.dp).height(22.dp).background(p.accent.copy(alpha=.35f)))
                    Text(b.optString("endTime"), fontSize=12.sp, color=p.accent)
                }
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(displayName(b), fontSize = 16.sp, fontWeight=FontWeight.SemiBold, color = p.ink)
                    Text(b.optString("service"), fontSize=14.sp, color=p.secondary)
                    StatusPill(p, b)
                    b.optString("phone").takeIf(String::isNotBlank)?.let {
                        Row(verticalAlignment=Alignment.CenterVertically) {
                            Icon(Icons.Default.Phone, null, modifier=Modifier.size(13.dp), tint=p.secondary)
                            Spacer(Modifier.width(4.dp))
                            Text(it, fontSize=12.sp, color=p.secondary)
                        }
                    }
                    Text(durationMinutes(b).toString() + " phút · " + b.optInt("guestCount",1)+" khách",
                        fontSize=12.sp,color=p.secondary)
                    Text(bookingSourceLabel(b),
                        fontSize=12.sp, color=p.secondary)
                    b.optString("note").takeIf(String::isNotBlank)?.let {
                        Text(it, fontSize=12.sp, maxLines=2, color=p.accent)
                    }
                }
                Icon(Icons.Default.ChevronRight, null, tint=p.secondary, modifier=Modifier.size(16.dp))
            }
            val phone = normalizePhone(b.optString("phone"))
            if(phone!=null && matchesCalendarFilter(b, "Cần phục vụ")) {
                Spacer(Modifier.height(10.dp))
                HorizontalDivider(color=p.border)
                TextButton(onClick={ if(currentBooking(b)){selectedMember=phone;tab=3}else openVerifiedBooking(b) }) {
                    Icon(Icons.Default.CreditCard, null, modifier=Modifier.size(16.dp))
                    Spacer(Modifier.width(5.dp))
                    Text("Tích điểm / Quản lý thẻ", fontSize=12.sp)
                    Spacer(Modifier.weight(1f))
                    Icon(Icons.Default.ChevronRight, null, modifier=Modifier.size(14.dp))
                }
            }
        }
    }

    @Composable
    private fun BookingDetail(p: Palette, b: JSONObject) {
        val id = b.optString("id")
        val version = HNBookingContractR10824.nonnegativeInt(b.opt("version")) ?: -1
        val revision = HNBookingContractR10824.nonnegativeInt(b.opt("operationRevision")) ?: -1
        // Staff projections carry real revisions without the owner capability flag.
        val guarded = version >= 0
        val receipt = listOf(b.optString("status"), b.optString("completedAt"), b.optString("outcomeAt"), b.optString("attendanceOutcome"))
        var rewardToken by remember(id, version, revision, receipt) { mutableStateOf<String?>(null) }
        var confirmCancel by remember(id, version, revision, receipt) { mutableStateOf(false) }
        var confirmOutcome by remember(id, version, revision, receipt) { mutableStateOf(false) }
        var confirmComplete by remember(id, version, revision, receipt) { mutableStateOf(false) }
        var confirmReconcile by remember(id, version, revision, receipt) { mutableStateOf(false) }
        var rewardReconcile by remember(id, version, revision, receipt) { mutableStateOf(false) }
        var confirmBookingReward by remember(id, version, revision, receipt) { mutableStateOf(false) }
        var confirmUndoAttendance by remember(id, version, revision, receipt) { mutableStateOf(false) }
        var showAssignment by remember(id,r93Session) { mutableStateOf(false) }
        var updating by remember(id,r93Session) { mutableStateOf(false) }
        val detailSession = r93Session
        val writeBusy = updating || actionLoading || editorBusy || bookingReviewBusy
        val canAct=guarded&&dayFresh&&currentBooking(b)
        if(!canAct){
            // Preserve a separate read-only view; never render old operation or reward controls.
            LaunchedEffect(id,canAct){confirmCancel=false;confirmOutcome=false;confirmComplete=false;confirmReconcile=false;confirmBookingReward=false;confirmUndoAttendance=false;showAssignment=false;rewardToken=null}
            Column(Modifier.fillMaxWidth().padding(16.dp),verticalArrangement=Arrangement.spacedBy(12.dp)){
                Text("Bản xác nhận trước · chỉ xem",fontWeight=FontWeight.Bold,color=p.secondary)
                VIPPanel(p){
                    Text(displayName(b),fontSize=22.sp,fontWeight=FontWeight.SemiBold,color=p.ink)
                    LabelLine(p,"Dịch vụ",b.optString("service"))
                    LabelLine(p,"Ngày",b.optString("date")+" · "+b.optString("time")+"–"+b.optString("endTime"))
                    StatusPill(p,b)
                }
                OutlinedButton(onClick={openVerifiedBooking(b)},modifier=Modifier.fillMaxWidth()){Text("Xác minh lại lịch")}
            }
            return
        }
        val stage = b.optString("serviceStage", "pending")
        val date = runCatching { LocalDate.parse(b.optString("date")) }.getOrNull()
        val today = LocalDate.now(zone)
        val start = runCatching { LocalTime.parse(b.optString("time")) }.getOrNull()
        val started = date != null && (
            date < today || (date == today && (stage in listOf("arrived", "serving") ||
                (start != null && !start.isAfter(LocalTime.now(zone)))))
        )
        fun saveStage(next: String) {
            val ticket=dayConfirmedTicket ?: return
            if (detailSession != r93Session || updating || actionLoading || editorBusy || bookingReviewBusy || !guarded || revision < 0 || !currentBooking(b)) return
            updating = true; actionLoading = true
            lifecycleScope.launch {
                try {
                    val fields = JSONObject().put("id", b.optString("id"))
                        .put("revision", revision).put("stage", next)
                    fields.put("expectedVersion", version)
                    val result = withContext(Dispatchers.IO) { api.callForSession(ticket,"adminOperationSave", JSONArray().put(fields)) }
                    check(HNNativeSession.isCurrent(ticket))
                    val confirmedRevision = HNBookingContractR10824.nonnegativeInt(result.opt("revision"))
                    check(result.opt("id") == id && result.opt("stage") == next &&
                        confirmedRevision != null && confirmedRevision > revision)
                    val updated = withContext(Dispatchers.IO) { verifiedAttendanceRow(ticket, b, result.optJSONObject("booking")) }
                    if (detailSession != r93Session || !authenticated || !HNNativeSession.isCurrent(ticket)) return@launch
                    check(updated.opt("serviceStage") == next &&
                        (HNBookingContractR10824.nonnegativeInt(updated.opt("operationRevision")) ?: -1) >= confirmedRevision)
                    publishAttendanceRow(updated)
                    toast("Đã đồng bộ trạng thái: " + when (next) {
                        "arrived" -> "Đã đến"; "serving" -> "Đang phục vụ"; else -> "Đang chờ"
                    })
                } catch (_: ApiClient.AuthException) {
                    if (detailSession == r93Session && authenticated) openLogin()
                } catch (e: kotlinx.coroutines.CancellationException) {
                    throw e
                } catch (e: Exception) {
                    if (detailSession == r93Session && authenticated) {
                        toast("Chưa xác nhận được trạng thái. Tải lại lịch trước khi thử lại.")
                        invalidateDayAuthority();invalidateReportAuthority();eventRevisionR102++;reloadDay()
                    }
                } finally {
                    if (detailSession == r93Session) { updating = false; actionLoading = false }
                }
            }
        }
        fun complete(reward: Boolean, reconcile: Boolean = false) {
            val ticket=dayConfirmedTicket ?: return
            val eligible = HNBookingContractR10824.eligibleCompletion(b.completed(), b.optString("status") == "cancelled", b.noShow(),
                HNBookingContractR10824.nonnegativeInt(b.opt("loyaltyPointsAwarded")), started, matchesCalendarFilter(b, "Cần phục vụ"), reconcile)
            if (detailSession != r93Session || updating || actionLoading || editorBusy || bookingReviewBusy || !guarded || !currentBooking(b) || !eligible) return
            updating = true; actionLoading = true
            lifecycleScope.launch {
                try {
                    val options = JSONObject().put("reconcile", reconcile).put("rewardConfirmed", reward)
                    options.put("expectedVersion", version).put("requireRewardToken", true)
                    if (reward) options.put("rewardToken", requireNotNull(rewardToken) { "Tải lại lịch để xác nhận ưu đãi." })
                    val result = withContext(Dispatchers.IO) {
                        api.callForSession(ticket,"adminCompleteBooking", JSONArray().put(b.optString("id")).put(options))
                    }
                    check(HNNativeSession.isCurrent(ticket))
                    val points = HNBookingContractR10824.nonnegativeInt(result.opt("pointsAwarded"))
                    val confirmation = result.opt("confirmationRequired") == true
                    if (confirmation) {
                        val token = result.opt("rewardToken") as? String
                        check(HNBookingContractR10824.validReward(result.optString("id"), id, confirmation,
                            points, result.optString("loyaltyStatus"), token))
                        if (detailSession != r93Session || !authenticated || !HNNativeSession.isCurrent(ticket)) return@launch
                        rewardToken = token
                        rewardReconcile = reconcile
                        confirmBookingReward = true
                    } else {
                        check(HNBookingContractR10824.validCompletion(result.optString("id"), id,
                            result.optString("completedAt"), points, result.optString("loyaltyStatus"),
                            result.opt("replayed") == true, confirmation))
                        val updated = withContext(Dispatchers.IO) { verifiedAttendanceRow(ticket, b, result.optJSONObject("booking")) }
                        check(updated.completed() && !updated.noShow() &&
                            updated.opt("completedAt") == result.opt("completedAt") &&
                            (HNBookingContractR10824.nonnegativeInt(updated.opt("loyaltyPointsAwarded")) ?: 0) >= (points ?: 0))
                        if (detailSession != r93Session || !authenticated || !HNNativeSession.isCurrent(ticket)) return@launch
                        publishAttendanceRow(updated)
                        memberRefresh++
                        toast(if ((points ?: 0) > 0) {
                            if (result.opt("replayed") == true) "Lịch đã ghi điểm trước đó." else "Đã hoàn thành · Đã ghi 1 lượt."
                        } else "Đã hoàn thành · Chưa cộng điểm.")
                    }
                } catch (_: ApiClient.AuthException) {
                    if (detailSession == r93Session && authenticated) openLogin()
                } catch (e: kotlinx.coroutines.CancellationException) {
                    throw e
                } catch (e: Exception) {
                    if (detailSession == r93Session && authenticated) {
                        toast("Chưa xác nhận được hoàn thành lịch. Kiểm tra lại trước khi thử.")
                        invalidateDayAuthority();invalidateReportAuthority();eventRevisionR102++;reloadDay()
                    }
                } finally {
                    if (detailSession == r93Session) { updating = false; actionLoading = false }
                }
            }
        }
        val ended = runCatching {
            val date = LocalDate.parse(b.optString("date"))
            val end = LocalTime.parse(b.optString("endTime"))
            !date.atTime(end).atZone(zone).toInstant().isAfter(java.time.Instant.now())
        }.getOrDefault(false)
        val editable = matchesCalendarFilter(b, "Cần phục vụ") || bookingCategory(b) == "Không đến"
        LazyColumn(contentPadding=PaddingValues(16.dp), verticalArrangement=Arrangement.spacedBy(14.dp)) {
            item {
                VIPPanel(p) {
                    Text(displayName(b), fontSize=22.sp, fontFamily=FontFamily.Serif,
                        fontWeight=FontWeight.SemiBold, color=p.ink)
                    Spacer(Modifier.height(10.dp))
                    LabelLine(p, "Dịch vụ", b.optString("service"))
                    LabelLine(p, "Ngày", b.optString("date")+" · "+b.optString("time")+"–"+b.optString("endTime"))
                    LabelLine(p, "Số khách", b.optInt("guestCount",1).toString())
                }
            }
            item {
                VIPPanel(p) {
                    Text("Thông tin khách", fontWeight=FontWeight.SemiBold, color=p.ink)
                    Spacer(Modifier.height(10.dp))
                    b.optString("phone").takeIf(String::isNotBlank)?.let {
                        LabelLine(p, "Điện thoại", it)
                        TextButton(onClick={ startActivity(android.content.Intent(android.content.Intent.ACTION_DIAL,
                            android.net.Uri.parse("tel:"+it))) }) { Text("Gọi khách") }
                        val normalized=normalizePhone(it)
                        if(normalized!=null) TextButton(onClick={selectedMember=normalized;tab=3}) {
                            Text("Mở thẻ khách")
                        }
                        if(normalized!=null && !staffAccount) TextButton(onClick={
                            selectedBooking = null
                            screen = "customer-history:" + normalized
                        }) { Text("Hồ sơ và lịch sử khách") }
                    }
                    b.optString("email").takeIf(String::isNotBlank)?.let { LabelLine(p, "Email", it) }
                    b.optString("note").takeIf(String::isNotBlank)?.let { Text(it,color=p.secondary) }
                }
            }
            if(!staffAccount && matchesCalendarFilter(b,"Lịch còn lại")) item {
                VIPPanel(p){
                    Text("Phân công nhân viên",fontWeight=FontWeight.SemiBold,color=p.ink)
                    val count=b.optJSONArray("staffIds")?.length()
                    Text(if(count==null)"Chưa xác minh danh sách" else if(count==0)"Chưa phân công" else "$count nhân viên đã phân công",fontSize=13.sp,color=p.secondary)
                    OutlinedButton(onClick={showAssignment=true},enabled=!writeBusy&&!loading,modifier=Modifier.fillMaxWidth()){Text("Chọn nhân viên")}
                }
            }
            if (b.completed() && b.optString("status") != "cancelled" && !b.noShow() &&
                HNBookingContractR10824.nonnegativeInt(b.opt("loyaltyPointsAwarded")) == 0) item {
                VIPPanel(p) {
                    Text("Tích điểm còn thiếu", fontWeight=FontWeight.SemiBold, color=p.ink)
                    OutlinedButton(onClick={confirmReconcile=true},enabled=!writeBusy){Text("Ghi bù 1 lượt vào thẻ của khách")}
                    if(!staffAccount) OutlinedButton(onClick={confirmUndoAttendance=true},enabled=!writeBusy &&
                        !b.optString("completedAt").isBlank() && !b.isNull("completedAt")) {Text("Hoàn tác xác nhận đã đến")}
                }
            }
            if(editable) item {
                VIPPanel(p) {
                    Text("Quản lý lịch", fontWeight=FontWeight.SemiBold, color=p.ink)
                    Spacer(Modifier.height(9.dp))
                    if (!b.noShow()) {
                        when (stage) {
                            "arrived" -> {
                                TextButton(onClick = { saveStage("pending") }, enabled = !writeBusy) { Text("Về Chờ") }
                                OutlinedButton(onClick = { saveStage("serving") }, enabled = !writeBusy && started) { Text("Bắt đầu phục vụ") }
                            }
                            "serving" -> TextButton(onClick = { saveStage("arrived") }, enabled = !writeBusy) { Text("Về Đã đến") }
                            else -> OutlinedButton(onClick = { saveStage("arrived") }, enabled = !writeBusy && date != null && date <= today) { Text("Đã đến") }
                        }
                        Button(onClick = { confirmComplete = true }, enabled = !writeBusy && started) {
                            Text("Hoàn thành lịch")
                        }
                    }
                    if (bookingCategory(b) == "Đang chờ") TextButton(onClick={openBookingEditor(b)},enabled=!writeBusy) { Text("Đổi ngày / giờ") }
                    TextButton(onClick={confirmOutcome=true}, enabled=!writeBusy && (b.noShow() || (ended && stage == "pending"))) {
                        Text(if(b.noShow()) "Bỏ đánh dấu không đến" else "Đánh dấu khách không đến")
                    }
                    if(!ended) Text("Chỉ đánh dấu không đến sau khi giờ hẹn kết thúc.",
                        color=p.secondary,fontSize=12.sp)
                    if (bookingCategory(b) == "Đang chờ") TextButton(onClick={confirmCancel=true},enabled=!writeBusy) {
                        Text("Hủy lịch hẹn",color=MaterialTheme.colorScheme.error)
                    }
                }
            }
        }
        if(showAssignment&&!staffAccount&&authenticated) R93AssignmentEditor(api,p,lifecycle,r93Session,id,b.optString("date"),{showAssignment=false},{reloadDay();reportRefresh++},::openLogin)
        if (confirmUndoAttendance) AlertDialog(
            onDismissRequest = { confirmUndoAttendance = false },
            title = { Text("Hoàn tác xác nhận đã đến?") },
            text = { Text("Máy chủ sẽ kiểm tra lịch và lượt tích điểm liên quan trước khi hoàn tác.") },
            confirmButton = { TextButton(onClick = {
                confirmUndoAttendance = false
                val args = JSONArray().put(id)
                args.put(JSONObject().put("version", version).put("completedAt", b.getString("completedAt")))
                mutate("adminUndoAttendance", args, "Đã hoàn tác xác nhận đã đến.", b, detailSession)
            }) { Text("Hoàn tác") } },
            dismissButton = { TextButton(onClick = { confirmUndoAttendance = false }) { Text("Quay lại") } }
        )
        if (confirmComplete) AlertDialog(
            onDismissRequest = { confirmComplete = false },
            title = { Text("Xác nhận hoàn thành lịch?") },
            text = { Text("Nếu có thẻ hợp lệ, hệ thống sẽ ghi lượt tích điểm cho khách.") },
            confirmButton = { TextButton(onClick = { confirmComplete = false; complete(false) }) { Text("Xác nhận") } },
            dismissButton = { TextButton(onClick = { confirmComplete = false }) { Text("Quay lại") } }
        )
        if (confirmReconcile) AlertDialog(
            onDismissRequest={confirmReconcile=false},
            title={Text("Ghi bù một lượt cho lịch này?")},
            text={Text("Máy chủ kiểm tra đúng lịch, thẻ hợp lệ và chống cộng điểm trùng.")},
            confirmButton={TextButton(onClick={confirmReconcile=false;complete(false,true)},enabled=!writeBusy){Text("Kiểm tra và ghi bù")}},
            dismissButton={TextButton(onClick={confirmReconcile=false}){Text("Quay lại")}}
        )
        if (confirmBookingReward) AlertDialog(
            onDismissRequest = { confirmBookingReward = false },
            title = { Text("Ưu đãi lượt thứ 6") },
            text = { Text("Bạn đã giảm 10 € cho khách khi thanh toán chưa?") },
            confirmButton = { TextButton(onClick = { confirmBookingReward = false; complete(true,rewardReconcile) }) { Text("Đã giảm 10 €") } },
            dismissButton = { TextButton(onClick = { confirmBookingReward = false }) { Text("Để sau") } }
        )
        if(confirmCancel) AlertDialog(onDismissRequest={confirmCancel=false},
            title={Text("Hủy lịch hẹn?")},
            text={Text("Hủy lịch của "+displayName(b)+" lúc "+b.optString("time")+"?")},
            confirmButton={TextButton(onClick={
                confirmCancel=false
                val version = b.optInt("version", -1)
                if (version < 0) {
                    toast("Hãy tải lại lịch trước khi hủy.")
                    reloadDay()
                } else {
                    mutate("adminEdit", JSONArray().put(b.optString("id")).put("cancel")
                        .put(JSONObject.NULL).put(JSONObject.NULL).put(version), "Đã hủy lịch hẹn.", b, detailSession)
                }
            }){Text("Xác nhận hủy",color=MaterialTheme.colorScheme.error)}},
            dismissButton={TextButton(onClick={confirmCancel=false}){Text("Không")}})
        if(confirmOutcome) AlertDialog(onDismissRequest={confirmOutcome=false},
            title={Text("Cập nhật trạng thái khách?")},
            text={Text(if(b.noShow()) "Bỏ đánh dấu không đến cho lịch này?" else "Xác nhận khách không đến sau giờ hẹn?")},
            confirmButton={TextButton(onClick={
                confirmOutcome=false
                val args = JSONArray().put(id).put(if (b.noShow()) JSONObject.NULL else "no_show")
                args.put(JSONObject().put("version", version).put("outcomeAt", b.opt("outcomeAt") ?: JSONObject.NULL))
                mutate("adminSetBookingOutcome",args,"Đã cập nhật trạng thái khách.", b, detailSession)
            }){Text("Xác nhận")}},
            dismissButton={TextButton(onClick={confirmOutcome=false}){Text("Đóng")}})
    }

    @Composable
    private fun QuickScan(p: Palette) {
        val session=r93Session
        R93LiveQrScreen(lifecycle,session,photoPending=qrRequest!=null,
            accept={raw->
                if(!authenticated||!deviceUnlocked||r93Session!=session||tab!=2||screen!="main")false
                else {
                    val identifier=memberIdentifier(raw)
                    if(identifier==null)false
                    else{
                        qrRequest=null
                        selectedMember=identifier
                        tab=3
                        true
                    }
                }
            },
            phone={raw->raw.takeIf{!it.contains("://")}?.let{normalizePhone(it)}},
            onPhoto={startQrPhoto()},
            onLink={openSmartLink()})
    }

    @Composable
    private fun StaffHome(p: Palette) {
        val open = bookings.filter { matchesCalendarFilter(it, "Cần phục vụ") }
            .sortedWith(compareBy<JSONObject> { it.optString("time") }.thenBy { it.optString("id") })
        LazyColumn(contentPadding = PaddingValues(horizontal = 16.dp, vertical = 14.dp),
            verticalArrangement = Arrangement.spacedBy(15.dp)) {
            item { VIPPanel(p) {
                Text("BÀN LÀM VIỆC · NHÂN VIÊN", fontSize = 10.sp, fontWeight = FontWeight.Bold, letterSpacing = 2.sp, color = p.accent)
                Spacer(Modifier.height(12.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("Tổng quan công việc", fontSize = 22.sp, fontFamily = FontFamily.Serif, fontWeight = FontWeight.SemiBold, color = p.ink)
                        Text(selectedDay.toString(), fontSize = 14.sp, color = p.secondary)
                    }
                    OutlinedButton(onClick = { selectCalendarDay(LocalDate.now(zone)); reloadDay() }) { Text("Hôm nay") }
                }
                Spacer(Modifier.height(12.dp)); SyncBanner(p)
            } }
            item {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    StaffStatusTile(p, "Chờ phục vụ", open.count { matchesCalendarFilter(it, "Đang chờ") }, Icons.Default.Schedule, Modifier.weight(1f)) { bookingFilter = "Đang chờ"; tab = 1 }
                    StaffStatusTile(p, "Đã đến", open.count { matchesCalendarFilter(it, "Đã đến") }, Icons.Default.Person, Modifier.weight(1f)) { bookingFilter = "Đã đến"; tab = 1 }
                }
                Spacer(Modifier.height(8.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    StaffStatusTile(p, "Đang làm", open.count { matchesCalendarFilter(it, "Đang làm") }, Icons.Default.AutoAwesome, Modifier.weight(1f)) { bookingFilter = "Đang làm"; tab = 1 }
                    StaffStatusTile(p, "Hoàn thành", bookings.count { matchesCalendarFilter(it, "Hoàn thành") }, Icons.Default.CheckCircle, Modifier.weight(1f)) { bookingFilter = "Hoàn thành"; tab = 1 }
                }
            }
            item { VIPPanel(p) {
                Text("Thao tác nhanh", fontWeight = FontWeight.SemiBold, color = p.ink)
                Spacer(Modifier.height(12.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    OutlinedButton(onClick = { openBookingEditor() }, modifier = Modifier.weight(1f)) { Text("Thêm lịch") }
                    OutlinedButton(onClick = { tab = 1; bookingFilter = "Cần phục vụ" }, modifier = Modifier.weight(1f)) { Text("Lịch hẹn") }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    OutlinedButton(onClick = { tab = 2 }, modifier = Modifier.weight(1f)) { Text("Tìm khách") }
                    OutlinedButton(onClick = { tab = 4; startQr() }, modifier = Modifier.weight(1f)) { Text("Quét QR") }
                }
            } }
            item { Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Lịch cần xử lý", fontSize = 20.sp, fontFamily = FontFamily.Serif, fontWeight = FontWeight.SemiBold, color = p.ink, modifier = Modifier.weight(1f))
                TextButton(onClick = { bookingFilter = "Cần phục vụ"; tab = 1 }) { Text("Xem lịch cần phục vụ") }
            } }
            if (loading && bookings.isEmpty()) item { LinearProgressIndicator(Modifier.fillMaxWidth()) }
            else if (lastSync == null) item { VIPPanel(p) { Text(daySyncText(), color = p.secondary) } }
            else if (open.isEmpty()) item { VIPPanel(p) { Text("Không còn lịch chờ xử lý trong ngày này", color = p.accent) } }
            items(open.take(5), key = { it.optString("id") }) { b -> VIPPanel(p) { UpcomingRow(p, b) } }
            item { Text("Lịch, trạng thái và điểm được đọc trực tiếp từ dữ liệu chung của tiệm.", fontSize = 12.sp, color = p.secondary) }
            item { TextButton(onClick = ::logout) { Text("Đăng xuất") } }
        }
    }

    @Composable
    private fun StaffStatusTile(p: Palette, label: String, count: Int, symbol: ImageVector, modifier: Modifier, onClick: () -> Unit) {
        Column(modifier.heightIn(min = 102.dp).clip(RoundedCornerShape(15.dp)).background(p.surface)
            .clickable(onClick = onClick).padding(10.dp), horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterVertically)) {
            Icon(symbol, null, tint = p.accent, modifier = Modifier.size(23.dp))
            Text(dayCount(count), fontSize = 25.sp, fontWeight = FontWeight.Bold, color = p.accent)
            Text(label, fontSize = 10.sp, maxLines = 1, fontWeight = FontWeight.SemiBold, color = p.accent)
        }
    }

    @Composable
    private fun StaffDirectory(p: Palette) {
        var query by rememberSaveable { mutableStateOf("") }
        var rows by remember { mutableStateOf<List<JSONObject>>(emptyList()) }
        var loadingDirectory by remember { mutableStateOf(true) }
        var error by remember { mutableStateOf("") }
        val today = LocalDate.now(zone)
        LaunchedEffect(today) {
            try {
                val result = withContext(Dispatchers.IO) {
                    api.callArray("adminList", JSONArray().put(today.minusDays(30).toString()).put(today.toString()))
                }
                rows = (0 until result.length()).mapNotNull { result.optJSONObject(it) }
                    .sortedByDescending { it.optString("date") + it.optString("time") }
                    .distinctBy { normalizePhone(it.optString("phone")) }
            } catch (e: kotlinx.coroutines.CancellationException) { throw e }
            catch (e: Exception) { error = e.message ?: "Không tải được hồ sơ khách." }
            finally { loadingDirectory = false }
        }
        val visible = rows.filter { row ->
            normalizePhone(row.optString("phone")) != null &&
                (displayName(row).contains(query, ignoreCase = true) || row.optString("phone").contains(query))
        }
        LazyColumn(contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            item {
                SectionTitle(p, "Khách hàng", "Khách có lịch trong 30 ngày gần đây")
                OutlinedTextField(query, { query = it }, label = { Text("Tên hoặc số điện thoại") },
                    modifier = Modifier.fillMaxWidth(), singleLine = true)
            }
            if (loadingDirectory) item { LinearProgressIndicator(Modifier.fillMaxWidth()) }
            if (error.isNotBlank()) item { Text(error, color = MaterialTheme.colorScheme.error) }
            if (!loadingDirectory && error.isBlank() && visible.isEmpty()) item { Text("Không có khách phù hợp.", color = p.secondary) }
            items(visible, key = { normalizePhone(it.optString("phone"))!! }) { row ->
                VIPPanel(p) {
                    Text(displayName(row), fontWeight = FontWeight.SemiBold, color = p.ink)
                    LabelLine(p, "Lịch gần nhất", row.optString("date") + " · " + row.optString("service"))
                    TextButton(onClick = { selectedMember = normalizePhone(row.optString("phone")) }) { Text("Mở thẻ khách") }
                }
            }
        }
    }

    @Composable
    private fun Customers(p: Palette) {
        var query by rememberSaveable { mutableStateOf(memberQuery) }
        var cardFilter by rememberSaveable { mutableStateOf("Tất cả") }
        var creatingCard by rememberSaveable { mutableStateOf(false) }
        LaunchedEffect(Unit) { if (members.isEmpty() && !memberLoading) loadMembers() }
        LaunchedEffect(creatingCard,eventRevisionR102) {
            if (!creatingCard) {
                lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
                    if (eventRevisionR102 > 0L && authenticated && deviceUnlocked && !memberLoading && !loading && selectedMember == null) {
                        loadMembers(silent = true)
                    }
                    while (true) {
                        delay(120_000L)
                        if (authenticated && deviceUnlocked && !memberLoading && !loading && selectedMember == null) {
                            loadMembers(silent = true)
                        }
                    }
                }
            }
        }
        val visibleMembers = members.filter { card ->
            when(cardFilter) {
                "VIP" -> effectiveTier(card) == "vip"
                "Sắp đủ lượt" -> card.optString("lockStatus") != "locked" && card.optInt("cycleVisits") >= 5
                "Hoạt động" -> card.optString("lockStatus") != "locked"
                "Đã khóa" -> card.optString("lockStatus") == "locked"
                else -> true
            }
        }
        val vipLoaded = members.count { effectiveTier(it) == "vip" }
        LazyColumn(contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(18.dp)) {
            item {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(selected = !creatingCard, onClick = { creatingCard = false },
                        label = { Text("Danh sách thẻ") }, modifier = Modifier.weight(1f))
                    FilterChip(selected = creatingCard, onClick = { creatingCard = true },
                        label = { Text("Tạo thẻ cho khách") }, modifier = Modifier.weight(1f))
                }
            }
            item {
                OutlinedButton(onClick = { openSmartLink() }, modifier = Modifier.fillMaxWidth()) { Text("Ghép thẻ giấy thông minh") }
                if (!staffAccount) OutlinedButton(onClick = { printedCodeToBind = null; printedDigitalScan=null; screen = "printed-cards" }, modifier = Modifier.fillMaxWidth()) { Text("Thẻ QR in sẵn") }
            }
            if (creatingCard) item {
                CreateMemberCard(p) { cardId ->
                    creatingCard = false
                    selectedMember = cardId
                    memberRefresh++
                    loadMembers()
                }
            }
            if (!creatingCard) {
            item {
                VIPPanel(p) {
                    Row(verticalAlignment = Alignment.Top) {
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(7.dp)) {
                            Text("PRIVATE MEMBERSHIP", fontSize = 10.sp,
                                letterSpacing = 2.5.sp, color = p.accent, fontWeight = FontWeight.SemiBold)
                            Text("Khách hàng thân thiết", fontFamily = FontFamily.Serif, fontSize = 23.sp,
                                fontWeight = FontWeight.SemiBold, color = p.ink)
                            Text("Hồ sơ, hạng VIP và hành trình tích điểm", fontSize = 14.sp, color = p.secondary)
                        }
                        Icon(Icons.Default.WorkspacePremium, null, tint = p.champagne, modifier=Modifier.size(30.dp))
                    }
                    Spacer(Modifier.height(15.dp))
                    HorizontalDivider(color = p.border)
                    Spacer(Modifier.height(15.dp))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(members.size.toString() + "/" + memberTotal,
                                fontSize=23.sp, fontWeight=FontWeight.Bold, color=p.ink)
                            Text("Thẻ đã tải / tổng",fontSize=12.sp,color=p.secondary)
                        }
                        Column(Modifier.weight(1f)) {
                            Text(vipLoaded.toString(),fontSize=23.sp,fontWeight=FontWeight.Bold,color=p.ink)
                            Text("VIP trong thẻ đã tải",fontSize=12.sp,color=p.secondary)
                        }
                    }
                    Spacer(Modifier.height(15.dp))
                    Button(onClick = { startQr() }, modifier=Modifier.fillMaxWidth()) {
                        Icon(Icons.Default.QrCodeScanner, null)
                        Spacer(Modifier.width(8.dp))
                        Text("Quét QR mở thẻ khách")
                    }
                }
            }
            item {
                SectionTitle(p, "Tìm thành viên", "Tìm tên trong danh sách hoặc nhập số điện thoại để mở thẻ")
                Spacer(Modifier.height(10.dp))
                VIPPanel(p) {
                    OutlinedTextField(value=query, onValueChange={query=it},
                        modifier=Modifier.fillMaxWidth(), placeholder={Text("Tên hoặc số điện thoại")},
                        leadingIcon={Icon(Icons.Default.Search,null)},singleLine=true)
                    Spacer(Modifier.height(8.dp))
                    Row(horizontalArrangement=Arrangement.spacedBy(8.dp)) {
                        Button(onClick={loadMembers(query, preservePages = false)},modifier=Modifier.weight(1f)) {
                            Text("Tìm trong danh sách",fontSize=12.sp)
                        }
                        OutlinedButton(onClick={
                            val valid=memberIdentifier(query)
                            if(valid==null)toast("Để mở trực tiếp, hãy nhập số điện thoại hợp lệ.")
                            else selectedMember=valid
                        }){Text("Mở thẻ",fontSize=12.sp)}
                    }
                }
            }
            item {
                SectionTitle(p,"Danh sách thẻ","Bộ lọc áp dụng cho những thẻ đã tải; có thể bấm Tải thêm")
                Spacer(Modifier.height(9.dp))
                Row(Modifier.horizontalScroll(rememberScrollState()),horizontalArrangement=Arrangement.spacedBy(8.dp)) {
                    listOf("Tất cả","VIP","Sắp đủ lượt","Hoạt động","Đã khóa").forEach { name ->
                        val active=cardFilter==name
                        Text(name,fontSize=13.sp,
                            color=if(active) Color.White else p.ink,
                            modifier=Modifier.clip(CircleShape).background(if(active) p.accent else p.surface)
                                .border(.8.dp,p.border,CircleShape).clickable{cardFilter=name}
                                .padding(horizontal=13.dp,vertical=10.dp))
                    }
                }
            }
            if (members.isEmpty() && memberLoading) item {
                Row(Modifier.fillMaxWidth().padding(12.dp), verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.dp)
                    Text("Đang tải thẻ thành viên…", color = p.secondary)
                }
            }
            if(visibleMembers.isEmpty() && !memberLoading) item {
                VIPPanel(p){EmptyBlock(p,"Chưa có thẻ phù hợp","Thử bộ lọc khác hoặc tải thêm thẻ.")}
            }
            items(visibleMembers,key={it.optString("cardId")}) { card -> MemberCard(p,card) }
            if(memberHasMore) item {
                OutlinedButton(onClick={loadMembers(loadMore=true)},enabled=!memberLoading,modifier=Modifier.fillMaxWidth()) {
                    Icon(Icons.Default.ExpandMore,null)
                    Spacer(Modifier.width(7.dp))
                    Text(if (memberLoading) "Đang tải thành viên…" else "Tải thêm thành viên")
                }
            }
            item {
                Text("Quét thẻ chỉ mở hồ sơ. Mọi thao tác cộng lượt, khóa thẻ hoặc hủy thẻ đều cần xác nhận riêng.",
                    color=p.secondary,fontSize=12.sp,modifier=Modifier.padding(vertical=10.dp))
            }
            }
        }
    }

    @Composable
    private fun CreateMemberCard(p: Palette, onCreated: (String) -> Unit) {
        var name by rememberSaveable { mutableStateOf("") }
        var phone by rememberSaveable { mutableStateOf("") }
        var saving by remember { mutableStateOf(false) }
        var error by rememberSaveable { mutableStateOf("") }
        val scope = rememberCoroutineScope()
        VIPPanel(p) {
            Text("Tạo thẻ thành viên", fontSize = 22.sp, fontFamily = FontFamily.Serif, color = p.ink)
            OutlinedTextField(name, { name = it }, label = { Text("Họ và tên khách") },
                modifier = Modifier.fillMaxWidth(), enabled = !saving, singleLine = true)
            OutlinedTextField(phone, { phone = it }, label = { Text("Số điện thoại") },
                modifier = Modifier.fillMaxWidth(), enabled = !saving, singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Phone))
            if (error.isNotBlank()) {
                Text(error, color = MaterialTheme.colorScheme.error, fontSize = 12.sp)
                val memberPhone = normalizePhone(phone)
                if (memberPhone != null) TextButton(onClick = { selectedMember = memberPhone }) {
                    Text("Tra cứu thẻ theo số này")
                }
            }
            Button(modifier = Modifier.fillMaxWidth(), enabled = !saving && name.isNotBlank() && phone.isNotBlank(), onClick = {
                val normalized = normalizePhone(phone)
                val customer = name.trim()
                if (customer.length !in 2..80) {
                    error = "Nhập họ tên từ 2 đến 80 ký tự."
                } else if (normalized == null) {
                    error = "Nhập số điện thoại hợp lệ."
                } else {
                    saving = true
                    error = ""
                    scope.launch {
                        try {
                            val result = withContext(Dispatchers.IO) {
                                val fields = JSONObject().put("name", customer).put("phone", normalized)
                                api.call("adminLoyaltyCreateCard", JSONArray().put(fields))
                            }
                            val cardId = result.optString("cardId")
                            if (cardId.isBlank()) {
                                error = "Chưa xác nhận được thẻ mới. Hãy tra cứu theo số điện thoại."
                            } else {
                                name = ""
                                phone = ""
                                onCreated(cardId)
                            }
                        } catch (_: ApiClient.AuthException) {
                            openLogin()
                        } catch (e: kotlinx.coroutines.CancellationException) {
                            throw e
                        } catch (e: Exception) {
                            error = e.message ?: "Chưa xác nhận được thao tác tạo thẻ."
                        } finally { saving = false }
                    }
                }
            }) { Text(if (saving) "Đang tạo thẻ…" else "Tạo thẻ") }
        }
    }

    // Display-only contact: cardId remains the stable mutation/QR identifier.
    private fun memberContactPhone(card: JSONObject): String? =
        listOf("contactPhone", "profilePhone", "cardId").map { card.optString(it, "") }
            .firstOrNull { Regex("[0-9]{8,15}").matches(it) }

    private fun memberContactText(card: JSONObject): String {
        val number = memberContactPhone(card) ?: return "Chưa có số điện thoại"
        return number + if (card.opt("contactPhoneVerified") == false) " · Chưa xác minh" else ""
    }

    // Advisory only; never use review flags to alter card identity or points.
    private fun memberReviewMessages(card: JSONObject): List<String> {
        val flags = card.optJSONArray("reviewFlags")
        val values = (0 until (flags?.length() ?: 0)).map { flags?.optString(it) }
        return buildList {
            if ("phone_format_review" in values) add("Số điện thoại cần kiểm tra")
            if (card.optBoolean("possibleDuplicate") || "similar_name_one_digit" in values)
                add("Nghi trùng thẻ: tên giống, số gần giống")
        }
    }

    @Composable
    private fun MemberCard(p: Palette, m: JSONObject) {
        VIPPanel(p, Modifier.clickable { selectedMember = m.optString("cardId") }) {
            Row(horizontalArrangement = Arrangement.spacedBy(14.dp), verticalAlignment = Alignment.Top) {
                Box(Modifier.size(52.dp).clip(RoundedCornerShape(16.dp)).background(p.champagne.copy(alpha = .13f)), contentAlignment = Alignment.Center) {
                    Text(m.optString("name", "K").take(1).uppercase(), fontSize = 22.sp, fontFamily = FontFamily.Serif, fontWeight = FontWeight.SemiBold, color = p.accent)
                }
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row {
                        Text(m.optString("name", "Khách hàng"), fontWeight = FontWeight.SemiBold, color = p.ink, modifier = Modifier.weight(1f))
                        Text(tierTitle(effectiveTier(m)).uppercase(), fontSize = 9.sp, fontWeight = FontWeight.Bold, color = p.accent)
                    }
                    Text(memberContactText(m), fontSize = 12.sp, color = p.secondary)
                    memberReviewMessages(m).forEach { Text(it, fontSize = 12.sp, color = MaterialTheme.colorScheme.error) }
                    Row {
                        Text("Hành trình thưởng", fontSize = 12.sp, color = p.ink)
                        Spacer(Modifier.weight(1f))
                        Text(m.optInt("cycleVisits").toString() + "/6", fontSize = 12.sp, color = p.ink)
                    }
                    LinearProgressIndicator(progress = { m.optInt("cycleVisits").coerceIn(0, 6) / 6f }, color = p.champagne)
                    Row {
                        Text(m.optInt("totalVisits").toString() + " lượt đã ghi", fontSize = 12.sp, color = p.secondary)
                        Spacer(Modifier.weight(1f))
                        Text(if (m.optString("lockStatus") == "locked") "Đã khóa" else "Hoạt động", fontSize = 11.sp, color = if (m.optString("lockStatus") == "locked") Color.Red else p.accent)
                    }
                }
                Icon(Icons.Default.ChevronRight, null, tint = p.secondary)
            }
        }
    }

    @Composable
    private fun MemberDetail(p: Palette, phone: String) {
        var card by remember(phone,r93Session) { mutableStateOf<JSONObject?>(null) }
        var retainedPreview by remember(phone,r93Session) { mutableStateOf<JSONObject?>(null) }
        var noShowCount by remember(phone) { mutableStateOf<Int?>(null) }
        var count by remember(phone) { mutableIntStateOf(1) }
        var lockReason by remember(phone) { mutableStateOf("") }
        var confirmReward by remember(phone) { mutableStateOf(false) }
        var confirmVisit by remember(phone,r93Session){mutableStateOf(false)}
        var undoPreview by remember(phone,r93Session){mutableStateOf<Pair<R93LoyaltyUndoPolicy.Balance,R93LoyaltyUndoPolicy.Preview>?>(null)}
        var undoTicket by remember(phone,r93Session){mutableStateOf<HNNativeSession.Ticket?>(null)}
        var undoCheckedAt by remember(phone,r93Session){mutableLongStateOf(-1L)}
        var confirmDelete by remember(phone) { mutableStateOf<JSONObject?>(null) }
        var deleteReason by remember(phone) { mutableStateOf("") }
        var confirmLock by remember(phone) { mutableStateOf(false) }
        var showPaperManagement by remember(phone,r93Session){mutableStateOf(false)}
        var confirmDuplicate by remember(phone) { mutableStateOf<JSONObject?>(null) }
        var bookingChoices by remember(phone) { mutableStateOf<List<JSONObject>>(emptyList()) }
        var feedback by remember(phone) { mutableStateOf("") }
        val visitLimit = if (staffAccount) 5 else 6
        var busy by remember(phone) { mutableStateOf(false) }
        var visitRecovery by remember(phone,r93Session){mutableStateOf(true)}
        var fresh by remember(phone,r93Session){mutableStateOf(false)}
        val session=r93Session
        val scope = rememberCoroutineScope()

        DisposableEffect(lifecycle,phone,session){
            val observer=androidx.lifecycle.LifecycleEventObserver{_,event->
                if(event==androidx.lifecycle.Lifecycle.Event.ON_PAUSE||event==androidx.lifecycle.Lifecycle.Event.ON_STOP){
                    undoPreview=null;undoTicket=null;undoCheckedAt=-1L;confirmVisit=false;confirmReward=false
                }
            }
            lifecycle.addObserver(observer);onDispose{lifecycle.removeObserver(observer)}
        }
        LaunchedEffect(phone, memberRefresh,session) {
            busy = true
            undoPreview=null;undoTicket=null;undoCheckedAt=-1L
            confirmVisit=false;confirmReward=false;confirmLock=false;confirmDelete=null;confirmDuplicate=null;bookingChoices=emptyList()
            fresh=false
            visitRecovery=withContext(Dispatchers.IO){R93VisitJournal.requiresRecovery()}
            try {
                val expected=paperHandoff?.takeIf{it.paper==phone}
                val paper=Manager128Policy.paperCode(phone)
                val (results,stock,ticket)=withContext(Dispatchers.IO) {
                    val ticket=HNNativeSession.current()
                    val identity=api.verifiedSessionScope()
                    check(HNNativeSession.isCurrent(ticket))
                    var result=api.callForSession(ticket,"adminLoyaltyFind",JSONArray().put(phone)).getJSONArray("_value")
                    var stock:R93PaperPolicy.Stock?=null
                    if(result.length()==0&&paper!=null){
                        val inspected=R93PaperReads.inspect(api,ticket,paper)
                        stock=inspected
                        if(R93PaperPolicy.scanRoute(inspected,paper,expected)==R93PaperPolicy.ScanRoute.REREAD_ACTIVE){
                            val issued=checkNotNull(R93PaperPolicy.issued(inspected,paper))
                            result=api.callForSession(ticket,"adminLoyaltyFind",JSONArray().put(paper)).getJSONArray("_value")
                            require(result.length()==1&&R93PaperPolicy.matchesIssued(issued,paper,
                                result.getJSONObject(0).opt("cardId") as? String,result.getJSONObject(0).opt("createdAt") as? String)){
                                "Thẻ vừa thay đổi. Tải lại QR để mở đúng hồ sơ."
                            }
                        }
                    }
                    if(expected!=null){
                        require(result.length()==1&&R93PaperPolicy.matchesIssued(expected,phone,
                            result.getJSONObject(0).opt("cardId") as? String,result.getJSONObject(0).opt("createdAt") as? String)){
                            "Chưa mở được đúng hồ sơ vừa xác nhận. Tải lại thẻ; không kích hoạt lần nữa."
                        }
                    }
                    check(HNNativeSession.isCurrent(ticket)&&api.verifiedSessionScope()==identity&&HNNativeSession.isCurrent(ticket))
                    Triple(result,stock,ticket)
                }
                if(!authenticated||session!=r93Session||selectedMember!=phone||!HNNativeSession.isCurrent(ticket))return@LaunchedEffect
                if(results.length()==0&&paper!=null&&stock!=null&&
                    R93PaperPolicy.scanRoute(stock,paper,expected)==R93PaperPolicy.ScanRoute.ASSIGN){
                    card=null;retainedPreview=null;fresh=false;noShowCount=null;feedback=""
                    openPaperAssignment(paper)
                    return@LaunchedEffect
                }
                val found=if(results.length()==1)results.getJSONObject(0) else null
                if(expected!=null&&found!=null&&paperHandoff==expected){
                    paperHandoff=null
                    toast("Đã xác nhận thẻ giấy và mở đúng hồ sơ khách.")
                }
                val prior=card?:retainedPreview
                if(found!=null&&prior!=null&&R96MemberQrPolicy.sameIssuance(
                    found.opt("cardId") as? String,found.opt("createdAt") as? String,found.opt("digitalQr") as? String,
                    prior.opt("cardId") as? String,prior.opt("createdAt") as? String,prior.opt("digitalQr") as? String)&&
                    R96MemberQrPolicy.matrix(found)==null){
                    R96MemberQrPolicy.matrix(prior)?.let{found.put("qrMatrixV1",JSONArray(it))}
                }
                if(card?.toString()!=found?.toString())card=found
                retainedPreview=null
                fresh=card?.let{it.optString("cardId").isNotBlank()&&it.optString("createdAt").let{v->v.isNotBlank()&&v!="null"}}==true&&authenticated&&session==r93Session
                feedback = when {
                    results.length()>1 -> "Có nhiều thẻ trùng số. Hãy xử lý trên website."
                    results.length()==0&&stock!=null -> when(stock.state){
                        "locked" -> "Thẻ giấy đang khóa. Hãy liên hệ chủ tiệm."
                        "retired" -> "Thẻ giấy đã thu hồi. Hãy quét thẻ đang hoạt động."
                        "active" -> "Chưa xác nhận được hồ sơ của thẻ. Tải lại trước khi thao tác."
                        else -> "QR giấy không còn hợp lệ hoặc không thuộc lô HouseNail."
                    }
                    results.length()==0 -> "Không tìm thấy thẻ."
                    else -> ""
                }
                noShowCount = if (staffAccount) null else try {
                    val details = withContext(Dispatchers.IO) {
                        api.callArray("adminNoShowCustomerInfo", JSONArray().put(JSONArray().put(phone)))
                    }
                    details.optJSONObject(0)?.optInt("noShowCount")
                } catch (e:kotlinx.coroutines.CancellationException){throw e}
                catch(e:ApiClient.AuthException){throw e}
                catch (_: Exception) { null }
            } catch (e:kotlinx.coroutines.CancellationException){throw e}
            catch (e:ApiClient.AuthException){retainedPreview=null;card=null;fresh=false;openLogin()}
            catch (e: Exception) {
                retainedPreview=if(e is java.io.IOException&&authenticated&&session==r93Session&&HNNativeSession.hasVerifiedIdentity())card?:retainedPreview else null
                fresh=false;card=null;noShowCount=null;showPaperManagement=false
                feedback = if(paperHandoff?.paper==phone)
                    "Chưa mở được hồ sơ vừa xác nhận. Tải lại thẻ; không kích hoạt lần nữa."
                    else "Chưa xác minh được thẻ. Hãy kiểm tra kết nối và tải lại."
            } finally { busy = false }
        }

        fun current(t:HNNativeSession.Ticket)=authenticated&&r93Session==session&&HNNativeSession.isCurrent(t)
        fun recoverVisit(){
            if(busy||actionLoading||!authenticated)return
            busy=true;fresh=false;feedback=""
            scope.launch{
                var pending:R93VisitJournal.Pending?=null
                try{
                    val t=withContext(Dispatchers.IO){
                        val ticket=HNNativeSession.current()
                        api.verifiedSessionScope()
                        check(HNNativeSession.isCurrent(ticket));ticket
                    }
                    val entry=withContext(Dispatchers.IO){R93VisitJournal.beginRecovery(t)}
                    pending=entry
                    if(entry==null){memberRefresh++;return@launch}
                    var receipt=withContext(Dispatchers.IO){api.callForSession(t,"adminLoyaltyVisitReceipt",JSONArray().put(entry.requestId))}
                    check(current(t))
                    if(receipt.optString("state")=="unknown"){
                        receipt=withContext(Dispatchers.IO){api.callForSession(t,"adminLoyaltyVisitAbandon",JSONArray().put(entry.requestId))}
                        check(current(t))
                    }
                    val message=when(receipt.optString("state")){
                        "committed"->{
                            val r=receipt.getJSONObject("receipt")
                            require(r.optString("requestId")==entry.requestId&&r.optString("cardId").isNotBlank()&&
                                r.optString("createdAt").let{it.isNotBlank()&&it!="null"}&&r.optInt("visitCount",-1)>0)
                            "Đã đối chiếu: giao dịch trước ghi "+r.getInt("visitCount")+" lượt. Không cộng lại."
                        }
                        "rejected"->"Đã đóng giao dịch trước chưa ghi điểm. Tải lại thẻ trước khi ghi mới."
                        else->error("Chưa xác định được giao dịch. Không ghi thêm lượt.")
                    }
                    withContext(Dispatchers.IO){check(HNNativeSession.isCurrent(t));R93VisitJournal.finish(entry)}
                    if(current(t)){count=1;bookingChoices=emptyList();confirmDuplicate=null;memberRefresh++;toast(message)}
                }catch(e:kotlinx.coroutines.CancellationException){throw e}
                catch(e:ApiClient.AuthException){openLogin()}
                catch(e:Exception){feedback=e.message?:"Chưa đối chiếu được giao dịch."}
                finally{R93VisitJournal.end(pending);visitRecovery=R93VisitJournal.requiresRecovery();busy=false}
            }
        }

        fun addVisit(reward: Boolean, additionalBookingID: String? = null, selectedBookingID: String? = null, expectedBookingVersion:Int?=null) {
            val currentCard=card?:return
            if(busy||actionLoading||!authenticated||!fresh||visitRecovery||currentCard.optString("lockStatus")=="locked")return
            val issuance=currentCard.optString("createdAt","")
            val id=currentCard.optString("cardId")
            val before=currentCard.optInt("totalVisits",-1)
            val requested=count
            val bookingID=additionalBookingID?:selectedBookingID
            if(issuance.isBlank()||issuance=="null"||id.isBlank()||before<0||requested !in 1..visitLimit||
                (bookingID!=null&&(bookingID.isBlank()||(expectedBookingVersion?:-1)<0))){
                feedback="Hãy tải lại thẻ và phiên bản lịch trước khi tích điểm.";return
            }
            busy=true;fresh=false;feedback=""
            scope.launch{
                var pending:R93VisitJournal.Pending?=null
                try{
                    val t=withContext(Dispatchers.IO){
                        val ticket=HNNativeSession.current()
                        api.verifiedSessionScope()
                        check(HNNativeSession.isCurrent(ticket));ticket
                    }
                    val entry=withContext(Dispatchers.IO){
                        val lookup=api.callForSession(t,"adminLoyaltyFind",JSONArray().put(phone)).getJSONArray("_value")
                        val verified=if(lookup.length()==1)lookup.getJSONObject(0)else error("Thẻ đã thay đổi.")
                        require(verified.optString("cardId")==id&&verified.optString("createdAt")==issuance&&
                            verified.optInt("totalVisits",-1)==before&&verified.optString("lockStatus")!="locked"){
                            "Thẻ đã thay đổi. Tải lại trước khi ghi lượt."
                        }
                        R93VisitJournal.begin(t)
                    }
                    pending=entry;visitRecovery=true
                    val args=JSONArray().put(id).put(reward).put(requested).put(additionalBookingID!=null)
                        .put(bookingID?:"").put(before).put(issuance).put(expectedBookingVersion?:JSONObject.NULL).put(entry.requestId)
                    if(Regex("HNP[A-F0-9]{32}").matches(phone))args.put(phone)
                    val result=withContext(Dispatchers.IO){api.callForSession(t,"adminLoyaltyAddVisit",args)}
                    check(current(t))
                    if(result.optBoolean("bookingSelectionRequired")||result.optBoolean("confirmationRequired")){
                        val status=withContext(Dispatchers.IO){api.callForSession(t,"adminLoyaltyVisitReceipt",JSONArray().put(entry.requestId))}
                        check(current(t)&&status.optString("state")=="rejected"&&result.optInt("visitCount",-1)==requested)
                        withContext(Dispatchers.IO){check(HNNativeSession.isCurrent(t));R93VisitJournal.finish(entry)}
                        if(result.optBoolean("bookingSelectionRequired")){
                            val choices=R93ReportReader.rows(result.getJSONArray("choices"))
                            require(choices.isNotEmpty()&&choices.all{it.optString("id").isNotBlank()&&it.optInt("version",-1)>=0})
                            bookingChoices=choices
                        }else{
                            require(result.optString("bookingId").isNotBlank()&&result.optInt("version",-1)>=0)
                            confirmDuplicate=result
                        }
                        fresh=true
                    }else{
                        check(result.optString("requestId")==entry.requestId&&result.optString("cardId")==id&&
                            result.optString("createdAt")==issuance&&result.optInt("visitCount",-1)==requested&&
                            result.optInt("transactionTotalVisits",result.optInt("totalVisits",-1))==before+requested){
                            "Chưa xác nhận được biên nhận. Đối chiếu trước khi ghi thêm."
                        }
                        val updated=withContext(Dispatchers.IO){
                            val rows=api.callForSession(t,"adminLoyaltyFind",JSONArray().put(phone)).getJSONArray("_value")
                            require(rows.length()==1)
                            rows.getJSONObject(0)
                        }
                        check(current(t)&&updated.optString("cardId")==id&&updated.optString("createdAt")==issuance&&updated.optInt("totalVisits",-1)>=before+requested)
                        withContext(Dispatchers.IO){check(HNNativeSession.isCurrent(t));R93VisitJournal.finish(entry)}
                        if(current(t)){card=updated;count=1;memberRefresh++;reloadDay();toast("Đã cộng $requested lượt. Tiến độ hiện tại "+updated.optInt("cycleVisits")+"/6.")}
                    }
                }catch(e:kotlinx.coroutines.CancellationException){throw e}
                catch(e:ApiClient.AuthException){openLogin()}
                catch(e:Exception){fresh=false;feedback=(e.message?:"Chưa xác nhận được thao tác.")+" Tải lại hoặc đối chiếu trước khi ghi thêm."}
                finally{R93VisitJournal.end(pending);visitRecovery=R93VisitJournal.requiresRecovery();busy=false}
            }
        }

        fun previewUndo(){
            val b=card?.let{runCatching{R93UndoReader.balance(it)}.getOrNull()}?:return
            if(busy||actionLoading||!authenticated||!deviceUnlocked||!fresh||visitRecovery||!R93LoyaltyUndoPolicy.eligible(b,staffAccount))return
            val staff=staffAccount
            busy=true;feedback="";undoPreview=null;undoTicket=null;undoCheckedAt=-1L
            scope.launch{
                try{
                    val started=android.os.SystemClock.elapsedRealtime()
                    val pair=withContext(Dispatchers.IO){
                        val t=HNNativeSession.current()
                        val identity=api.verifiedSessionScope()
                        check(HNNativeSession.isCurrent(t)&&identity.startsWith(if(staff) "staff\n" else "owner\n"))
                        check(!R93VisitJournal.requiresRecovery()){"Đối chiếu giao dịch tích điểm trước khi hoàn tác."}
                        val rows=api.callForSession(t,"adminLoyaltyFind",JSONArray().put(phone)).getJSONArray("_value")
                        require(rows.length()==1&&R93UndoReader.balance(rows.getJSONObject(0))==b){"Thẻ đã thay đổi. Tải lại trước khi hoàn tác."}
                        val action=if(b.cycle==0)"adminLoyaltyRewardUndoPreview" else "adminLoyaltyUndoPreview"
                        val result=R93UndoReader.preview(api.callForSession(t,action,JSONArray().put(b.cardId).put(b.issued).put(b.total)))
                        require(R93LoyaltyUndoPolicy.matches(b,result,staff))
                        check(HNNativeSession.isCurrent(t)&&api.verifiedSessionScope()==identity)
                        t to result
                    }
                    if(current(pair.first)&&deviceUnlocked&&lifecycle.currentState.isAtLeast(androidx.lifecycle.Lifecycle.State.RESUMED)&&
                        android.os.SystemClock.elapsedRealtime()-started in 0L..120_000L){
                        undoTicket=pair.first;undoPreview=b to pair.second;undoCheckedAt=started
                    }
                }catch(e:kotlinx.coroutines.CancellationException){throw e}
                catch(e:ApiClient.AuthException){openLogin()}
                catch(_:Exception){fresh=false;feedback="Chưa xác minh được lượt gần nhất. Tải lại thẻ trước khi hoàn tác."}
                finally{busy=false}
            }
        }
        fun undoVisit(amount:Int,reason:String,noDiscount:Boolean){
            val pair=undoPreview?:return
            val t=undoTicket?:return
            val (b,preview)=pair
            val staff=staffAccount
            val valid=R93LoyaltyUndoPolicy.canUndo(b,preview,staff,amount,reason,noDiscount)
            if(!valid||!current(t)||!fresh||busy||actionLoading||visitRecovery||!deviceUnlocked||
                !lifecycle.currentState.isAtLeast(androidx.lifecycle.Lifecycle.State.RESUMED)||
                android.os.SystemClock.elapsedRealtime()-undoCheckedAt !in 0L..120_000L){
                undoPreview=null;undoTicket=null;fresh=false;feedback="Xem trước đã hết hạn. Tải lại thẻ.";return
            }
            undoPreview=null;undoTicket=null;undoCheckedAt=-1L;busy=true;fresh=false;feedback=""
            scope.launch{
                try{
                    val updated=withContext(Dispatchers.IO){
                        val identity=api.verifiedSessionScope()
                        check(HNNativeSession.isCurrent(t)&&identity.startsWith(if(staff) "staff\n" else "owner\n"))
                        check(!R93VisitJournal.requiresRecovery())
                        val rows=api.callForSession(t,"adminLoyaltyFind",JSONArray().put(b.cardId)).getJSONArray("_value")
                        require(rows.length()==1&&R93UndoReader.balance(rows.getJSONObject(0))==b)
                        check(HNNativeSession.isCurrent(t)&&api.verifiedSessionScope()==identity)
                        val args=JSONArray().put(b.cardId).put(b.issued).put(b.total).put(preview.token).put(amount).put(reason.trim())
                        if(preview.correction)args.put(true)
                        val action=if(preview.correction)"adminLoyaltyRewardUndoVisit" else "adminLoyaltyUndoVisit"
                        val result=R93UndoReader.receipt(api.callForSession(t,action,args))
                        require(R93LoyaltyUndoPolicy.receipt(b,preview,result,amount))
                        val after=api.callForSession(t,"adminLoyaltyFind",JSONArray().put(b.cardId)).getJSONArray("_value")
                        require(after.length()==1)
                        val row=after.getJSONObject(0);val actual=R93UndoReader.balance(row)
                        require(actual.cardId==b.cardId&&actual.issued==b.issued)
                        check(HNNativeSession.isCurrent(t)&&api.verifiedSessionScope()==identity)
                        row
                    }
                    if(current(t)){card=updated;memberRefresh++;reloadDay();toast("Đã hoàn tác $amount lượt · Đã lưu lịch sử.")}
                }catch(e:kotlinx.coroutines.CancellationException){throw e}
                catch(e:ApiClient.AuthException){openLogin()}
                catch(_:Exception){feedback="Chưa xác nhận được kết quả. Tải lại và đối chiếu lịch sử thẻ, không tự hoàn tác lần nữa."}
                finally{busy=false}
            }
        }

        fun needsReward(c: JSONObject): Boolean {
            val old = c.optInt("cycleVisits")
            return (old + count) / 6 > old / 6
        }

        LazyColumn(contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)) {
            if(busy) item { LinearProgressIndicator(Modifier.fillMaxWidth(), color=p.accent) }
            if(feedback.isNotBlank()) item { Text(feedback,fontSize=12.sp,
                color=if(feedback.startsWith("Đã")) p.accent else MaterialTheme.colorScheme.error) }
            if(visitRecovery) item { VIPPanel(p){
                Text("Cần đối chiếu giao dịch tích điểm",fontWeight=FontWeight.Bold,color=p.ink)
                Text("Không ghi thêm lượt khi chưa xác nhận giao dịch trước.",fontSize=12.sp,color=p.secondary)
                Button(onClick={recoverVisit()},enabled=!busy&&!actionLoading,modifier=Modifier.fillMaxWidth()){Text("Đối chiếu giao dịch")}
            }}
            if(!fresh&&!busy&&!visitRecovery) item {
                OutlinedButton(onClick={memberRefresh++},modifier=Modifier.fillMaxWidth()){Text("Tải lại thẻ")}
            }
            if(card==null)retainedPreview?.let{preview->
                item {
                    Text("Bản xác nhận trước · chỉ xem. Tải lại trước khi thao tác.",color=p.secondary,fontSize=12.sp)
                    VIPMemberCard(p,preview)
                }
            }
            card?.let { c ->
                item { VIPMemberCard(p, c) }
                item {
                    OutlinedButton(onClick={memberPaperScan=null;showPaperManagement=true},enabled=fresh&&!busy&&!actionLoading&&!visitRecovery&&
                        R93PaperPolicy.validIdentity(c.optString("cardId"))&&R93PaperPolicy.validIdentity(c.optString("createdAt")),modifier=Modifier.fillMaxWidth()){
                        Icon(Icons.Default.CreditCard,null);Spacer(Modifier.width(6.dp));Text("Quản lý thẻ giấy")
                    }
                }
                if (memberReviewMessages(c).isNotEmpty()) item {
                    VIPPanel(p) {
                        Text("Cần kiểm tra thông tin thẻ", fontWeight = FontWeight.SemiBold, color = p.ink)
                        memberReviewMessages(c).forEach { Text(it, fontSize = 12.sp, color = MaterialTheme.colorScheme.error) }
                        Text("Chỉ là cảnh báo. Xác minh với khách; không tự gộp hoặc xóa thẻ.", fontSize = 12.sp, color = p.secondary)
                    }
                }
                item {
                    VIPPanel(p) {
                        Text("Ghi nhận hoàn thành",fontWeight=FontWeight.SemiBold,color=p.ink)
                        Spacer(Modifier.height(8.dp))
                        Row(verticalAlignment=Alignment.CenterVertically) {
                            Text("Số lượt: " + count,color=p.ink,modifier=Modifier.weight(1f))
                            IconButton(onClick={ count=(count-1).coerceAtLeast(1) },enabled=count>1&&!busy){
                                Icon(Icons.Default.RemoveCircleOutline,null,tint=p.accent)
                            }
                            IconButton(onClick={ count=(count+1).coerceAtMost(visitLimit) },enabled=count<visitLimit&&!busy){
                                Icon(Icons.Default.AddCircleOutline,null,tint=p.accent)
                            }
                        }
                        Text("Thao tác này có thể đánh dấu lịch hôm nay hoàn thành theo quy tắc hiện có của website.",
                            fontSize=12.sp,color=p.secondary)
                        if(needsReward(c)) Text("Lượt thứ 6: cần xác nhận đã giảm 10 €.",
                            fontSize=12.sp,color=p.accent)
                        Spacer(Modifier.height(12.dp))
                        Button(
                            onClick={ if(needsReward(c))confirmReward=true else confirmVisit=true },
                            modifier=Modifier.fillMaxWidth(), enabled=!busy&&!actionLoading&&fresh&&!visitRecovery&&c.optString("lockStatus")!="locked"
                        ){Text("Tích điểm +" + count)}
                        val undoBalance=runCatching{R93UndoReader.balance(c)}.getOrNull()
                        OutlinedButton(onClick={previewUndo()},enabled=fresh&&!busy&&!actionLoading&&!visitRecovery&&undoBalance?.let{R93LoyaltyUndoPolicy.eligible(it,staffAccount)}==true,modifier=Modifier.fillMaxWidth()){
                            Text(if(undoBalance?.cycle==0&&!staffAccount)"Sửa lượt thứ 6 ghi nhầm" else "Hoàn tác lượt tích nhầm")
                        }
                    }
                }
                if (!staffAccount) item {
                    VIPPanel(p) {
                        Text("Hạng thành viên · website",fontWeight=FontWeight.SemiBold,color=p.ink)
                        Spacer(Modifier.height(10.dp))
                        LabelLine(p,"Hạng tự động",tierTitle(when(c.optInt("totalVisits")){
                            in 0..4 -> "standard"
                            in 5..14 -> "silver"
                            in 15..29 -> "gold"
                            else -> "vip"
                        }))
                        Text("Điều chỉnh hạng",fontSize=12.sp,color=p.secondary)
                        Row(Modifier.horizontalScroll(rememberScrollState()),
                            horizontalArrangement=Arrangement.spacedBy(6.dp)) {
                            listOf("auto","standard","silver","gold","vip").forEach { tier ->
                                val selected=if(tier=="auto") c.optString("vipTier") !in listOf("standard","silver","gold","vip")
                                    else c.optString("vipTier")==tier
                                FilterChip(selected=selected,onClick={
                                    if(fresh && !busy && !actionLoading && c.optString("createdAt","").let { it.isNotBlank() && it!="null" }) mutateMember("adminLoyaltySetVipTier",
                                        JSONArray().put(c.optString("cardId")).put(tier)
                                            .put(c.optString("vipTier").takeIf { it in listOf("standard","silver","gold","vip") } ?: "auto")
                                            .put(c.optString("createdAt")),
                                        "Đã cập nhật hạng thành viên.", session)
                                },label={Text(if(tier=="auto")"Tự động" else tierTitle(tier))})
                            }
                        }
                        Text("Ngưỡng đề xuất: 0–4 Thường · 5–14 Trung bình · 15–29 Cao · 30+ VIP.",
                            fontSize=11.sp,color=p.secondary)
                    }
                }
                item {
                    VIPPanel(p) {
                        Text("Lịch sử thẻ",fontWeight=FontWeight.SemiBold,color=p.ink)
                        Spacer(Modifier.height(9.dp))
                        LabelLine(p,"Tổng lượt",c.optInt("totalVisits").toString())
                        LabelLine(p,"Đã dùng ưu đãi",c.optInt("rewardsRedeemed").toString())
                        noShowCount?.let { LabelLine(p,"Số lần không đến",it.toString()) }
                        LabelLine(p,"Trạng thái",if(c.optString("lockStatus")=="locked")"Đã khóa" else "Hoạt động")
                        c.optString("lockReason").takeIf(String::isNotBlank)?.let {
                            Text("Lý do: " + it,color=MaterialTheme.colorScheme.error,fontSize=12.sp)
                        }
                    }
                }
                if (!staffAccount) item {
                    VIPPanel(p) {
                        Text("Quản lý thẻ",fontWeight=FontWeight.SemiBold,color=p.ink)
                        Spacer(Modifier.height(8.dp))
                        if(c.optString("lockStatus")!="locked")
                            OutlinedTextField(lockReason,{lockReason=it},label={Text("Lý do khóa thẻ")},
                                modifier=Modifier.fillMaxWidth(),maxLines=3)
                        OutlinedButton(onClick={confirmLock=true},modifier=Modifier.fillMaxWidth(),
                            enabled=fresh&&!busy&&!actionLoading&&(c.optString("lockStatus")=="locked"||lockReason.trim().isNotEmpty())) {
                            Text(if(c.optString("lockStatus")=="locked")"Mở khóa thẻ" else "Khóa thẻ")
                        }
                        TextButton(onClick={
                            deleteReason = ""
                            confirmDelete = JSONObject(c.toString())
                        },modifier=Modifier.fillMaxWidth(),
                            enabled=fresh && !busy && !actionLoading && c.has("totalVisits") &&
                                c.optString("createdAt", "").let { it.isNotBlank() && it != "null" }) {
                            Text("Hủy thẻ",color=MaterialTheme.colorScheme.error)
                        }
                    }
                }
                item { OutlinedButton(onClick={memberRefresh++},modifier=Modifier.fillMaxWidth()) {
                    Icon(Icons.Default.Refresh,null); Spacer(Modifier.width(6.dp)); Text("Tải lại thông tin thẻ")
                } }
            }
        }

        if(showPaperManagement)card?.let{c->
            R93PaperManagement(api,p,r93Session,lifecycle,c.optString("cardId"),c.optString("createdAt"),c.optString("name"),staffAccount,
                memberPaperScan?.takeIf{it.first==phone}?.second,::memberIdentifier,
                {memberPaperScan=null;startQr("member-paper")},{memberPaperScan=null;startQrPhoto("member-paper")},
                {memberPaperScan=null},{memberRefresh++;loadMembers()},{showPaperManagement=false;memberPaperScan=null},::openLogin)
        }
        undoPreview?.let{(balance,preview)->
            R93UndoDialog(p,balance,preview,card?.optString("name").orEmpty(),staffAccount,
                {undoPreview=null;undoTicket=null;undoCheckedAt=-1L},::undoVisit)
        }
        if(confirmVisit)AlertDialog(onDismissRequest={confirmVisit=false},title={Text("Xác nhận ghi lượt")},
            text={Text("Ghi $count lượt cho "+(card?.optString("name")?.ifBlank{"khách"}?:"khách")+" sau khi đã hoàn thành dịch vụ và thanh toán?")},
            confirmButton={TextButton(onClick={confirmVisit=false;addVisit(false)},enabled=fresh&&!busy&&!visitRecovery){Text("Đã hoàn thành và thanh toán · Ghi lượt")}},
            dismissButton={TextButton(onClick={confirmVisit=false}){Text("Bỏ qua")}})
        if(confirmReward) AlertDialog(onDismissRequest={confirmReward=false},
            title={Text("Ưu đãi 10 €")},
            text={Text("Bạn đã thực sự áp dụng giảm giá cho khách chưa?")},
            confirmButton={TextButton(onClick={confirmReward=false;addVisit(true)}){Text("Đã giảm 10 € · Ghi điểm")}},
            dismissButton={TextButton(onClick={confirmReward=false}){Text("Chưa giảm · Để sau")}})
        if(confirmDuplicate!=null) AlertDialog(onDismissRequest={confirmDuplicate=null},
            title={Text("Ghi thêm lượt?")},
            text={Text("Lịch này đã hoàn thành. Có chắc ghi thêm " + count + " lượt?")},
            confirmButton={TextButton(onClick={
                val id=confirmDuplicate?.optString("bookingId")
                val version=confirmDuplicate?.optInt("version",-1)
                confirmDuplicate=null
                if(!id.isNullOrBlank()) addVisit(card?.let(::needsReward)==true, additionalBookingID=id,expectedBookingVersion=version)
                else feedback="Máy chủ không trả mã lịch hợp lệ."
            }){Text("Ghi thêm lượt")}},
            dismissButton={TextButton(onClick={confirmDuplicate=null}){Text("Không ghi thêm")}})
        if(bookingChoices.isNotEmpty()) AlertDialog(onDismissRequest={bookingChoices=emptyList()},
            title={Text("Chọn lịch để ghi điểm")},
            text={Column { bookingChoices.forEach { choice ->
                TextButton(onClick={
                    val id=choice.optString("id")
                    bookingChoices=emptyList()
                    addVisit(card?.let(::needsReward)==true,selectedBookingID=id,expectedBookingVersion=choice.optInt("version",-1))
                }){Text(choice.optString("date")+" · "+choice.optString("time")+" · "+choice.optString("name"))}
            } }},
            confirmButton={TextButton(onClick={bookingChoices=emptyList()}){Text("Hủy")}})
        if(confirmLock) AlertDialog(onDismissRequest={confirmLock=false},
            title={Text(if(card?.optString("lockStatus")=="locked")"Mở khóa thẻ?" else "Khóa thẻ?")},
            text={Text("Thay đổi trạng thái thẻ sẽ được đồng bộ với website.")},
            confirmButton={TextButton(onClick={
                confirmLock=false
                val snapshot=card
                val issuance=snapshot?.optString("createdAt","").orEmpty()
                if (!fresh || busy || actionLoading || snapshot == null || issuance.isBlank() || issuance == "null") {
                    feedback="Hãy tải lại thẻ trước khi đổi trạng thái."
                } else {
                    val status=snapshot.optString("lockStatus","active").ifBlank { "active" }
                    val isLocked=status=="locked"
                    mutateMember("adminLoyaltySetLock",
                        JSONArray().put(snapshot.optString("cardId")).put(!isLocked)
                            .put(if(isLocked)"" else lockReason.trim()).put(issuance).put(status),
                        if(isLocked)"Đã mở khóa thẻ." else "Đã khóa thẻ.", session)
                }
            }){Text("Xác nhận")}},
            dismissButton={TextButton(onClick={confirmLock=false}){Text("Không")}})
        confirmDelete?.let { snapshot ->
            val cardId = snapshot.optString("cardId", "")
            val issuance = snapshot.optString("createdAt", "")
            val total = snapshot.optInt("totalVisits", -1)
            val reason = deleteReason.trim()
            val valid = cardId.isNotBlank() && issuance.isNotBlank() && issuance != "null" &&
                total >= 0 && reason.isNotEmpty() && reason.length <= 500
            AlertDialog(onDismissRequest={confirmDelete=null; deleteReason=""}, 
                title={Text("Hủy thẻ vĩnh viễn?")},
                text={Column {
                    Text("Hủy thẻ của " + snapshot.optString("name", "khách") +
                        " sẽ xóa tiến độ tích điểm. Lịch hẹn và lịch sử không đến vẫn được giữ.")
                    Spacer(Modifier.height(8.dp))
                    OutlinedTextField(deleteReason, { if(it.length <= 500) deleteReason=it },
                        label={Text("Lý do hủy thẻ (bắt buộc)")},
                        modifier=Modifier.fillMaxWidth(), maxLines=4)
                }},
                confirmButton={TextButton(enabled=valid && fresh && !busy && !actionLoading,onClick={
                    val payload = JSONObject().put("cardId", cardId).put("createdAt", issuance)
                        .put("totalVisits", total).put("reason", reason)
                    confirmDelete=null
                    deleteReason=""
                    mutateMember("adminLoyaltyDeleteCard", JSONArray().put(cardId).put(payload),
                        "Đã hủy thẻ.", session, true)
                }){Text("Hủy thẻ vĩnh viễn",color=MaterialTheme.colorScheme.error)}},
                dismissButton={TextButton(onClick={confirmDelete=null; deleteReason=""}){Text("Không")}})
        }
    }

    private data class ServiceVisitSummary(
        val total: Int, val viaBooking: Int, val direct: Int, val points: Int,
        val repeatCustomers: Int, val knownPeople: Int?, val unknownPeopleVisits: Int?,
        val from: String, val to: String, val items: List<JSONObject>,
        val repeatPhones: Set<String>, val newCards: List<JSONObject>?,
        val services: List<JSONObject>?, val hourly: List<JSONObject>?,
        val reconciliationCandidates: List<JSONObject>, val recoveredCount: Int
    )

    private fun reportJsonRows(array: JSONArray?): List<JSONObject>? =
        array?.let { values -> (0 until values.length()).map { values.getJSONObject(it) } }

    // Keep booking-only statistics distinct from the authoritative service-visit ledger.
    // Never substitute zero walk-ins or points when the ledger cannot be loaded.
    private fun loadServiceVisitSummary(from: String, to: String, bookings: List<JSONObject>, suppliedReport: JSONObject? = null): ServiceVisitSummary {
        val report = suppliedReport ?: api.call("adminBusinessReport", JSONArray().put(from).put(to))
        val totals = report.getJSONObject("totals")
        val visits = report.getJSONObject("serviceVisits")
        val items = visits.getJSONArray("items")
        val total = visits.getInt("total")
        val via = visits.getInt("bookingCount")
        val direct = visits.getInt("outsideCount")
        val suppliedPoints = if (visits.isNull("points")) null else visits.getInt("points")
        val bookingIds = bookings.filter { it.completed() && !it.cancelled() && !it.noShow() }
            .map { "booking:" + it.optString("id") }.toSet()
        val visitIds = HashSet<String>()
        val bookedVisitIds = HashSet<String>()
        var countedPoints = 0L
        for (i in 0 until items.length()) {
            val item = items.getJSONObject(i)
            val id = item.getString("id")
            val date = item.getString("date")
            require(id.isNotBlank() && visitIds.add(id) && date >= from && date <= to) {
                "Dữ liệu lượt phục vụ không hợp lệ. Hãy tải lại."
            }
            when (item.getString("source")) {
                "booking" -> bookedVisitIds.add(id)
                "walkin", "recovered" -> Unit
                else -> throw IllegalStateException("Nguồn lượt phục vụ chưa được hỗ trợ.")
            }
            countedPoints += item.getInt("points").toLong()
        }
        val points = suppliedPoints ?: countedPoints.toInt().also { require(it.toLong() == countedPoints) }
        require(report.getString("from") == from && report.getString("to") == to &&
            visits.getString("from") == from && visits.getString("to") == to &&
            totals.getInt("bookings") == bookings.size &&
            totals.getInt("completed") == via && total == items.length() &&
            via == bookedVisitIds.size && direct >= 0 && total == via + direct &&
            bookedVisitIds == bookingIds && countedPoints == points.toLong()) {
            "Dữ liệu báo cáo đang thay đổi. Hãy tải lại."
        }
        val repeatPhones = visits.getJSONArray("repeatPhones")
        val repeat = (0 until repeatPhones.length()).map { repeatPhones.getString(it) }.toSet()
        return ServiceVisitSummary(total, via, direct, points, repeat.size,
            if (visits.isNull("knownPeople")) null else visits.optInt("knownPeople"),
            if (visits.isNull("unknownPeopleVisits")) null else visits.optInt("unknownPeopleVisits"),
            from, to, requireNotNull(reportJsonRows(items)), repeat,
            reportJsonRows(report.optJSONObject("membership")?.optJSONArray("newCards")),
            reportJsonRows(report.optJSONArray("services")), reportJsonRows(report.optJSONArray("hourly")),
            reportJsonRows(visits.optJSONArray("reconciliationCandidates")).orEmpty(),
            visits.optInt("recoveredCount", 0))
    }

    private fun loadReport(range: Pair<LocalDate, LocalDate>,force:Boolean=true) {
        if(!authenticated||staffAccount||!deviceUnlocked)return
        if(!force&&reportBusy&&reportRange==range)return
        val generation=++reportGeneration
        if(range!=reportRange){
            reportRows=emptyList();reportVisits=null;r93FullReport=null;reportSelected=null
            invalidateReportAuthority()
        }
        reportRange=range
        reportBusy=true
        reportVisitError=""
        val session=r93Session
        val epoch=calendarConnectionEpoch
        val network=validatedCalendarNetwork()
        val ticket=runCatching{HNNativeSession.current()}.getOrElse{reportBusy=false;openLogin();return}
        if(network==null){
            invalidateReportAuthority();reportError="Ngoại tuyến · chỉ xem báo cáo đã xác nhận.";reportBusy=false
            return
        }
        val (start,end)=range
        lifecycleScope.launch(Dispatchers.IO){
            try{
                check(HNNativeSession.isCurrent(ticket)&&api.verifyOwnerSession()=="owner"&&HNNativeSession.isCurrent(ticket))
                val bundle=r93ReportReader.read(R93ParityPolicy.Range(start,end),force=force)
                val data=bundle.bookings
                val summary=loadServiceVisitSummary(start.format(dayFmt),end.format(dayFmt),data,bundle.report)
                withContext(Dispatchers.Main){
                    if(generation!=reportGeneration||!authenticated||staffAccount||reportRange!=range||
                        session!=r93Session||epoch!=calendarConnectionEpoch||network!=validatedCalendarNetwork()||
                        !HNNativeSession.isCurrent(ticket))return@withContext
                    // Preserve identical values; an unchanged background read must not replace the UI tree.
                    if(r93FullReport?.version!=bundle.version||reportVisits==null||r93FullReport?.range!=bundle.range){
                        reportRows=data;reportVisits=summary;r93FullReport=bundle
                    }
                    reportError=""
                    reportConfirmedTicket=ticket;reportConfirmedEpoch=epoch;reportConfirmedAt=android.os.SystemClock.elapsedRealtime()
                    reportConfirmed=reportCurrent()
                }
            }catch(e:kotlinx.coroutines.CancellationException){throw e}
            catch(_:ApiClient.AuthException){
                withContext(Dispatchers.Main){if(generation==reportGeneration&&session==r93Session)openLogin()}
            }catch(e:Exception){
                withContext(Dispatchers.Main){
                    if(generation==reportGeneration&&session==r93Session){
                        invalidateReportAuthority()
                        if(!R96ReadFreshness.retainTransportFailure(HNNativeSession.isCurrent(ticket),e is java.io.IOException)){
                            reportRows=emptyList();reportVisits=null;r93FullReport=null;reportSelected=null
                        }
                        reportError="Chưa xác minh được báo cáo. Hãy đồng bộ lại."
                    }
                }
            }finally{withContext(Dispatchers.Main){if(generation==reportGeneration)reportBusy=false}}
        }
    }

    private fun exportReport128(summary: ServiceVisitSummary, bookings: List<JSONObject>) {
        if (!reportCurrent() || reportBusy || pendingReportExport != null) return
        val ticket=reportConfirmedTicket?:return
        val entry=r93FullReport?:return
        if(summary!==reportVisits||entry.range.from.toString()!=summary.from||entry.range.to.toString()!=summary.to)return
        val rows = mutableListOf(
            listOf("HouseNail", summary.from, summary.to),
            listOf("Tổng lượt phục vụ", "Qua đặt lịch", "Đến trực tiếp", "Tổng đặt lịch", "Khách quay lại"),
            listOf(summary.total.toString(), summary.viaBooking.toString(), summary.direct.toString(), bookings.size.toString(), summary.repeatCustomers.toString()),
            emptyList(),
            listOf("Ngày", "Giờ", "Tên khách", "Số điện thoại", "Dịch vụ", "Nguồn", "Điểm")
        )
        summary.items.forEach { v ->
            rows.add(listOf("date", "time", "name", "phone", "service", "source", "points").map { v.optString(it, "") })
        }
        rows.add(emptyList())
        rows.add(listOf("Ngày", "Giờ", "Tên khách", "Số điện thoại", "Dịch vụ", "Trạng thái"))
        bookings.forEach { b ->
            rows.add(listOf("date", "time", "name", "phone", "service").map { b.optString(it, "") } + bookingCategory(b))
        }
        rows.add(emptyList())
        rows.add(listOf("Ngày", "Giờ", "Tên thẻ", "Số điện thoại"))
        summary.newCards?.forEach { card -> rows.add(listOf("date", "time", "name", "phone").map { card.optString(it, "") }) }
        rows.add(emptyList())
        rows.add(listOf("Ngày", "Lịch đặt", "Qua lịch", "Trực tiếp", "Phục vụ", "Không đến"))
        val bookingDays = bookings.groupBy { it.optString("date") }
        val visitDays = summary.items.groupBy { it.optString("date") }
        (bookingDays.keys + visitDays.keys).sortedDescending().forEach { day ->
            val booked = bookingDays[day].orEmpty()
            val served = visitDays[day].orEmpty()
            val via = served.count { it.optString("source") == "booking" }
            rows.add(listOf(day, booked.size.toString(), via.toString(), (served.size - via).toString(),
                served.size.toString(), booked.count { it.noShow() && !it.cancelled() }.toString()))
        }
        val csv="\uFEFF"+rows.joinToString("\r\n"){row->row.joinToString(","){Manager128Policy.csvCell(it)}}
        pendingReportExport=PendingReportExport(csv,entry.range,entry.version,ticket,r93Session)
        try {
            startActivityForResult(Intent(Intent.ACTION_CREATE_DOCUMENT).apply {
                addCategory(Intent.CATEGORY_OPENABLE)
                type = "text/csv"
                putExtra(Intent.EXTRA_TITLE, "HouseNail_BaoCao_${summary.from}_${summary.to}.csv")
            }, 4104)
        } catch (_: Exception) {
            pendingReportExport = null
            toast("Không mở được trình lưu báo cáo.")
        }
    }

    private fun loadInsights() {
        val generation = ++insightGeneration
        insightBusy = true
        insightError = ""
        insightVisits = null
        insightVisitError = ""
        val end = LocalDate.now(zone)
        val start = end.minusDays(89) // Both dates are inclusive: exactly 90 calendar days.
        lifecycleScope.launch(Dispatchers.IO) {
            try {
                val arr = api.callArray("adminList",JSONArray().put(start.format(dayFmt)).put(end.format(dayFmt)))
                val data = (0 until arr.length()).mapNotNull { arr.optJSONObject(it) }
                withContext(Dispatchers.Main) { if (generation == insightGeneration && authenticated) insightRows = data }
                val served = runCatching { loadServiceVisitSummary(start.format(dayFmt), end.format(dayFmt), data) }
                withContext(Dispatchers.Main) {
                    if (generation == insightGeneration && authenticated) {
                        insightVisits = served.getOrNull()
                        insightVisitError = if (served.isFailure) "Chưa đồng bộ được sổ lượt phục vụ. Hãy tải lại." else ""
                    }
                }
            } catch (e: Exception) {
                withContext(Dispatchers.Main) { if (generation == insightGeneration) insightError = e.message ?: "Không tải được báo cáo." }
            } finally { withContext(Dispatchers.Main) { if (generation == insightGeneration) insightBusy = false } }
        }
    }

    private fun reportFilter(name: String, rows: List<JSONObject>, insight: Boolean): List<JSONObject> {
        val uniqueRows = rows.withIndex().associate { (index, row) ->
            val id = row.optString("id")
            (if (id.isBlank()) "missing:$index" else "id:$id") to row
        }.values.toList()
        val complete = uniqueRows.filter { it.completed() && !it.cancelled() && !it.noShow() }
        val phoneGroups = complete.mapNotNull { b ->
            normalizePhone(b.optString("phone"))?.let { it to b }
        }.groupBy({it.first},{it.second})
        return when(name) {
            "Tổng lịch" -> uniqueRows
            "Hoàn thành","Lượt hoàn thành" -> complete
            "Đã hủy" -> uniqueRows.filter { it.cancelled() }
            "Không đến" -> uniqueRows.filter { it.noShow() && !it.cancelled() }
            "Chưa hoàn thành" -> uniqueRows.filter { !it.completed() && !it.cancelled() && !it.noShow() }
            "Khách duy nhất" -> phoneGroups.values.mapNotNull { it.firstOrNull() }
            "Khách quay lại" -> phoneGroups.values.filter { it.size >= 2 }.mapNotNull { group -> group.maxByOrNull { it.optString("date") + it.optString("time") } }
            "Lượt khách quay lại" -> complete.filter {
                val phone = normalizePhone(it.optString("phone"))
                phone != null && (phoneGroups[phone]?.size ?: 0) >= 2
            }
            "Khách vắng 30+ ngày" -> {
                val cutoff = LocalDate.now(zone).minusDays(30)
                phoneGroups.values.mapNotNull { group ->
                    group.maxByOrNull { it.optString("date") }
                }.filter { runCatching { LocalDate.parse(it.optString("date")) <= cutoff }.getOrDefault(false) }
            }
            else -> rows
        }
    }

    @Composable
    private fun ReportTile(p: Palette,title: String, rows: List<JSONObject>, modifier: Modifier, onClick: () -> Unit) {
        Column(modifier.clip(RoundedCornerShape(18.dp)).background(p.surface)
            .border(.8.dp,p.border,RoundedCornerShape(18.dp)).clickable(onClick=onClick)
            .padding(16.dp),verticalArrangement=Arrangement.spacedBy(8.dp)) {
            Icon(Icons.Default.Assessment,null,tint=p.accent)
            Text(rows.size.toString(),fontSize=28.sp,fontWeight=FontWeight.Bold,color=p.ink)
            Text(title,fontSize=12.sp,color=p.ink)
            Text("Xem danh sách ↗",fontSize=11.sp,color=p.secondary)
        }
    }

    @Composable
    private fun ServiceBreakdown(p: Palette, data: List<JSONObject>) {
        val services = remember(data) {
            data.groupBy{it.optString("service")}.map{it.key to it.value.size}
                .sortedByDescending{it.second}.take(8)
        }
        if(services.isEmpty()) Text("Chưa có dữ liệu",color=p.secondary)
        else {
            val max=services.maxOf{it.second}.coerceAtLeast(1)
            services.forEach{ (name,n) ->
                Column(verticalArrangement=Arrangement.spacedBy(4.dp)) {
                    Row { Text(name,fontSize=12.sp,color=p.ink,modifier=Modifier.weight(1f))
                        Text(n.toString(),fontSize=12.sp,color=p.accent) }
                    LinearProgressIndicator(progress={n.toFloat()/max},color=p.accent,modifier=Modifier.fillMaxWidth())
                    Spacer(Modifier.height(5.dp))
                }
            }
        }
    }

    @Composable
    private fun ServiceVisitPanel(p: Palette, summary: ServiceVisitSummary?, error: String, loading: Boolean) {
        VIPPanel(p) {
            SectionTitle(p, "Tổng lượt phục vụ", "Sổ lượt phục vụ đồng bộ với website")
            if (summary == null) {
                Text(if (loading) "Đang đồng bộ sổ lượt phục vụ…" else error.ifBlank { "Chưa có dữ liệu đồng bộ." },
                    color=p.secondary, fontSize=12.sp)
            } else {
                LabelLine(p, "Tổng lượt phục vụ", summary.total.toString())
                LabelLine(p, "Qua đặt lịch", summary.viaBooking.toString())
                LabelLine(p, "Đến trực tiếp", summary.direct.toString())
                LabelLine(p, "Điểm trên lượt phục vụ", summary.points.toString())
                LabelLine(p, "Khách quay lại", summary.repeatCustomers.toString())
                LabelLine(p, "Số người đã xác nhận", summary.knownPeople?.toString() ?: "—")
                LabelLine(p, "Lượt chưa rõ số người", summary.unknownPeopleVisits?.toString() ?: "—")
                Text("Lượt phục vụ, số khách và điểm tích lũy là các chỉ số khác nhau.",
                    color=p.secondary,fontSize=12.sp)
            }
        }
    }

    @Composable
    private fun Reports(p: Palette) {
        val range = Manager128Policy.range(reportPeriod, reportAnchor, reportCustom)
        LaunchedEffect(range,reportRefresh,calendarConnectionEpoch) { loadReport(range) }
        LaunchedEffect(range,r93Session,eventRevisionR102){
            lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED){
                if (eventRevisionR102 > 0L) loadReport(range,force=false)
                while(true){delay(60_000L);loadReport(range,force=false)}
            }
        }
        val categories = listOf("Tổng lịch", "Hoàn thành", "Đã hủy", "Không đến", "Chưa hoàn thành", "Khách duy nhất")
        var now by remember { mutableStateOf(java.time.LocalDateTime.now(zone)) }
        LaunchedEffect(Unit) { while (true) { now = java.time.LocalDateTime.now(zone); delay(60_000L) } }
        val summary = reportVisits
        val displayable=reportRange==range&&summary!=null
        val verified=displayable&&reportConfirmed&&reportCurrent()&&!reportBusy
        var attendanceEntry by remember(r93Session,range){mutableStateOf<R93ReportReader.Entry?>(null)}
        val pending = reportFilter("Chưa hoàn thành", reportRows, false)
        val remaining = pending.filter {
            Manager128Policy.isRemaining(it.optString("date"), it.optString("endTime"),
                java.time.YearMonth.from(reportAnchor), now)
        }.sortedBy { it.optString("date") + it.optString("time") }
        val attention = pending.filter {
            Manager128Policy.bookingEnd(it.optString("date"), it.optString("endTime"))?.let { end -> end < now } == true
        }.sortedBy { it.optString("date") + it.optString("time") }
        val metrics = remember(reportRows, remaining, attention) {
            categories.associateWith { reportFilter(it, reportRows, false) } +
                mapOf("Lịch hẹn còn lại trong tháng" to remaining, "Cần kiểm tra" to attention)
        }
        val completed = metrics["Hoàn thành"].orEmpty()
        val visits = summary?.items.orEmpty()
        val returning = visits.filter { normalizePhone(it.optString("phone")) in summary?.repeatPhones.orEmpty() }
        val returningCustomers = returning.sortedByDescending { it.optString("date") + it.optString("time") }
            .distinctBy { normalizePhone(it.optString("phone")) }
        val pointsVisits = visits.filter { it.optInt("points") > 0 }
        val identifiedPoints = pointsVisits.filter { normalizePhone(it.optString("phone")) != null }
        val visitMetrics = mapOf(
            "Tổng lượt phục vụ" to visits, "Qua đặt lịch" to visits.filter { it.optString("source") == "booking" },
            "Đến trực tiếp" to visits.filter { it.optString("source") != "booking" },
            "Khách quay lại" to returningCustomers, "Lượt khách quay lại" to returning,
            "Thẻ tạo mới" to summary?.newCards.orEmpty(), "Điểm trên lượt phục vụ" to pointsVisits,
            "Lượt có tích điểm" to pointsVisits, "Khách có tích điểm" to identifiedPoints
        )
        var search by remember(reportSelected) { mutableStateOf("") }
        var customStart by remember(range) { mutableStateOf(range.first) }
        var customEnd by remember(range) { mutableStateOf(range.second) }
        var reconcile by remember { mutableStateOf<Pair<String, String>?>(null) }
        var reconcileLabel by remember { mutableStateOf("") }
        var reconcileBusy by remember { mutableStateOf(false) }
        var reconcileError by remember { mutableStateOf("") }
        val scope = rememberCoroutineScope()
        fun chooseDate(date: LocalDate, change: (LocalDate) -> Unit) {
            DatePickerDialog(this@MainActivity, { _, y, m, d -> change(LocalDate.of(y, m + 1, d)) },
                date.year, date.monthValue - 1, date.dayOfMonth).show()
        }
        fun matches(row: JSONObject): Boolean = search.isBlank() ||
            listOf("name", "phone", "service", "date").any { row.optString(it).contains(search.trim(), ignoreCase = true) }
        fun move(offset: Long) {
            reportAnchor = when (reportPeriod) {
                "Ngày" -> reportAnchor.plusDays(offset)
                "Tuần" -> reportAnchor.plusWeeks(offset)
                "Năm" -> reportAnchor.plusYears(offset)
                else -> reportAnchor.plusMonths(offset)
            }
        }
        reconcile?.let { choice ->
            AlertDialog(onDismissRequest = { reconcile = null }, title = { Text("Xác nhận cùng lượt phục vụ") },
                text = { Text("$reconcileLabel · Chỉ ghép nếu chắc chắn là cùng một lần phục vụ. Điểm trên thẻ không thay đổi.") },
                dismissButton = { TextButton(onClick = { reconcile = null }) { Text("Hủy") } },
                confirmButton = { TextButton(enabled = verified && !reconcileBusy, onClick = {
                    val ticket=reportConfirmedTicket?:return@TextButton
                    if(!reportCurrent()||reportBusy)return@TextButton
                    invalidateReportAuthority()
                    reconcile = null
                    reconcileBusy = true
                    reconcileError = ""
                    scope.launch {
                        try {
                            withContext(Dispatchers.IO) {
                                check(HNNativeSession.isCurrent(ticket)&&api.verifyOwnerSession()=="owner"&&HNNativeSession.isCurrent(ticket))
                                api.callForSession(ticket,"adminLinkServiceVisit", JSONArray().put(choice.first).put(choice.second))
                            }
                            reportRefresh++
                        } catch (e: kotlinx.coroutines.CancellationException) { throw e }
                        catch (_: ApiClient.AuthException) { openLogin() }
                        catch (_: Exception) { invalidateReportAuthority();reportRefresh++;reconcileError = "Chưa xác nhận được thao tác. Tải lại và kiểm tra trước khi thử lại." }
                        finally { reconcileBusy = false }
                    }
                }) { Text("Ghép lượt") } })
        }

        LazyColumn(contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            val selected = reportSelected
            if (selected != null) {
                if (!displayable) item { Text("Chưa xác minh được danh sách. Hãy quay lại và tải lại báo cáo.") }
                else {
                    val source = metrics[selected] ?: visitMetrics[selected].orEmpty()
                    val rows = source.filter(::matches).sortedBy { it.optString("date") + it.optString("time") }
                    item {
                        OutlinedTextField(search, { search = it }, label = { Text("Tên, số điện thoại, dịch vụ") },
                            singleLine = true, modifier = Modifier.fillMaxWidth())
                        Text("${rows.size} / ${source.size} bản ghi", color = p.secondary)
                        if(!verified)Text("Bản xác nhận trước · chỉ xem",fontSize=12.sp,color=p.secondary)
                    }
                    items(rows.size) { index ->
                        val entry = rows[index]
                        Text(entry.optString("date") + " · " + entry.optString("time"), fontWeight = FontWeight.SemiBold, color = p.accent)
                        if (selected in metrics) BookingCard(p, entry)
                        else VIPPanel(p) {
                            Text(displayName(entry), fontWeight = FontWeight.SemiBold)
                            Text(entry.optString("service", ""))
                            Text(when (entry.optString("source")) {
                                "booking" -> "Qua đặt lịch"
                                "new_card" -> "Thẻ tạo mới"
                                "recovered" -> "Đến trực tiếp · lượt cũ đã đối chiếu"
                                else -> "Đến trực tiếp"
                            }, color = p.secondary)
                            if (!entry.isNull("points")) Text("${entry.optInt("points")} điểm")
                            normalizePhone(entry.optString("phone"))?.let { phone ->
                                TextButton(onClick = { screen = "customer-history:" + phone; reportSelected = null }) { Text("Hồ sơ khách") }
                            }
                        }
                    }
                }
            } else {
                item {
                    VIPPanel(p) {
                        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            listOf("Ngày", "Tuần", "Tháng", "Năm", "Tùy chọn").forEach { period ->
                                FilterChip(selected = reportPeriod == period, enabled = !reconcileBusy,
                                    onClick = { if (period == "Tùy chọn") reportCustom = range; reportPeriod = period },
                                    label = { Text(period) })
                            }
                        }
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            IconButton(enabled = reportPeriod != "Tùy chọn" && !reconcileBusy, onClick = { move(-1) }) { Icon(Icons.Default.ChevronLeft, "Kỳ trước") }
                            TextButton(enabled = reportPeriod != "Tùy chọn" && !reconcileBusy,
                                onClick = { chooseDate(reportAnchor) { reportAnchor = it } }, modifier = Modifier.weight(1f)) {
                                Text(if (range.first == range.second) range.first.toString() else "${range.first} – ${range.second}", textAlign = TextAlign.Center)
                            }
                            IconButton(enabled = reportPeriod != "Tùy chọn" && !reconcileBusy, onClick = { move(1) }) { Icon(Icons.Default.ChevronRight, "Kỳ tiếp") }
                        }
                        if (reportPeriod == "Tùy chọn") {
                            OutlinedButton(onClick = { chooseDate(customStart) { customStart = it } }) { Text("Từ ngày: $customStart") }
                            OutlinedButton(onClick = { chooseDate(customEnd) { customEnd = it } }) { Text("Đến ngày: $customEnd") }
                            Button(enabled = Manager128Policy.validCustom(customStart, customEnd) && !reconcileBusy,
                                onClick = { reportCustom = customStart to customEnd }) { Text("Áp dụng") }
                            if (!Manager128Policy.validCustom(customStart, customEnd)) Text("Khoảng ngày không hợp lệ, tối đa một năm.", color = MaterialTheme.colorScheme.error)
                        }
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            TextButton(enabled = !reconcileBusy, onClick = { reportAnchor = LocalDate.now(zone); if (reportPeriod == "Tùy chọn") reportPeriod = "Ngày" }) { Text("Hôm nay") }
                            Spacer(Modifier.weight(1f))
                            TextButton(enabled = !reportBusy && !reconcileBusy, onClick = { reportRefresh++ }) { Text("Cập nhật") }
                        }
                        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            listOf("Tổng quan", "Lịch hẹn", "Thành viên", "Phân tích").forEach { title ->
                                FilterChip(selected = reportTab == title, onClick = { reportTab = title }, label = { Text(title) })
                            }
                        }
                    }
                    if (reportBusy&&!displayable) LinearProgressIndicator(Modifier.fillMaxWidth())
                    if(displayable&&!verified)Text("Bản xác nhận trước · chỉ xem",color=p.secondary,fontSize=12.sp)
                    if (reportError.isNotBlank()) Text(reportError, color = MaterialTheme.colorScheme.error)
                    if (reportVisitError.isNotBlank()) Text(reportVisitError, color = MaterialTheme.colorScheme.error)
                }
                // Platform counts are account statistics, independent of the selected period.
                // Keep the entry visible even when the booking report is still loading.
                if(reportTab=="Tổng quan" && authenticated && !staffAccount && deviceUnlocked) item {
                    R108CustomerUsageReport(r93ReportReader,p,lifecycle,r93Session,
                        calendarNetwork!=null,calendarConnectionEpoch,eventRevisionR102,::openLogin)
                }
                if (!displayable || summary == null) {
                    item { Text(if (reportBusy) "Đang tải báo cáo…" else "Chưa xác minh được số liệu. Hãy cập nhật.", color = p.secondary) }
                } else {
                    if (reportTab == "Tổng quan") {
                        item {
                            VIPPanel(p) {
                                SectionTitle(p, "Kết quả kinh doanh")
                                Text(summary.total.toString(), fontSize = 36.sp, fontWeight = FontWeight.Bold, color = p.accent)
                                TextButton(onClick = { reportSelected = "Tổng lượt phục vụ" }) { Text("Tổng lượt khách đã phục vụ · Xem chi tiết") }
                                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                    ReportTile(p, "Qua đặt lịch", visitMetrics["Qua đặt lịch"].orEmpty(), Modifier.weight(1f)) { reportSelected = "Qua đặt lịch" }
                                    ReportTile(p, "Đến trực tiếp", visitMetrics["Đến trực tiếp"].orEmpty(), Modifier.weight(1f)) { reportSelected = "Đến trực tiếp" }
                                }
                                LabelLine(p, "Số người theo lịch hoàn thành", summary.knownPeople?.toString() ?: "—")
                                LabelLine(p, "Lượt chưa rõ số người", summary.unknownPeopleVisits?.toString() ?: "—")
                                Text("Điểm tích lũy không đồng nghĩa số người.", color = p.secondary, fontSize = 12.sp)
                                r93FullReport?.report?.optJSONObject("accounting")?.let{a->
                                    LabelLine(p,"Số người đặt lịch",a.getInt("bookedPeople").toString())
                                    LabelLine(p,"Số người thực tế đã xác nhận",a.getInt("confirmedActualPeople").toString())
                                    LabelLine(p,"Lịch chưa xác nhận số người",a.getInt("unknownActualAppointments").toString())
                                    OutlinedButton(onClick={attendanceEntry=r93FullReport},enabled=verified&&!reconcileBusy,modifier=Modifier.fillMaxWidth()){Text("Xác nhận số người thực tế")}
                                }
                                r93FullReport?.report?.optJSONObject("staffAssignments")?.let{a->
                                    HorizontalDivider(color=p.border)
                                    SectionTitle(p,"Phân công nhân viên")
                                    LabelLine(p,"Có phân công",a.optInt("uniqueAssigned").toString())
                                    LabelLine(p,"Chưa phân công",a.optInt("unassigned").toString())
                                    LabelLine(p,"Lịch chung",a.optInt("shared").toString())
                                    R93ReportReader.rows(a.getJSONArray("rows")).forEach{s->
                                        Text(s.optString("name"),fontWeight=FontWeight.SemiBold,color=p.ink)
                                        Text("Được giao "+s.optInt("assigned")+" · Hoàn thành "+s.optInt("completed")+" · Còn lại "+s.optInt("remaining"),fontSize=12.sp,color=p.secondary)
                                        HorizontalDivider(color=p.border)
                                    }
                                    Text("Một lịch chung có thể được tính cho nhiều nhân viên; không phải năng suất cá nhân.",fontSize=12.sp,color=p.secondary)
                                }
                            }
                        }
                    }
                    if (reportTab in listOf("Tổng quan", "Lịch hẹn")) {
                        if (reportPeriod == "Tháng") item {
                            VIPPanel(p) {
                                SectionTitle(p, "Lịch hẹn còn lại trong tháng")
                                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                    ReportTile(p, "Còn lại", remaining, Modifier.weight(1f)) { reportSelected = "Lịch hẹn còn lại trong tháng" }
                                    ReportTile(p, "Cần kiểm tra", attention, Modifier.weight(1f)) { reportSelected = "Cần kiểm tra" }
                                }
                                Text("Hôm nay: ${remaining.count { it.optString("date") == now.toLocalDate().toString() }} · Những ngày tiếp theo: ${remaining.count { it.optString("date") > now.toLocalDate().toString() }}",
                                    fontSize = 12.sp, color = p.secondary)
                                if (remaining.isEmpty()) Text("Không còn lịch hẹn trong kỳ.", color = p.secondary)
                                remaining.take(3).forEach { booking ->
                                    HorizontalDivider(color = p.border)
                                    Text(booking.optString("date") + " · " + booking.optString("time") + "–" + booking.optString("endTime"), color = p.accent, fontWeight = FontWeight.SemiBold)
                                    UpcomingRow(p, booking)
                                }
                                TextButton(onClick = { reportSelected = "Lịch hẹn còn lại trong tháng" }) { Text("Xem tất cả ${remaining.size} lịch") }
                            }
                        }
                        item {
                            VIPPanel(p) {
                                SectionTitle(p, "Tình hình đặt lịch")
                                val total = metrics["Tổng lịch"].orEmpty().size
                                LabelLine(p, "Tổng đặt lịch", total.toString())
                                LabelLine(p, "Tỷ lệ hoàn thành", if (total == 0) "—" else "${completed.size * 100 / total}%")
                                LabelLine(p, "Tỷ lệ hủy lịch", if (total == 0) "—" else "${metrics["Đã hủy"].orEmpty().size * 100 / total}%")
                                TextButton(onClick = { reportSelected = "Cần kiểm tra" }) { Text("Cần xử lý: ${attention.size} lịch") }
                            }
                        }
                        categories.chunked(2).forEach { chunk ->
                            item {
                                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                                    chunk.forEach { key -> ReportTile(p, key, metrics[key].orEmpty(), Modifier.weight(1f)) { reportSelected = key } }
                                }
                            }
                        }
                    }
                    if (reportTab in listOf("Tổng quan", "Thành viên")) {
                        item {
                            VIPPanel(p) {
                                SectionTitle(p, "Thành viên & tích điểm")
                                if (summary.newCards == null) Text("Thẻ tạo mới: chưa có dữ liệu.")
                                else TextButton(onClick = { reportSelected = "Thẻ tạo mới" }) { Text("Thẻ tạo mới: ${summary.newCards.size} · Xem chi tiết") }
                                TextButton(onClick = { reportSelected = "Điểm trên lượt phục vụ" }) { Text("Điểm trên lượt phục vụ: ${summary.points}") }
                                TextButton(onClick = { reportSelected = "Lượt có tích điểm" }) { Text("Lượt có tích điểm: ${pointsVisits.size}") }
                                TextButton(onClick = { reportSelected = "Khách có tích điểm" }) {
                                    Text("Khách có tích điểm: ${identifiedPoints.mapNotNull { normalizePhone(it.optString("phone")) }.toSet().size}")
                                }
                                TextButton(onClick = { reportSelected = "Khách quay lại" }) { Text("Khách quay lại: ${summary.repeatCustomers}") }
                                TextButton(onClick = { reportSelected = "Lượt khách quay lại" }) { Text("Lượt khách quay lại: ${returning.size}") }
                                Text("Chỉ tính điểm trên lượt phục vụ đã đối chiếu.", fontSize = 12.sp, color = p.secondary)
                            }
                        }
                    }
                    if (reportTab in listOf("Tổng quan", "Phân tích")) {
                        item {
                            VIPPanel(p) {
                                SectionTitle(p, "Nguồn khách")
                                listOf("Qua đặt lịch" to summary.viaBooking, "Đến trực tiếp" to summary.direct).forEach { (name, count) ->
                                    LabelLine(p, name, count.toString())
                                    LinearProgressIndicator(progress = { count.toFloat() / summary.total.coerceAtLeast(1) }, color = p.accent, modifier = Modifier.fillMaxWidth())
                                }
                            }
                        }
                        item {
                            VIPPanel(p) {
                                SectionTitle(p, "Lượt phục vụ theo kỳ")
                                val buckets = visits.groupBy { v -> when (reportPeriod) {
                                    "Ngày" -> v.optString("time").take(2) + ":00"
                                    "Tháng" -> "Tuần " + ((v.optString("date").takeLast(2).toIntOrNull() ?: 1) + 6) / 7
                                    "Năm" -> "T" + v.optString("date").drop(5).take(2)
                                    else -> v.optString("date")
                                } }.toSortedMap()
                                if (buckets.isEmpty()) Text("Chưa có lượt phục vụ trong kỳ.")
                                buckets.forEach { (label, rows) ->
                                    LabelLine(p, label, rows.size.toString())
                                    LinearProgressIndicator(progress = { rows.size.toFloat() / (buckets.values.maxOfOrNull { it.size } ?: 1).coerceAtLeast(1) }, modifier = Modifier.fillMaxWidth(), color = p.accent)
                                }
                            }
                        }
                        item { SectionTitle(p, "Tổng kết theo ngày") }
                        val bookedDays = reportRows.groupBy { it.optString("date") }
                        val visitDays = visits.groupBy { it.optString("date") }
                        val days = (bookedDays.keys + visitDays.keys).sortedDescending()
                        items(days.size) { index ->
                            val day = days[index]
                            val booked = bookedDays[day].orEmpty()
                            val served = visitDays[day].orEmpty()
                            val via = served.count { it.optString("source") == "booking" }
                            VIPPanel(p) {
                                Text(day, fontWeight = FontWeight.SemiBold)
                                Text("Đặt ${booked.size} · Phục vụ ${served.size} · Qua lịch $via · Trực tiếp ${served.size - via}")
                                Text("Không đến: ${booked.count { it.noShow() && !it.cancelled() }}", color = p.secondary)
                            }
                        }
                        item {
                            VIPPanel(p) {
                                SectionTitle(p, "Dịch vụ theo lịch hẹn")
                                if (summary.services == null) Text("Chưa có dữ liệu dịch vụ.") else summary.services.forEach { service ->
                                    LabelLine(p, service.optString("name"), "${service.optInt("completed")}/${service.optInt("bookings")} hoàn thành")
                                }
                                SectionTitle(p, "Giờ đặt lịch nhiều")
                                if (summary.hourly == null) Text("Chưa có dữ liệu theo giờ.") else summary.hourly.filter { it.optInt("starts") > 0 || it.optInt("personMinutes") > 0 }.forEach { hour ->
                                    LabelLine(p, "%02d:00".format(hour.optInt("hour")), "${hour.optInt("starts")} lịch · ${hour.optInt("personMinutes")} phút-người")
                                }
                                SectionTitle(p, "Dịch vụ phổ biến đã hoàn thành")
                                ServiceBreakdown(p, completed)
                            }
                        }
                    }
                    if (summary.reconciliationCandidates.isNotEmpty() && reportTab == "Tổng quan") {
                        item {
                            VIPPanel(p) {
                                SectionTitle(p, "Cần đối chiếu lượt phục vụ")
                                Text("Chỉ ghép nếu chắc chắn cùng một lần làm dịch vụ.")
                                if (reconcileBusy) LinearProgressIndicator(Modifier.fillMaxWidth())
                                if (reconcileError.isNotBlank()) Text(reconcileError, color = MaterialTheme.colorScheme.error)
                                summary.reconciliationCandidates.forEach { candidate ->
                                    Text(candidate.optString("name") + " · " + candidate.optString("date") + " · " + candidate.optInt("points") + " điểm")
                                    reportJsonRows(candidate.optJSONArray("bookings")).orEmpty().forEach { booking ->
                                        val eventId = candidate.optString("eventId")
                                        val bookingId = booking.optString("id")
                                        if (eventId.isNotBlank() && bookingId.isNotBlank()) OutlinedButton(enabled = verified && !reconcileBusy, onClick = {
                                            reconcileLabel = candidate.optString("name") + " · " + booking.optString("time")
                                            reconcile = eventId to bookingId
                                        }) { Text("Ghép với lịch " + booking.optString("time") + " · " + booking.optString("service")) }
                                    }
                                }
                            }
                        }
                    }
                    item {
                        if (summary.recoveredCount > 0) Text("${summary.recoveredCount} lượt cũ đã đối chiếu.")
                        OutlinedButton(enabled = verified && !reconcileBusy, onClick = { exportReport128(summary, reportRows) }, modifier = Modifier.fillMaxWidth()) { Text("Xuất báo cáo CSV") }
                        TextButton(onClick = { screen = "owner-tools:loyalty" }) { Text("Kiểm tra dữ liệu tích điểm") }
                        Text("Số liệu từ API HouseNail; không suy đoán doanh thu.", fontSize = 12.sp, color = p.secondary)
                    }
                }
            }
        }
        attendanceEntry?.let{entry->
            R93AttendanceEditor(api,p,lifecycle,r93Session,entry,
                {reportCurrent()&&!reportBusy&&r93FullReport===entry},
                {attendanceEntry=null},{reportRefresh++;reloadDay()},::openLogin)
        }
    }

    @Composable
    private fun Insights(p: Palette) {
        LaunchedEffect(insightRefresh){loadInsights()}
        val categories=listOf("Lượt hoàn thành","Không đến","Khách quay lại","Lượt khách quay lại","Khách vắng 30+ ngày")
        val today = LocalDate.now(zone)
        val metrics = remember(insightRows,today) {
            categories.associateWith { reportFilter(it,insightRows,true) }
        }
        val completed=metrics["Lượt hoàn thành"].orEmpty()
        LazyColumn(contentPadding=PaddingValues(16.dp),verticalArrangement=Arrangement.spacedBy(18.dp)) {
            if(insightSelected!=null) {
                items(insightSelected?.let { metrics[it] }.orEmpty(),key={it.optString("id")}){BookingCard(p,it)}
            } else {
                item {
                    SectionTitle(p,"Chăm sóc khách hàng","Phân tích 90 ngày gần nhất từ lịch hẹn thực tế trên website.")
                    if(insightBusy) LinearProgressIndicator(Modifier.fillMaxWidth())
                    if(insightError.isNotBlank())Text(insightError,color=MaterialTheme.colorScheme.error)
                }
                item { ServiceVisitPanel(p,insightVisits,insightVisitError,insightBusy) }
                item { SectionTitle(p,"Phân tích riêng lịch hẹn") }
                categories.chunked(2).forEach{chunk->item{
                    Row(horizontalArrangement=Arrangement.spacedBy(12.dp)){
                        chunk.forEach { key ->
                            ReportTile(p,key,metrics[key].orEmpty(),Modifier.weight(1f)){insightSelected=key}
                        }
                    }
                }}
                item {
                    SectionTitle(p,"Dịch vụ được sử dụng nhiều")
                    VIPPanel(p){ServiceBreakdown(p,completed)}
                    Text("Khách quay lại là số khách riêng biệt có ít nhất 2 lịch hoàn thành trong 90 ngày; lượt khách quay lại là tổng số lịch hoàn thành của nhóm khách này. Khách vắng 30+ ngày chỉ tính trong phạm vi dữ liệu 90 ngày.",
                        fontSize=12.sp,color=p.secondary)
                }
            }
        }
    }

    private fun runDiagnostics() {
        diagnosticBusy = true
        lifecycleScope.launch(Dispatchers.IO) {
            val message=StringBuilder()
            try {
                api.verifyOwnerSession()
                message.append("Phiên quản trị HouseNail: Thành công\n")
                val config=api.call("adminBookingConfig",JSONArray())
                message.append("API quản trị: Thành công\n")
            } catch(e:Exception){message.append("API quản trị: "+(e.message?:"Thất bại")+"\n")}
            try {
                val day=selectedDay.format(dayFmt)
                val rows=api.callArray("adminList",JSONArray().put(day).put(day))
                message.append("API lịch hẹn: "+rows.length()+" lịch · "+day+"\n")
            } catch(e:Exception){message.append("API lịch hẹn: "+(e.message?:"Thất bại"))}
            withContext(Dispatchers.Main) {
                diagnostics=message.toString()
                diagnosticBusy=false
            }
        }
    }

    @Composable
    private fun Diagnostics(p: Palette) {
        LazyColumn(contentPadding=PaddingValues(16.dp),verticalArrangement=Arrangement.spacedBy(16.dp)){
            item {
                VIPPanel(p) {
                    SectionTitle(p,"Kiểm tra kết nối · Build 20","Chẩn đoán API và đồng bộ")
                    Spacer(Modifier.height(12.dp))
                    Text(diagnostics,color=p.ink,fontSize=13.sp)
                    if(diagnosticBusy)CircularProgressIndicator()
                    Button(onClick={runDiagnostics()},enabled=!diagnosticBusy,modifier=Modifier.fillMaxWidth()){
                        Icon(Icons.Default.NetworkCheck,null)
                        Text("Kiểm tra kết nối ngay")
                    }
                    Text("Chẩn đoán không xuất token hoặc cookie của khách hàng.",
                        color=p.secondary,fontSize=12.sp)
                }
            }
        }
    }

    @Composable
    private fun SyncCenter(p: Palette) {
        var summary by remember(r93Session) { mutableStateOf<LongArray?>(null) }
        var refresh by remember { mutableIntStateOf(0) }
        var busy by remember { mutableStateOf(false) }
        var confirmClear by remember { mutableStateOf(false) }
        var message by remember { mutableStateOf<String?>(null) }
        val scope=rememberCoroutineScope()
        val session=r93Session
        LaunchedEffect(session,refresh,lastSync) {
            summary=withContext(Dispatchers.IO){val a=HNVerifiedCache.summary();val b=R93LocalStore.summary();longArrayOf(a[0]+b[0],a[1]+b[1],maxOf(a[2],b[2]))}
        }
        LazyColumn(contentPadding=PaddingValues(16.dp),verticalArrangement=Arrangement.spacedBy(16.dp)){
            item {
                SettingsGroup(p,"Bộ nhớ trên thiết bị"){
                    Row(verticalAlignment=Alignment.CenterVertically){
                        Icon(Icons.Default.VerifiedUser,null,tint=p.accent)
                        Spacer(Modifier.width(8.dp))
                        Text("Tự động lưu dữ liệu an toàn",color=p.accent,fontWeight=FontWeight.SemiBold)
                    }
                    val data=summary
                    LabelLine(p,"Dung lượng dữ liệu mã hóa",data?.let{android.text.format.Formatter.formatFileSize(this@MainActivity,it[0])}?:"—")
                    LabelLine(p,"Số bản lưu còn hiệu lực",data?.get(1)?.toString()?:"—")
                    val at=data?.get(2)?.takeIf{it>0L}
                    LabelLine(p,"Lưu gần nhất",at?.let{java.time.Instant.ofEpochMilli(it).atZone(zone).format(DateTimeFormatter.ofPattern("dd/MM/yyyy HH:mm"))}?:"—")
                    LabelLine(p,"Giới hạn lưu trữ","64 MB · 256 bản lưu")
                    LabelLine(p,"Lịch và dữ liệu xác minh","Tối đa 7 ngày")
                    LabelLine(p,"Báo cáo, thẻ và lịch sử","Tối đa 30 ngày")
                    Text("Bộ nhớ đệm được mã hóa và phân theo tài khoản. Khi mất mạng, phiên xem chỉ đọc có hiệu lực tối đa 24 giờ kể từ lần xác minh. Giờ trống và mọi thay đổi cần xác nhận trực tuyến.",color=p.secondary,fontSize=12.sp)
                }
            }
            item {
                SettingsGroup(p,"Đồng bộ"){
                    LabelLine(p,"Máy chủ","housenail.sk")
                    LabelLine(p,"Lịch xác nhận gần nhất",lastSync?:"—")
                    Text(daySyncText(),color=p.secondary,fontSize=12.sp)
                    Button(onClick={
                        busy=true;message=null
                        scope.launch{
                            try{
                                withContext(Dispatchers.IO){
                                    val identity=api.verifiedSessionScope()
                                    api.call("adminBookingConfig",JSONArray())
                                    check(api.verifiedSessionScope()==identity)
                                }
                                if(authenticated&&r93Session==session){
                                    reloadDay()
                                    if(tab==3)loadMembers()
                                    refresh++
                                    message="Đã kiểm tra danh mục dịch vụ. Lịch đang được đồng bộ lại."
                                }
                            }catch(e:ApiClient.AuthException){openLogin()}
                            catch(e:kotlinx.coroutines.CancellationException){throw e}
                            catch(_:Exception){if(r93Session==session)message="Chưa xác minh được dữ liệu. Kiểm tra mạng và thử lại."}
                            finally{busy=false}
                        }
                    },enabled=!busy&&!loading&&authenticated,modifier=Modifier.fillMaxWidth()){
                        Icon(Icons.Default.Refresh,null);Spacer(Modifier.width(8.dp));Text("Kiểm tra & đồng bộ lịch, dịch vụ")
                    }
                    message?.let{Text(it,color=p.secondary,fontSize=12.sp)}
                }
            }
            item {
                SettingsGroup(p,"Quản lý dung lượng"){
                    OutlinedButton(onClick={confirmClear=true},enabled=!busy&&summary!=null,modifier=Modifier.fillMaxWidth()){
                        Icon(Icons.Default.DeleteOutline,null,tint=MaterialTheme.colorScheme.error)
                        Spacer(Modifier.width(8.dp));Text("Xóa dữ liệu bộ nhớ đệm",color=MaterialTheme.colorScheme.error)
                    }
                    Text("Không xóa lịch hẹn, điểm, tài khoản, thẻ hoặc bản ghi giao dịch trên máy chủ.",fontSize=12.sp,color=p.secondary)
                }
            }
        }
        if(confirmClear)AlertDialog(onDismissRequest={confirmClear=false},title={Text("Xóa cache đã lưu trên máy?")},
            text={Text("Ứng dụng sẽ tải lại dữ liệu cần dùng. Dữ liệu máy chủ không bị xóa.")},
            dismissButton={TextButton(onClick={confirmClear=false}){Text("Hủy")}},
            confirmButton={TextButton(onClick={
                confirmClear=false;busy=true
                scope.launch{
                    try{
                        withContext(Dispatchers.IO){R93SmartReads.clear();R93LocalStore.clearData();HNVerifiedCache.clear()}
                        if(authenticated&&r93Session==session){refresh++;message="Đã dọn bộ nhớ đệm. Dữ liệu máy chủ không bị xóa."}
                    }finally{busy=false}
                }
            }){Text("Xóa bộ nhớ đệm")}})
    }


    private fun requestDeviceAuthentication(onSuccess: () -> Unit) {
        if (authenticating) return
        val keyguard = getSystemService(Context.KEYGUARD_SERVICE) as? KeyguardManager
        if (keyguard?.isDeviceSecure != true) {
            toast("Hãy bật khóa màn hình trên điện thoại trước khi sử dụng bảo mật ứng dụng.")
            return
        }
        authenticating = true
        if (Build.VERSION.SDK_INT < 29) {
            val intent = keyguard.createConfirmDeviceCredentialIntent(
                "HOUSE NAIL", "Mở khóa dữ liệu quản lý HouseNail"
            )
            if (intent != null) {
                pendingDeviceUnlock = onSuccess
                startActivityForResult(intent, 4103)
            } else {
                authenticating = false
                toast("Thiết bị không hỗ trợ xác thực bằng khóa màn hình.")
            }
            return
        }
        try {
            val builder = BiometricPrompt.Builder(this)
                .setTitle("HOUSE NAIL")
                .setSubtitle("Ứng dụng đang được bảo vệ")
                .setDescription("Mở khóa dữ liệu quản lý HouseNail")
                .setDeviceCredentialAllowed(true)
            builder.build().authenticate(CancellationSignal(), mainExecutor,
                object : BiometricPrompt.AuthenticationCallback() {
                    override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) {
                        authenticating = false
                        deviceUnlocked = true
                        onSuccess()
                    }
                    override fun onAuthenticationError(errorCode: Int, errString: CharSequence) {
                        authenticating = false
                        toast(errString.toString())
                    }
                })
        } catch (e: Exception) {
            authenticating = false
            toast(e.message ?: "Chưa mở được khóa thiết bị.")
        }
    }

    private fun setDeviceLock(enabled: Boolean) {
        requestDeviceAuthentication {
            lockEnabled = enabled
            deviceUnlocked = true
            getSharedPreferences("housenail_v10", MODE_PRIVATE)
                .edit().putBoolean("deviceLock", enabled).apply()
        }
    }

    override fun onResume() {
        super.onResume()
        if (lockEnabled && !deviceUnlocked && !authenticating)
            requestDeviceAuthentication { deviceUnlocked = true }
    }

    override fun onStop() {
        calendarConnectionEpoch++
        R93SmartReads.clear()
        invalidateDayAuthority();invalidateReportAuthority()
        offlineAccess=null
        if (lockEnabled) deviceUnlocked = false
        super.onStop()
    }

    @Composable
    private fun DeviceLockScreen(p: Palette) {
        Column(
            Modifier.fillMaxSize().background(p.paper).padding(28.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center
        ) {
            Icon(Icons.Default.Lock, null, tint = p.accent, modifier = Modifier.size(58.dp))
            Spacer(Modifier.height(18.dp))
            Text("HOUSE NAIL", fontSize = 30.sp, fontFamily = FontFamily.Serif, letterSpacing = 3.sp, color = p.ink)
            Spacer(Modifier.height(9.dp))
            Text("Ứng dụng đang được bảo vệ", color = p.secondary)
            Spacer(Modifier.height(21.dp))
            Button(
                onClick = { requestDeviceAuthentication { deviceUnlocked = true } },
                modifier = Modifier.fillMaxWidth()
            ) { Text("Mở khóa bằng sinh trắc học / mật mã") }
        }
    }

    @Composable
    private fun BookingOperationsHub(p: Palette) {
        var section by rememberSaveable { mutableIntStateOf(0) }
        Column(Modifier.fillMaxSize()) {
            Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                listOf("Khóa website & lịch", "Giờ & ngày nghỉ").forEachIndexed { index, label ->
                    FilterChip(selected = section == index, onClick = { section = index }, label = { Text(label, fontSize = 12.sp, maxLines = 1) }, modifier = Modifier.weight(1f))
                }
            }
            if (section == 0) Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                WebsiteAccessScreen(p, embedded = true)
                BookingControlScreen(p, embedded = true)
                Spacer(Modifier.height(24.dp))
            } else Box(Modifier.weight(1f)) {
                OwnerTools({ action, args -> withContext(Dispatchers.IO) { api.call(action, args) } }, "hours",
                    { if (it != "hours") screen = "owner-tools:" + it }, ::openLogin, ::reloadDay)
            }
        }
    }

    @Composable
    private fun BookingControlScreen(p: Palette, embedded: Boolean = false) {
        var status by remember { mutableStateOf<JSONObject?>(null) }
        var busy by remember { mutableStateOf(true) }
        var saving by remember { mutableStateOf(false) }
        var error by remember { mutableStateOf<String?>(null) }
        var notice by remember { mutableStateOf<String?>(null) }
        var refresh by remember { mutableIntStateOf(0) }
        var dateText by remember { mutableStateOf(LocalDate.now(zone).format(dayFmt)) }
        var pending by remember { mutableStateOf<JSONObject?>(null) }
        LaunchedEffect(refresh) {
            busy=true
            error=null
            try {
                status=withContext(Dispatchers.IO) { api.call("adminBookingControl",JSONArray()) }
            } catch (_: ApiClient.AuthException) {
                status=null
                openLogin()
                error="Phiên đăng nhập đã hết hạn."
            } catch (e:Exception) {
                status=null
                error=e.message ?: "Website chưa hỗ trợ API kiểm soát đặt lịch."
            } finally { busy=false }
        }
        if(pending!=null) {
            val request=pending!!
            val next=request.optBoolean("enabled")
            AlertDialog(onDismissRequest={pending=null},
                title={Text(if(next) "Mở nhận lịch?" else "Khóa nhận lịch?")},
                text={Text("Thao tác chỉ ảnh hưởng đặt lịch trực tuyến mới. Lịch đã đặt và điểm tích lũy được giữ nguyên.")},
                confirmButton={TextButton(onClick={
                    pending=null
                    saving=true
                    error=null
                    notice=null
                    lifecycleScope.launch {
                        try {
                            withContext(Dispatchers.IO) {
                                api.call("adminSetBookingControl",JSONArray().put(request))
                            }
                            val updated=withContext(Dispatchers.IO) {
                                api.call("adminBookingControl",JSONArray())
                            }
                            status=updated
                            if(request.optString("scope")=="global" &&
                                updated.optBoolean("globalEnabled")!=next)
                                error="Máy chủ chưa xác nhận trạng thái."
                            else notice="Đã lưu và đọc lại trạng thái từ website."
                        } catch (_: ApiClient.AuthException) {
                            status=null
                            openLogin()
                            error="Phiên đăng nhập đã hết hạn."
                        } catch (e:Exception) {
                            status=null
                            error="Chưa xác minh được kết quả: "+(e.message ?: "Lỗi mạng")
                            // A lost response may have applied the mutation: read, never retry write.
                            refresh++
                        } finally { saving=false }
                    }
                }) { Text("Xác nhận") }},
                dismissButton={TextButton(onClick={pending=null}) { Text("Hủy") }})
        }
        val panel: @Composable () -> Unit = {
                VIPPanel(p) {
                    SectionTitle(p,"Kiểm soát đặt lịch","Chỉ điều khiển lịch trực tuyến")
                    if(busy || saving) LinearProgressIndicator(Modifier.fillMaxWidth())
                    if(error!=null) Text(error!!,color=MaterialTheme.colorScheme.error)
                    if(notice!=null) Text(notice!!,color=p.accent)
                    if(status!=null) {
                        val current=status!!
                        Text("Múi giờ: "+current.optString("timezone","Europe/Bratislava"),
                            color=p.secondary)
                        Text("Nhận lịch toàn website: "+if(current.optBoolean("globalEnabled")) "Đang bật" else "Đang tắt",
                            color=p.ink)
                        Row(horizontalArrangement=Arrangement.spacedBy(8.dp)) {
                            Button(onClick={pending=JSONObject().put("scope","global").put("enabled",true)},
                                enabled=!saving && !busy && !current.optBoolean("globalEnabled")) {
                                Text("Mở toàn bộ")
                            }
                            OutlinedButton(onClick={pending=JSONObject().put("scope","global").put("enabled",false)},
                                enabled=!saving && !busy && current.optBoolean("globalEnabled")) {
                                Text("Tạm khóa")
                            }
                        }
                        Text("Hôm nay: "+current.optString("today"),color=p.secondary)
                        Row(horizontalArrangement=Arrangement.spacedBy(8.dp)) {
                            OutlinedButton(onClick={pending=JSONObject().put("scope","today").put("enabled",false)},
                                enabled=!saving && !busy) { Text("Khóa hôm nay") }
                            OutlinedButton(onClick={pending=JSONObject().put("scope","today").put("enabled",true)},
                                enabled=!saving && !busy) { Text("Mở hôm nay") }
                        }
                        OutlinedTextField(value=dateText,onValueChange={dateText=it},
                            label={Text("Ngày cần khóa / mở (yyyy-MM-dd)")},
                            singleLine=true,modifier=Modifier.fillMaxWidth())
                        val validDay=runCatching {
                            LocalDate.parse(dateText,dayFmt).format(dayFmt)==dateText
                        }.getOrDefault(false)
                        Row(horizontalArrangement=Arrangement.spacedBy(8.dp)) {
                            OutlinedButton(onClick={
                                pending=JSONObject().put("scope","dates").put("enabled",false)
                                    .put("dates",JSONArray().put(dateText))
                            },enabled=validDay && !saving && !busy) { Text("Khóa ngày") }
                            OutlinedButton(onClick={
                                pending=JSONObject().put("scope","dates").put("enabled",true)
                                    .put("dates",JSONArray().put(dateText))
                            },enabled=validDay && !saving && !busy) { Text("Mở ngày") }
                        }
                        val closed=current.optJSONArray("closedDates") ?: JSONArray()
                        Text("Ngày đã đóng: "+closed.length(),color=p.secondary)
                        (0 until minOf(closed.length(),12)).forEach { index ->
                            val day=closed.optJSONObject(index)
                            if(day!=null) Text(day.optString("date")+
                                " · "+day.optString("source"),color=p.secondary,fontSize=12.sp)
                        }
                    }
                    TextButton(onClick={refresh++},enabled=!busy && !saving) {
                        Text("Tải lại trạng thái")
                    }
                }
        }
        if (embedded) panel()
        else LazyColumn(contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) { item { panel() } }
    }

    @Composable
    private fun WebsiteAccessScreen(p: Palette, embedded: Boolean = false) {
        var enabled by remember { mutableStateOf<Boolean?>(null) }
        var busy by remember { mutableStateOf(true) }
        var saving by remember { mutableStateOf(false) }
        var error by remember { mutableStateOf<String?>(null) }
        var message by remember { mutableStateOf<String?>(null) }
        var pending by remember { mutableStateOf<Boolean?>(null) }
        var refresh by remember { mutableIntStateOf(0) }
        LaunchedEffect(refresh) {
            busy=true
            error=null
            try {
                val result=withContext(Dispatchers.IO) {
                    api.call("adminWebsiteAccessStatus",JSONArray())
                }
                if(!result.has("enabled")) throw Exception("Thiếu trạng thái website.")
                enabled=result.getBoolean("enabled")
            } catch (_: ApiClient.AuthException) {
                enabled=null
                openLogin()
                error="Phiên đăng nhập đã hết hạn."
            } catch (e:Exception) {
                enabled=null
                error="Chưa đọc được trạng thái: "+(e.message ?: "Lỗi máy chủ")
            } finally { busy=false }
        }
        if(pending!=null) {
            val next=pending!!
            AlertDialog(onDismissRequest={pending=null},
                title={Text(if(next) "Mở website công khai?" else "Tạm đóng website công khai?")},
                text={Text("Chỉ thay đổi truy cập của khách. API quản trị, lịch hẹn và dữ liệu khách vẫn được giữ.")},
                confirmButton={TextButton(onClick={
                    pending=null
                    saving=true
                    error=null
                    message=null
                    lifecycleScope.launch {
                        try {
                            withContext(Dispatchers.IO) {
                                api.call("adminSetWebsiteAccess",
                                    JSONArray().put(JSONObject().put("enabled",next)))
                            }
                            val latest=withContext(Dispatchers.IO) {
                                api.call("adminWebsiteAccessStatus",JSONArray())
                            }
                            enabled=latest.getBoolean("enabled")
                            if(enabled==next) message="Đã đồng bộ với website."
                            else error="Máy chủ chưa xác nhận thay đổi."
                        } catch (_: ApiClient.AuthException) {
                            enabled=null
                            openLogin()
                            error="Phiên đăng nhập đã hết hạn."
                        } catch (e:Exception) {
                            enabled=null
                            error="Chưa xác minh được kết quả: "+(e.message ?: "Lỗi mạng")
                            // Reconcile read-only, never retry a write.
                            refresh++
                        } finally { saving=false }
                    }
                }){Text("Xác nhận")}},
                dismissButton={TextButton(onClick={pending=null}){Text("Hủy")}})
        }
        val panel: @Composable () -> Unit = {
                VIPPanel(p) {
                    SectionTitle(p,"Website công khai","Kiểm soát truy cập của khách hàng")
                    Text("Khi tạm đóng, chủ tiệm và nhân viên vẫn có thể sử dụng trang quản trị.",
                        color=p.secondary)
                    Spacer(Modifier.height(12.dp))
                    if(busy || saving) LinearProgressIndicator(Modifier.fillMaxWidth())
                    if(error!=null) Text(error!!,color=MaterialTheme.colorScheme.error)
                    if(message!=null) Text(message!!,color=p.accent)
                    Row(verticalAlignment=Alignment.CenterVertically) {
                        Text("Cho phép khách truy cập",color=p.ink,modifier=Modifier.weight(1f))
                        Switch(checked=enabled ?: false,onCheckedChange={pending=it},
                            enabled=enabled!=null && !busy && !saving)
                    }
                    Text(when(enabled) {
                        true -> "Website đang mở"
                        false -> "Website đang tạm đóng"
                        null -> "Chưa xác minh được trạng thái từ máy chủ"
                    },color=p.secondary)
                    TextButton(onClick={refresh++},enabled=!busy && !saving) {
                        Text("Tải lại trạng thái")
                    }
                }
        }
        if (embedded) panel()
        else LazyColumn(contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) { item { panel() } }
    }

    @Composable
    private fun ServiceVisibilityScreen(p: Palette) {
        var confirmed by remember { mutableStateOf<JSONObject?>(null) }
        var nails by remember { mutableStateOf(true) }
        var lashes by remember { mutableStateOf(true) }
        var hair by remember { mutableStateOf(true) }
        var busy by remember { mutableStateOf(true) }
        var saving by remember { mutableStateOf(false) }
        var error by remember { mutableStateOf<String?>(null) }
        var notice by remember { mutableStateOf<String?>(null) }
        var refresh by remember { mutableIntStateOf(0) }
        var confirmDiscard by remember { mutableStateOf(false) }
        fun normalized(config: JSONObject): JSONObject {
            val flags=config.optJSONObject("serviceVisibility")
            return JSONObject().put("nails",flags?.optBoolean("nails",true) ?: true)
                .put("lashes",flags?.optBoolean("lashes",true) ?: true)
                .put("hair",flags?.optBoolean("hair",true) ?: true)
        }
        fun setFlags(flags: JSONObject) {
            nails=flags.optBoolean("nails",true)
            lashes=flags.optBoolean("lashes",true)
            hair=flags.optBoolean("hair",true)
        }
        fun dirty(): Boolean {
            val old=confirmed ?: return false
            return old.optBoolean("nails")!=nails ||
                old.optBoolean("lashes")!=lashes || old.optBoolean("hair")!=hair
        }
        LaunchedEffect(refresh) {
            busy=true
            error=null
            notice=null
            try {
                val config=withContext(Dispatchers.IO) {
                    api.call("adminBookingConfig",JSONArray())
                }
                val flags=normalized(config)
                confirmed=flags
                setFlags(flags)
            } catch (_: ApiClient.AuthException) {
                confirmed=null
                openLogin()
                error="Phiên đăng nhập đã hết hạn."
            } catch (e:Exception) {
                confirmed=null
                error=e.message ?: "Không đọc được cấu hình website."
            } finally { busy=false }
        }
        if(confirmDiscard) AlertDialog(onDismissRequest={confirmDiscard=false},
            title={Text("Bỏ thay đổi chưa lưu?")},
            text={Text("Tải lại trạng thái mới nhất từ website.")},
            confirmButton={TextButton(onClick={confirmDiscard=false;refresh++}){Text("Bỏ và tải lại")}},
            dismissButton={TextButton(onClick={confirmDiscard=false}){Text("Hủy")}})
        LazyColumn(contentPadding=PaddingValues(16.dp),
            verticalArrangement=Arrangement.spacedBy(14.dp)) {
            item {
                VIPPanel(p) {
                    SectionTitle(p,"Dịch vụ đặt lịch","Dùng chung cấu hình với website và IPA")
                    Spacer(Modifier.height(8.dp))
                    Text("Chỉ ảnh hưởng dịch vụ khách được chọn khi đặt trực tuyến. Lịch đã đặt được giữ.",
                        color=p.secondary)
                    if(busy) LinearProgressIndicator(Modifier.fillMaxWidth())
                    if(error!=null) Text(error!!,color=MaterialTheme.colorScheme.error)
                    if(notice!=null) Text(notice!!,color=p.accent)
                    if(confirmed!=null) {
                        Row(verticalAlignment=Alignment.CenterVertically) {
                            Text("Làm móng",color=p.ink,modifier=Modifier.weight(1f))
                            Switch(checked=nails,onCheckedChange={nails=it},enabled=!busy && !saving)
                        }
                        Row(verticalAlignment=Alignment.CenterVertically) {
                            Text("Làm mi",color=p.ink,modifier=Modifier.weight(1f))
                            Switch(checked=lashes,onCheckedChange={lashes=it},enabled=!busy && !saving)
                        }
                        Row(verticalAlignment=Alignment.CenterVertically) {
                            Text("Gội đầu",color=p.ink,modifier=Modifier.weight(1f))
                            Switch(checked=hair,onCheckedChange={hair=it},enabled=!busy && !saving)
                        }
                        if(!nails && !lashes && !hair)
                            Text("Phải bật ít nhất một nhóm dịch vụ.",
                                color=MaterialTheme.colorScheme.error)
                        if(dirty()) Text("Có thay đổi chưa lưu.",color=p.secondary)
                        Button(onClick={
                            if(!dirty() || !(nails || lashes || hair)) return@Button
                            saving=true
                            error=null
                            notice=null
                            val requested=JSONObject().put("nails",nails)
                                .put("lashes",lashes).put("hair",hair)
                            lifecycleScope.launch {
                                try {
                                    val original=confirmed ?: return@launch
                                    val current=withContext(Dispatchers.IO) {
                                        normalized(api.call("adminBookingConfig",JSONArray()))
                                    }
                                    if(current.toString()!=original.toString()) {
                                        confirmed=current
                                        setFlags(current)
                                        error="Website vừa thay đổi cấu hình. Đã tải lại."
                                        return@launch
                                    }
                                    withContext(Dispatchers.IO) {
                                        api.call("adminSetServiceVisibility",
                                            JSONArray().put(requested))
                                    }
                                    val verified=withContext(Dispatchers.IO) {
                                        normalized(api.call("adminBookingConfig",JSONArray()))
                                    }
                                    confirmed=verified
                                    setFlags(verified)
                                    if(verified.toString()==requested.toString())
                                        notice="Đã đồng bộ với website."
                                    else error="Máy chủ trả về cấu hình khác; đã hiển thị trạng thái mới nhất."
                                } catch (_: ApiClient.AuthException) {
                                    openLogin()
                                    error="Phiên đăng nhập đã hết hạn."
                                } catch (e:Exception) {
                                    error="Chưa xác minh được kết quả lưu: "+(e.message ?: "Lỗi mạng")
                                    // Do not repeat a mutation after a lost response.
                                    try {
                                        val latest=withContext(Dispatchers.IO) {
                                            normalized(api.call("adminBookingConfig",JSONArray()))
                                        }
                                        confirmed=latest
                                        setFlags(latest)
                                    } catch (_:Exception) { confirmed=null }
                                } finally { saving=false }
                            }
                        },enabled=!busy && !saving && dirty() && (nails || lashes || hair)) {
                            Text(if(saving) "Đang lưu..." else "Lưu lên website")
                        }
                    }
                    TextButton(onClick={if(dirty()) confirmDiscard=true else refresh++},
                        enabled=!busy && !saving) { Text("Tải lại từ website") }
                }
            }
        }
    }

    @Composable
    private fun WaitlistScreen(p: Palette) {
        var rows by remember { mutableStateOf<List<JSONObject>>(emptyList()) }
        var busy by remember { mutableStateOf(true) }
        var saving by remember { mutableStateOf<String?>(null) }
        var error by remember { mutableStateOf<String?>(null) }
        var refresh by remember { mutableIntStateOf(0) }
        var pending by remember { mutableStateOf<Triple<String,String,JSONObject>?>(null) }
        val statuses = listOf("waiting" to "Đang chờ","contacted" to "Đã liên hệ",
            "booked" to "Đã đặt lịch","closed" to "Đã đóng")
        LaunchedEffect(refresh) {
            busy=true
            error=null
            try {
                val data=withContext(Dispatchers.IO) { api.callArray("adminWaitlistList",JSONArray()) }
                rows=(0 until data.length()).mapNotNull { data.optJSONObject(it) }
            } catch (_: ApiClient.AuthException) {
                openLogin()
                error="Phiên đăng nhập đã hết hạn."
            } catch (e: Exception) { error=e.message ?: "Không tải được danh sách chờ." }
            finally { busy=false }
        }
        if(pending!=null) {
            val (id,next,expected)=pending!!
            AlertDialog(onDismissRequest={pending=null},
                title={Text("Xác nhận cập nhật")},
                text={Text("Thay đổi trạng thái yêu cầu trên website thành " +
                    (statuses.firstOrNull{it.first==next}?.second ?: next) + "?")},
                confirmButton={TextButton(onClick={
                    pending=null
                    saving=id
                    lifecycleScope.launch {
                        try {
                            withContext(Dispatchers.IO) {
                                api.call("adminWaitlistUpdate",JSONArray().put(id).put(next).put(expected))
                            }
                            refresh++
                        } catch (_: ApiClient.AuthException) { openLogin() }
                        catch (e:Exception) {
                            error=e.message ?: "Không thể cập nhật."
                            // Never retry a mutation automatically; read server state instead.
                            refresh++
                        } finally { saving=null }
                    }
                }) { Text("Xác nhận") }},
                dismissButton={TextButton(onClick={pending=null}) { Text("Hủy") }})
        }
        LazyColumn(contentPadding=PaddingValues(16.dp),
            verticalArrangement=Arrangement.spacedBy(12.dp)) {
            item {
                VIPPanel(p) {
                    SectionTitle(p,"Danh sách chờ","Dùng chung dữ liệu với iPhone và website")
                    Text("Tổng: ${rows.size} · Đang chờ: ${rows.count{it.optString("status")=="waiting"}}",
                        color=p.secondary)
                    TextButton(onClick={refresh++},enabled=!busy && saving==null) {
                        Text("Tải lại từ website")
                    }
                    if(busy) LinearProgressIndicator(Modifier.fillMaxWidth())
                    if(error!=null) Text(error!!,color=MaterialTheme.colorScheme.error)
                }
            }
            if(!busy && rows.isEmpty()) item { Text("Chưa có khách trong danh sách chờ.",color=p.secondary) }
            items(rows) { request ->
                VIPPanel(p) {
                    Text(request.optString("name"),fontWeight=FontWeight.SemiBold,color=p.ink)
                    Text(request.optString("date")+" · "+request.optString("service"),color=p.secondary)
                    Text(request.optString("phone"),color=p.ink)
                    val note=request.optString("note")
                    if(note.isNotBlank()) Text(note,color=p.secondary)
                    val current=request.optString("status")
                    Text("Trạng thái: "+(statuses.firstOrNull{it.first==current}?.second ?: current),
                        color=p.accent)
                    Row(Modifier.horizontalScroll(rememberScrollState()),
                        horizontalArrangement=Arrangement.spacedBy(6.dp)) {
                        statuses.forEach { (code,label) ->
                            FilterChip(selected=current==code,
                                enabled=saving==null && !busy,
                                onClick={
                                    val updatedAt = request.optString("updatedAt", "")
                                    if (current != code && request.optString("id").isNotBlank()) {
                                        if (updatedAt.isBlank() || updatedAt == "null") {
                                            error = "Hãy tải lại danh sách chờ trước khi sửa."
                                        } else {
                                            pending = Triple(request.optString("id"), code,
                                                JSONObject().put("status", current).put("updatedAt", updatedAt))
                                        }
                                    }
                                },label={Text(label)})
                        }
                    }
                }
            }
        }
    }

    @Composable
    private fun BookingHistory(p: Palette) {
        var rows by remember { mutableStateOf<List<JSONObject>>(emptyList()) }
        var query by remember { mutableStateOf("") }
        var status by remember { mutableStateOf("Lịch chưa hủy") }
        var busy by remember { mutableStateOf(true) }
        var error by remember { mutableStateOf<String?>(null) }
        var refresh by remember { mutableIntStateOf(0) }
        LaunchedEffect(refresh) {
            busy = true
            error = null
            try {
                val today = LocalDate.now(zone)
                val start = today.minusDays(29).format(dayFmt)
                val end = today.format(dayFmt)
                val result = withContext(Dispatchers.IO) {
                    api.callArray("adminList", JSONArray().put(start).put(end))
                }
                rows = (0 until result.length()).mapNotNull { result.optJSONObject(it) }
            } catch (_: ApiClient.AuthException) {
                openLogin()
                error = "Phiên đăng nhập đã hết hạn."
            } catch (e: Exception) {
                error = e.message ?: "Không tải được lịch sử."
            } finally {
                busy = false
            }
        }
        val filtered = rows.filter { b ->
            val matchesStatus = matchesCalendarFilter(b, status)
            matchesStatus && (query.isBlank() ||
                listOf(b.optString("name"),b.optString("phone"),b.optString("service"))
                    .joinToString(" ").contains(query.trim(),ignoreCase=true))
        }.sortedWith(compareByDescending<JSONObject> { it.optString("date") }
            .thenByDescending { it.optString("time") })
        LazyColumn(contentPadding=PaddingValues(16.dp),
            verticalArrangement=Arrangement.spacedBy(12.dp)) {
            item {
                VIPPanel(p) {
                    SectionTitle(p,"Lịch sử đặt lịch","30 ngày gần nhất · Dữ liệu từ website")
                    Spacer(Modifier.height(10.dp))
                    Text("Tổng: ${rows.size} lịch · Đang hiển thị: ${filtered.size}",color=p.secondary)
                    OutlinedTextField(value=query,onValueChange={query=it},
                        label={Text("Tìm tên, số điện thoại, dịch vụ")},
                        singleLine=true,modifier=Modifier.fillMaxWidth())
                    Row(Modifier.horizontalScroll(rememberScrollState()),
                        horizontalArrangement=Arrangement.spacedBy(6.dp)) {
                        listOf("Lịch chưa hủy","Hoàn thành","Không đến","Đã hủy","Cần kiểm tra").forEach { option ->
                            FilterChip(selected=status==option,onClick={status=option},
                                label={Text(option)})
                        }
                    }
                    TextButton(onClick={refresh++}) { Text("Tải lại lịch sử") }
                    if(busy) LinearProgressIndicator(Modifier.fillMaxWidth())
                    if(error!=null) Text(error!!,color=MaterialTheme.colorScheme.error)
                }
            }
            if(!busy && error==null && filtered.isEmpty()) {
                item { Text("Không có lịch phù hợp.",color=p.secondary) }
            }
            items(filtered) { booking -> BookingCard(p,booking) }
        }
    }

    @Composable
    private fun LoginOtpSettings(p: Palette) {
        var policy by remember { mutableStateOf<JSONObject?>(null) }
        var web by remember { mutableStateOf(false) }
        var app by remember { mutableStateOf(false) }
        var busy by remember { mutableStateOf(false) }
        var message by remember { mutableStateOf<String?>(null) }
        var refresh by remember { mutableIntStateOf(0) }
        val scope = rememberCoroutineScope()
        val keys = listOf("registerOtp", "loginOtp", "appLoginOtp", "bookingOtp", "resetSms", "resetEmail", "resetOwner")
        fun supported(value: JSONObject?): Boolean =
            value != null && value.optString("otpPolicyVersion") == "r38" &&
                value.optString("revision").isNotBlank() && keys.all { value.opt(it) is Boolean }
        fun applyPolicy(value: JSONObject) {
            policy = value
            web = value.optBoolean("loginOtp")
            app = value.optBoolean("appLoginOtp")
        }
        LaunchedEffect(refresh) {
            if (!authenticated || staffAccount) return@LaunchedEffect
            busy = true
            message = null
            try {
                val value = withContext(Dispatchers.IO) { api.call("adminCustomerSecurity", JSONArray()) }
                if (authenticated && !staffAccount) applyPolicy(value)
            } catch (e: kotlinx.coroutines.CancellationException) { throw e }
            catch (_: ApiClient.AuthException) { policy = null; openLogin() }
            catch (e: Exception) { policy = null; message = e.message ?: "Không đọc được OTP." }
            finally { busy = false }
        }
        SettingsGroup(p, "OTP đăng nhập của khách") {
            if (supported(policy)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("OTP đăng nhập web", modifier = Modifier.weight(1f))
                    Switch(checked = web, enabled = !busy, onCheckedChange = { web = it })
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("OTP đăng nhập app khách", modifier = Modifier.weight(1f))
                    Switch(checked = app, enabled = !busy, onCheckedChange = { app = it })
                }
                Button(onClick = {
                    val previous = policy
                    if (authenticated && !staffAccount && !busy && supported(previous) && previous != null) {
                        val requestedWeb = web
                        val requestedApp = app
                        val payload = JSONObject().put("revision", previous.getString("revision"))
                            .put("previousBookingOtp", previous.getBoolean("bookingOtp"))
                        keys.forEach { payload.put(it, previous.getBoolean(it)) }
                        payload.put("loginOtp", requestedWeb).put("appLoginOtp", requestedApp)
                        busy = true
                        message = null
                        scope.launch {
                            try {
                                var uncertain = false
                                try {
                                    withContext(Dispatchers.IO) { api.call("adminSetCustomerSecurity", JSONArray().put(payload)) }
                                } catch (e: kotlinx.coroutines.CancellationException) { throw e }
                                catch (e: ApiClient.AuthException) { throw e }
                                catch (_: Exception) { uncertain = true }
                                val verified = withContext(Dispatchers.IO) { api.call("adminCustomerSecurity", JSONArray()) }
                                if (authenticated && !staffAccount) {
                                    applyPolicy(verified)
                                    message = if (!uncertain && supported(verified) && web == requestedWeb && app == requestedApp)
                                        "Đã lưu OTP đăng nhập." else "Đã tải lại cấu hình máy chủ; hãy kiểm tra trạng thái."
                                }
                            } catch (e: kotlinx.coroutines.CancellationException) { throw e }
                            catch (_: ApiClient.AuthException) { policy = null; openLogin() }
                            catch (_: Exception) { policy = null; message = "Chưa xác nhận được cài đặt. Hãy tải lại." }
                            finally { busy = false }
                        }
                    }
                }, enabled = !busy && (web != policy?.optBoolean("loginOtp") || app != policy?.optBoolean("appLoginOtp"))) {
                    Text("Lưu OTP đăng nhập")
                }
            } else if (!busy) {
                Text("Máy chủ chưa hỗ trợ OTP riêng hoặc chưa xác minh được cấu hình.", color = p.secondary)
            }
            TextButton(onClick = { refresh++ }, enabled = !busy) { Text("Tải lại OTP đăng nhập") }
            if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
            message?.let { Text(it, color = p.secondary) }
        }
    }

    @Composable
    private fun MoreScreen(p: Palette) {
        var confirmLogout by remember { mutableStateOf(false) }
        var newBookingAlertsEnabled by remember { mutableStateOf(BookingAlerts.enabled(this@MainActivity)) }
        var wallet by remember { mutableStateOf<JSONObject?>(null) }
        var otp by remember { mutableStateOf<JSONObject?>(null) }
        var settingsError by remember { mutableStateOf<String?>(null) }
        var settingsBusy by remember { mutableStateOf(false) }
        var settingsRefresh by remember { mutableIntStateOf(0) }
        var otpPending by remember { mutableStateOf<Boolean?>(null) }
        var smsPrice by remember { mutableStateOf("") }
        var smsThreshold by remember { mutableStateOf("") }
        LaunchedEffect(settingsRefresh) {
            settingsBusy = true
            settingsError = null
            try {
                wallet = withContext(Dispatchers.IO) { api.call("adminBulkGateBalance", JSONArray()) }
                smsPrice = if (wallet!!.isNull("pricePerSms")) "" else wallet!!.optString("pricePerSms")
                smsThreshold = wallet!!.optString("lowCreditThreshold")
                otp = withContext(Dispatchers.IO) { api.call("adminSmsOtpStatus", JSONArray()) }
            } catch (_: ApiClient.AuthException) {
                settingsError = "Phiên đăng nhập đã hết hạn."
                openLogin()
            } catch (e: Exception) {
                settingsError = e.message ?: "Không đọc được cài đặt máy chủ."
            } finally { settingsBusy = false }
        }
        if (otpPending != null) {
            val next = otpPending!!
            AlertDialog(
                onDismissRequest = { otpPending = null },
                title = { Text(if (next) "Bật xác thực OTP?" else "Tắt xác thực OTP?") },
                text = { Text("Thay đổi này áp dụng cho khách đặt lịch trên website.") },
                confirmButton = { TextButton(onClick = {
                    otpPending = null
                    lifecycleScope.launch {
                        settingsBusy = true
                        try {
                            withContext(Dispatchers.IO) {
                                api.call("adminSetSmsOtpEnabled", JSONArray().put(next))
                            }
                            val verified = withContext(Dispatchers.IO) { api.call("adminSmsOtpStatus", JSONArray()) }
                            otp = verified
                            if (verified.optBoolean("enabled") != next) settingsError = "Trạng thái OTP khác với yêu cầu; đã tải trạng thái mới nhất."
                        } catch (e: Exception) {
                            settingsError = e.message ?: "Không lưu được OTP."
                        } finally { settingsBusy = false }
                    }
                }) { Text("Xác nhận") } },
                dismissButton = { TextButton(onClick = { otpPending = null }) { Text("Hủy") } }
            )
        }
        LazyColumn(contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(17.dp)) {
            item {
                Text("HN · ${BuildConfig.VERSION_NAME} · #${BuildConfig.VERSION_CODE}", fontSize = 16.sp,
                    color = p.accent, fontWeight = FontWeight.Bold)
                Spacer(Modifier.height(10.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    val credit = wallet?.optDouble("credit", Double.NaN)
                    val free = wallet?.optInt("freeMessages", -1) ?: -1
                    val remaining = wallet?.optInt("estimatedSmsRemaining", -1) ?: -1
                    listOf(
                        "Số dư ví" to (if (credit != null && !credit.isNaN()) String.format(Locale.US, "%.2f credits", credit) else "—"),
                        "SMS miễn phí" to (if (free >= 0) free.toString() else "—"),
                        "SMS có thể gửi" to (if (remaining >= 0) remaining.toString() else "—")
                    ).forEach { (label, value) ->
                        Card(modifier = Modifier.weight(1f).height(125.dp),
                            colors = CardDefaults.cardColors(containerColor = p.accent.copy(alpha = .10f))) {
                            Column(Modifier.padding(10.dp), verticalArrangement = Arrangement.SpaceBetween) {
                                Text(label, color = p.secondary, fontSize = 12.sp)
                                Spacer(Modifier.height(20.dp))
                                Text(value, color = p.ink, fontSize = 18.sp,
                                    fontWeight = FontWeight.Bold)
                            }
                        }
                    }
                }
                if (settingsBusy) LinearProgressIndicator(Modifier.fillMaxWidth())
                if (settingsError != null) Text(settingsError!!,
                    color = MaterialTheme.colorScheme.error, fontSize = 12.sp)
            }
            item {
                SettingsGroup(p, "Quản lý BulkGate") {
                    OutlinedTextField(value = smsPrice, onValueChange = { smsPrice = it },
                        label = { Text("Giá mỗi SMS") }, singleLine = true,
                        enabled = wallet != null && !settingsBusy, modifier = Modifier.fillMaxWidth())
                    OutlinedTextField(value = smsThreshold, onValueChange = { smsThreshold = it },
                        label = { Text("Ngưỡng cảnh báo") }, singleLine = true,
                        enabled = wallet != null && !settingsBusy, modifier = Modifier.fillMaxWidth())
                    Button(onClick = {
                        val price = smsPrice.trim().replace(',', '.').takeIf { it.isNotEmpty() }?.toDoubleOrNull()
                        val threshold = smsThreshold.trim().replace(',', '.').toDoubleOrNull()
                        if ((smsPrice.isNotBlank() && (price == null || !price.isFinite() || price <= 0.0)) ||
                            threshold == null || !threshold.isFinite() || threshold < 0.0) {
                            settingsError = "Giá SMS phải lớn hơn 0; ngưỡng cảnh báo không được âm."
                        } else {
                            lifecycleScope.launch {
                                settingsBusy = true
                                settingsError = null
                                try {
                                    val payload = JSONObject().put("pricePerSms", price ?: JSONObject.NULL)
                                        .put("lowCreditThreshold", threshold)
                                    withContext(Dispatchers.IO) {
                                        api.call("adminSetBulkGateMonitorPrefs", JSONArray().put(payload))
                                    }
                                    val verified = withContext(Dispatchers.IO) {
                                        api.call("adminBulkGateBalance", JSONArray())
                                    }
                                    wallet = verified
                                    smsPrice = if (verified.isNull("pricePerSms")) "" else verified.optString("pricePerSms")
                                    smsThreshold = verified.optString("lowCreditThreshold")
                                } catch (e: Exception) {
                                    settingsError = "Chưa xác minh được thay đổi: " + (e.message ?: "Lỗi kết nối")
                                } finally { settingsBusy = false }
                            }
                        }
                    }, enabled = wallet != null && !settingsBusy,
                        modifier = Modifier.fillMaxWidth()) { Text("Lưu cài đặt SMS") }
                    Text("Số dư, giá SMS và cảnh báo được đọc từ website. Không lưu khóa BulkGate trên thiết bị.",
                        fontSize = 12.sp, color = p.secondary)
                    OutlinedButton(onClick = { settingsRefresh++ },
                        modifier = Modifier.fillMaxWidth()) { Text("Tải lại số dư và trạng thái") }
                }
            }
            if (authenticated && !staffAccount) item { LoginOtpSettings(p) }
            item {
                SettingsGroup(p, "Kích hoạt tin nhắn OTP") {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("Xác thực số điện thoại khi khách đặt lịch",
                            modifier = Modifier.weight(1f), fontSize = 13.sp, color = p.ink)
                        Switch(checked = otp?.optBoolean("enabled", false) ?: false,
                            enabled = otp != null && !settingsBusy && (!otp!!.optBoolean("enabled") || (otp!!.optBoolean("configured") && otp!!.optString("provider") == "BulkGate")),
                            onCheckedChange = { otpPending = it })
                    }
                    Text(if (otp?.optBoolean("enabled", false) == true)
                        "OTP đang bật trên website" else "OTP đang tắt hoặc chưa xác minh",
                        color = p.secondary, fontSize = 12.sp)
                }
            }
            item {
                VIPPanel(p) {
                    Text("HOUSE NAIL • CONCIERGE", fontSize = 10.sp, fontFamily = FontFamily.Serif,
                        fontWeight = FontWeight.SemiBold, letterSpacing = 2.4.sp, color = p.accent)
                    Spacer(Modifier.height(10.dp))
                    Text("Cài đặt", fontSize = 23.sp, fontFamily = FontFamily.Serif,
                        fontWeight = FontWeight.SemiBold, color = p.ink)
                    Text("Quản lý HouseNail · Đồng bộ với iPhone", fontSize = 14.sp,
                        color = p.secondary)
                    Spacer(Modifier.height(8.dp))
                    Row(verticalAlignment=Alignment.CenterVertically){
                        Icon(Icons.Default.Lock,null,tint=p.accent,modifier=Modifier.size(15.dp))
                        Text("  HouseNail Account",fontSize=11.sp,color=p.accent,modifier=Modifier.weight(1f))
                        Icon(Icons.Default.AutoAwesome,null,tint=p.champagne,modifier=Modifier.size(14.dp))
                        Text(" ${BuildConfig.VERSION_NAME}",fontSize=11.sp,color=p.accent)
                    }
                }
            }
            item { SettingsDestination(p, "Quản lý website & khóa lịch", "Đóng website, khóa ngày/tháng, giờ mở cửa & ngày nghỉ", Icons.Default.CalendarMonth) { screen = "booking-hub" } }
            item { SettingsDestination(p, "Thông báo website", "Đăng hoặc ẩn thông báo khuyến mại và dịch vụ", Icons.Default.Notifications) { screen = "owner-tools:notice" } }
            item { SettingsGroup(p, "Dịch vụ nhận lịch") {
                SettingsLink(p, "Bật / tắt nhóm dịch vụ", Icons.Default.Tune) { screen = "services" }
            } }
            item { SettingsDestination(p, "Sức chứa & đặt lịch nhóm", "Chọn số khách có thể đặt lịch cùng giờ", Icons.Default.Groups) { screen = "booking-capacity" } }
            item { SettingsDestination(p, "Thời lượng từng dịch vụ", "Sửa phút cho móng tay, móng chân, gội đầu, làm mi", Icons.Default.Schedule) { screen = "owner-tools:duration" } }
            item { SettingsDestination(p, "Xóa lịch", "Chọn phạm vi · giữ nguyên điểm và thẻ", Icons.Default.DeleteOutline) { screen = "owner-tools:cleanup" } }
            item {
                SettingsGroup(p, "Danh sách chờ từ website") {
                    TextButton(onClick={screen="waitlist"},modifier=Modifier.fillMaxWidth()) {
                        Icon(Icons.Default.Schedule,null,tint=p.accent)
                        Spacer(Modifier.width(8.dp))
                        Text("Khách chờ giờ trống",color=p.ink)
                        Spacer(Modifier.weight(1f))
                        Icon(Icons.Default.ChevronRight,null,tint=p.secondary)
                    }
                    Text("Đọc và cập nhật trạng thái trên cùng API với iPhone.",fontSize=12.sp,color=p.secondary)
                }
            }
            item {
                SettingsGroup(p, "Lịch sử đặt lịch") {
                    TextButton(onClick={screen="history"},modifier=Modifier.fillMaxWidth()) {
                        Icon(Icons.Default.History,null,tint=p.accent)
                        Spacer(Modifier.width(8.dp))
                        Text("Tra cứu 30 ngày gần đây",color=p.ink)
                        Spacer(Modifier.weight(1f))
                        Icon(Icons.Default.ChevronRight,null,tint=p.secondary)
                    }
                    Text("Chỉ xem dữ liệu thực từ máy chủ; không xóa hay thay đổi lịch.",fontSize=12.sp,color=p.secondary)
                }
            }
            item {
                SettingsGroup(p,"Kiểm tra kết nối") {
                    TextButton(onClick={screen="diagnostics"},modifier=Modifier.fillMaxWidth()) {
                        Icon(Icons.Default.NetworkCheck,null,tint=p.accent)
                        Spacer(Modifier.width(8.dp))
                        Text("Kiểm tra API & đồng bộ",color=p.ink)
                        Spacer(Modifier.weight(1f))
                        Icon(Icons.Default.ChevronRight,null,tint=p.secondary)
                    }
                    Text("Bản ${BuildConfig.VERSION_NAME} · Chẩn đoán API và đồng bộ",fontSize=12.sp,color=p.secondary)
                }
            }
            item {
                SettingsGroup(p, "Giao diện") {
                    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        R93ParityPolicy.managerThemes.forEach { (value,label) ->
                            FilterChip(selected = themeName == value, onClick = { setTheme(value) }, label = { Text(label) })
                        }
                    }
                    ThemePreview(p)
                    SettingsLink(p, "Chủ đề website", Icons.Default.Language) { screen = "owner-tools:theme" }
                    Text("Thay đổi nền, bề mặt, chữ và màu nhấn ngay lập tức.",
                        fontSize=12.sp,color=p.secondary)
                }
            }
            item {
                SettingsGroup(p,"Ngôn ngữ · Language · Jazyk"){
                    Text("Ứng dụng hiện dùng nhãn tiếng Việt. Định dạng thời gian theo Europe/Bratislava.",
                        fontSize=12.sp,color=p.secondary)
                }
            }
            item {
                SettingsGroup(p,"Bảo mật trên thiết bị"){
                    Row(verticalAlignment=Alignment.CenterVertically){
                        Text("Yêu cầu sinh trắc học / mật mã",
                            color=p.ink,modifier=Modifier.weight(1f),fontSize=13.sp)
                        Switch(checked=lockEnabled,onCheckedChange={setDeviceLock(it)})
                    }
                    Text("Khóa ứng dụng khi chuyển sang nền. Không thay thế đăng nhập và phân quyền máy chủ.",
                        fontSize=12.sp,color=p.secondary)
                }
            }
            item {
                SettingsGroup(p,"Thông báo lịch hẹn"){
                    Row(verticalAlignment=Alignment.CenterVertically) {
                        Text("Báo khi khách đặt lịch mới", color=p.ink, fontSize=13.sp,
                            modifier=Modifier.weight(1f))
                        Switch(checked=newBookingAlertsEnabled,onCheckedChange={
                            newBookingAlertsEnabled=it
                            BookingAlerts.setEnabled(this@MainActivity,it)
                            if (it) BookingAlerts.requestPermissionIfNeeded(this@MainActivity)
                        })
                    }
                    LabelLine(p,"Quyền Android",if (BookingAlerts.canNotify(this@MainActivity))
                        "Đã cho phép" else "Chưa cho phép")
                    Text("Khi ứng dụng mở: nhận tín hiệu thay đổi và kiểm tra dự phòng. Khi đóng: Android kiểm tra nền định kỳ từ 15 phút, có thể trễ tùy tiết kiệm pin.",
                        fontSize=12.sp,color=p.secondary)
                    Spacer(Modifier.height(10.dp))
                    OutlinedButton(onClick={
                        if (BookingAlerts.canNotify(this@MainActivity)) {
                            BookingAlerts.testNotification(this@MainActivity)
                        } else {
                            BookingAlerts.requestPermissionIfNeeded(this@MainActivity)
                            toast("Hãy cho phép thông báo trước khi thử.")
                        }
                    }, modifier=Modifier.fillMaxWidth()) {
                        Icon(Icons.Default.NotificationsActive,null)
                        Spacer(Modifier.width(7.dp))
                        Text("Gửi thông báo thử")
                    }
                    TextButton(onClick={
                        val settingsIntent=Intent(android.provider.Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                        settingsIntent.putExtra(android.provider.Settings.EXTRA_APP_PACKAGE,packageName)
                        startActivity(settingsIntent)
                    }, modifier=Modifier.fillMaxWidth()) {
                        Icon(Icons.Default.Settings,null)
                        Spacer(Modifier.width(7.dp))
                        Text("Quản lý quyền thông báo trên điện thoại")
                    }
                }
            }
            item {
                SettingsGroup(p,"Thông báo đẩy Android (FCM)"){
                    LabelLine(p,"Firebase",if (BookingAlerts.isFcmConfigured())
                        "Đã cấu hình trong APK" else "Chưa cấu hình")
                    LabelLine(p,"Máy chủ",if (BookingAlerts.fcmServerRegistered(this@MainActivity))
                        "Đã đăng ký thiết bị" else "Chưa xác nhận FCM")
                    Text("Để nhận gần như ngay lập tức cả khi app đóng, cần bật Firebase cho APK và kết nối API FCM của website HouseNail. Không có cấu hình này, thông báo nền chỉ kiểm tra định kỳ.",
                        fontSize=12.sp,color=p.secondary)
                }
            }
            item {
                SettingsGroup(p,"Chẩn đoán kết nối"){
                    LabelLine(p,"API quản trị","/api/admin")
                    LabelLine(p,"Lần đồng bộ thành công",lastSync ?: "Chưa có")
                    Button(onClick={screen="diagnostics";runDiagnostics()},modifier=Modifier.fillMaxWidth()){
                        Icon(Icons.Default.NetworkCheck,null)
                        Spacer(Modifier.width(8.dp))
                        Text("Kiểm tra kết nối ngay")
                    }
                }
            }
            item {
                SettingsGroup(p,"Marketing"){ SettingsLink(p,"Smart Marketing",Icons.Default.Campaign){screen="marketing"} }
            }
            item {
                SettingsGroup(p,"Nhân viên & báo cáo"){
                    SettingsLink(p, "Tài khoản và quyền nhân viên", Icons.Default.Groups) { screen = "staff-management" }
                    HorizontalDivider(color = p.border)
                    SettingsLink(p, "Nhật ký chi tiết nhân viên", Icons.Default.History) { screen = "staff-activity" }
                    HorizontalDivider(color = p.border)
                    SettingsLink(p, "Đối chiếu tích điểm", Icons.Default.CreditCard) { screen = "owner-tools:loyalty" }
                    TextButton(onClick={reportSelected=null;screen="reports"},modifier=Modifier.fillMaxWidth()){
                        Icon(Icons.Default.BarChart,null)
                        Text("  Báo cáo tuần · tháng · năm",modifier=Modifier.weight(1f),color=p.ink)
                        Icon(Icons.Default.ChevronRight,null,tint=p.secondary)
                    }
                    HorizontalDivider(color=p.border)
                    TextButton(onClick={insightSelected=null;insightRefresh++;screen="insights"},
                        modifier=Modifier.fillMaxWidth()){
                        Icon(Icons.Default.People,null)
                        Text("  Phân tích khách hàng 90 ngày",modifier=Modifier.weight(1f),color=p.ink)
                        Icon(Icons.Default.ChevronRight,null,tint=p.secondary)
                    }
                    HorizontalDivider(color=p.border)
                    TextButton(onClick={screen="sync"},modifier=Modifier.fillMaxWidth()){
                        Icon(Icons.Default.Sync,null)
                        Text("  Bộ nhớ & đồng bộ",modifier=Modifier.weight(1f),color=p.ink)
                        Icon(Icons.Default.ChevronRight,null,tint=p.secondary)
                    }
                }
            }
            item {
                SettingsGroup(p, "Bảo mật & tài khoản"){
                    SettingsLink(p,"Sức khỏe hệ thống",Icons.Default.HealthAndSafety){screen="system-health"}
                    SettingsLink(p,"Đổi mật khẩu",Icons.Default.Lock){screen="password"}
                    SettingsLink(p,"Phiên đăng nhập",Icons.Default.Devices){screen="sessions"}
                    LabelLine(p,"Máy chủ","housenail.sk")
                    LabelLine(p,"Múi giờ","Europe/Bratislava")
                    Text("Lịch hẹn, khách hàng và thẻ dùng chung dữ liệu với website. Các thay đổi chỉ được lưu khi máy chủ xác nhận.",
                        fontSize=12.sp,color=p.secondary)
                }
            }
            item {
                OutlinedButton(onClick={confirmLogout=true},modifier=Modifier.fillMaxWidth()){
                    Icon(Icons.Default.Logout,null,tint=MaterialTheme.colorScheme.error)
                    Text("  Đăng xuất khỏi app",color=MaterialTheme.colorScheme.error)
                }
            }
        }
        if(confirmLogout) AlertDialog(onDismissRequest={confirmLogout=false},
            title={Text("Đăng xuất khỏi HouseNail?")},
            text={Text("Ứng dụng sẽ thu hồi phiên HouseNail trên máy chủ rồi xóa cookie thiết bị.")},
            confirmButton={TextButton(onClick={confirmLogout=false;logout()}){
                Text("Đăng xuất",color=MaterialTheme.colorScheme.error)
            }},
            dismissButton={TextButton(onClick={confirmLogout=false}){Text("Hủy")}})
    }

    @Composable
    private fun VIPPanel(p: Palette, modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
        Column(
            modifier = modifier.fillMaxWidth()
                .shadow(17.dp, RoundedCornerShape(24.dp), ambientColor = Color.Black.copy(alpha = .045f), spotColor = Color.Black.copy(alpha = .045f))
                .clip(RoundedCornerShape(24.dp))
                .background(p.surface)
                .border(.8.dp, p.border, RoundedCornerShape(24.dp))
                .padding(19.dp),
            content = content
        )
    }

    @Composable
    private fun SectionTitle(p: Palette, title: String, subtitle: String? = null) {
        Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
            Text(title, fontSize = 23.sp, fontFamily = FontFamily.Serif, fontWeight = FontWeight.SemiBold, color = p.ink)
            subtitle?.let { Text(it, fontSize = 12.sp, color = p.secondary) }
        }
    }

    @Composable
    private fun MetricTile(p: Palette, title: String, value: Int, symbol: ImageVector, tint: Color, modifier: Modifier, onClick: () -> Unit) {
        Column(
            modifier.heightIn(min = 145.dp).clip(RoundedCornerShape(21.dp)).background(p.surface)
                .border(1.dp, p.ink.copy(alpha = .08f), RoundedCornerShape(21.dp))
                .clickable { onClick() }.padding(15.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(verticalAlignment = Alignment.Top) {
                Box(
                    Modifier.size(38.dp).clip(RoundedCornerShape(12.dp))
                        .background(tint.copy(alpha = .12f)),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(symbol, title, tint = tint, modifier = Modifier.size(19.dp))
                }
                Spacer(Modifier.weight(1f))
                Icon(Icons.Default.NorthEast, null, tint = p.champagne, modifier = Modifier.size(14.dp))
            }
            Text(dayCount(value), fontSize = 31.sp, fontWeight = FontWeight.SemiBold, color = p.ink)
            Text(title, fontSize = 12.sp, fontWeight = FontWeight.Medium, color = p.ink.copy(alpha = .75f), maxLines = 1)
        }
    }

        @Composable
    private fun ActionTile(p: Palette, title: String, icon: ImageVector, emphasized: Boolean, modifier: Modifier, onClick: () -> Unit) {
        Column(modifier.clickable { onClick() }, horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(9.dp)) {
            Box(Modifier.fillMaxWidth().height(57.dp).clip(RoundedCornerShape(18.dp))
                .background(Brush.linearGradient(listOf(p.accent.copy(alpha = .12f), p.surface)))
                .border(.8.dp, p.accent.copy(alpha = .34f), RoundedCornerShape(18.dp)),
                contentAlignment = Alignment.Center) {
                Icon(icon, null, tint = p.ink, modifier = Modifier.size(23.dp))
            }
            Text(title, fontSize = 11.sp, fontWeight = FontWeight.SemiBold, color = p.ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }

    @Composable
    private fun UpcomingRow(p: Palette, b: JSONObject) {
        Row(Modifier.fillMaxWidth().clickable { openVerifiedBooking(b) }.padding(horizontal=10.dp,vertical=7.dp), horizontalArrangement=Arrangement.spacedBy(12.dp),verticalAlignment=Alignment.CenterVertically) {
            Column(Modifier.width(60.dp).heightIn(min=49.dp).clip(RoundedCornerShape(14.dp)).background(p.accent.copy(alpha=.084f)).padding(vertical=4.dp),horizontalAlignment=Alignment.CenterHorizontally,verticalArrangement=Arrangement.spacedBy(3.dp,Alignment.CenterVertically)) {
                Text(b.optString("time"),fontSize=18.sp,fontWeight=FontWeight.SemiBold,color=p.ink)
                Text(b.optString("endTime"),fontSize=13.sp,fontWeight=FontWeight.Medium,color=p.ink)
            }
            Column(Modifier.weight(1f),verticalArrangement=Arrangement.spacedBy(4.dp)) {
                Text(displayName(b),fontSize=17.sp,fontWeight=FontWeight.SemiBold,color=p.ink,maxLines=2,overflow=TextOverflow.Ellipsis)
                Text(b.optString("service"),fontSize=14.sp,color=p.secondary,maxLines=2,overflow=TextOverflow.Ellipsis)
                val duration=durationMinutes(b)
                Text("${if(duration>0) duration.toString() else "—"} phút · ${b.optInt("guestCount",1).coerceAtLeast(1)} khách",fontSize=12.sp,color=p.secondary)
                val label=R93ParityPolicy.dashboardStateLabel(bookingCategory(b))
                Text(label,fontSize=12.sp,fontWeight=FontWeight.SemiBold,color=p.accent,modifier=Modifier.clip(CircleShape).background(p.accent.copy(alpha=.12f)).padding(horizontal=8.dp,vertical=4.dp))
            }
            Icon(Icons.Default.ChevronRight,null,tint=p.secondary,modifier=Modifier.size(14.dp))
        }
    }

    @Composable
    private fun StatusPill(p: Palette, b: JSONObject) {
        val category = bookingCategory(b)
        val pair = category to when (category) {
            "Đã hủy" -> p.secondary
            "Hoàn thành" -> Color(0xFF478C70)
            "Không đến", "Cần kiểm tra" -> Color.Red
            else -> p.accent
        }
        Text(pair.first, fontSize = 11.sp, fontWeight = FontWeight.SemiBold, color = pair.second, modifier = Modifier.clip(CircleShape).background(pair.second.copy(alpha = .1f)).padding(horizontal = 10.dp, vertical = 5.dp))
    }

    @Composable
    private fun StatLine(p: Palette, label: String, value: Int) {
        Row { Text(label, color = p.ink); Spacer(Modifier.weight(1f)); Text(dayCount(value), fontWeight = FontWeight.SemiBold, color = p.ink) }
    }

    @Composable
    private fun EmptyBlock(p: Palette, title: String, detail: String) {
        Column(Modifier.fillMaxWidth().padding(vertical = 20.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Icon(Icons.Default.EventAvailable, null, tint = p.secondary)
            Text(title, fontWeight = FontWeight.SemiBold, color = p.ink)
            Text(detail, fontSize = 12.sp, color = p.secondary)
        }
    }

    @Composable
    private fun StepLine(p: Palette, number: String, title: String, detail: String) {
        Row(verticalAlignment = Alignment.Top) {
            Text(number, color = p.accent, fontWeight = FontWeight.SemiBold, modifier = Modifier.width(32.dp))
            Column(Modifier.weight(1f)) {
                Text(title, fontWeight = FontWeight.SemiBold, color = p.ink)
                Text(detail, fontSize = 12.sp, color = p.secondary)
            }
            Icon(Icons.Default.CheckCircleOutline, null, tint = p.champagne)
        }
    }

    @Composable
    private fun LabelLine(p: Palette, key: String, value: String) {
        Row(Modifier.fillMaxWidth().padding(vertical = 6.dp)) {
            Text(key, color = p.ink, modifier = Modifier.weight(1f))
            Text(value, color = p.secondary, fontWeight = FontWeight.Medium)
        }
    }

    @Composable
    private fun BookingCapacitySettings(p: Palette) {
        var revision by remember { mutableStateOf<String?>(null) }
        var capacity by remember { mutableStateOf(2) }
        var groupEnabled by remember { mutableStateOf(true) }
        var groupMaximum by remember { mutableStateOf(5) }
        var dirty by remember { mutableStateOf(false) }
        var busy by remember { mutableStateOf(true) }
        var reload by remember { mutableStateOf(0) }
        var loaded by remember { mutableStateOf(false) }
        var status by remember { mutableStateOf("") }
        val scope = rememberCoroutineScope()

        fun applyPolicy(policy: JSONObject) {
            revision = policy.optString("revision").takeIf { it.isNotBlank() }
            capacity = policy.optInt("capacity", 2).coerceIn(1, 5)
            groupEnabled = policy.optBoolean("groupEnabled", true)
            groupMaximum = policy.optInt("maxGroupSize", 5).coerceIn(1, 5)
            loaded = revision != null
            dirty = false
        }

        LaunchedEffect(reload) {
            busy = true
            try {
                applyPolicy(withContext(Dispatchers.IO) { api.call("adminCapacityConfig", JSONArray()) })
                status = ""
            } catch (error: kotlinx.coroutines.CancellationException) {
                throw error
            } catch (error: Exception) {
                revision = null
                status = "Chưa tải được sức chứa. Hãy thử tải lại."
            } finally {
                busy = false
            }
        }

        if (!loaded) return
        SettingsGroup(p, "Sức chứa & đặt lịch nhóm") {
            val editable = !busy && revision != null
            Text("Số người phục vụ cùng lúc", color = p.ink)
            Row(Modifier.horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                (1..5).forEach { count ->
                    FilterChip(selected = capacity == count, enabled = editable,
                        onClick = { capacity = count; dirty = true }, label = { Text(count.toString()) })
                }
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Cho khách đặt lịch nhóm", Modifier.weight(1f), color = p.ink)
                Switch(checked = groupEnabled, enabled = editable,
                    onCheckedChange = { groupEnabled = it; dirty = true })
            }
            if (groupEnabled) {
                Text("Số khách tối đa trong một lịch", color = p.ink)
                Row(Modifier.horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    (1..5).forEach { count ->
                        FilterChip(selected = groupMaximum == count, enabled = editable,
                            onClick = { groupMaximum = count; dirty = true }, label = { Text(count.toString()) })
                    }
                }
            }
            Button(enabled = editable && dirty, onClick = {
                val expected = revision ?: return@Button
                val args = JSONArray().put(JSONObject().put("revision", expected)
                    .put("capacity", capacity).put("groupEnabled", groupEnabled).put("maxGroupSize", groupMaximum))
                busy = true
                scope.launch {
                    try {
                        applyPolicy(withContext(Dispatchers.IO) { api.call("adminSetCapacityConfig", args) })
                        status = "Đã lưu $capacity người cùng lúc."
                    } catch (error: kotlinx.coroutines.CancellationException) {
                        throw error
                    } catch (error: Exception) {
                        revision = null
                        status = "Chưa xác nhận được thay đổi. Hãy tải lại trước khi lưu tiếp."
                    } finally {
                        busy = false
                    }
                }
            }) { Text("Lưu thay đổi") }
            OutlinedButton(enabled = !busy, onClick = { reload++ }) { Text("Tải lại cài đặt") }
            if (status.isNotEmpty()) Text(status, color = p.secondary)
        }
    }

    @Composable
    private fun SettingsGroup(p: Palette, title: String, content: @Composable ColumnScope.() -> Unit) {
        VIPPanel(p) {
            SectionTitle(p, title)
            Spacer(Modifier.height(8.dp))
            HorizontalDivider(color = p.border)
            Spacer(Modifier.height(10.dp))
            content()
        }
    }

    @Composable
    private fun ThemePreview(p: Palette) {
        Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(p.paper)
            .border(1.dp, p.champagne.copy(alpha = .5f), RoundedCornerShape(18.dp)).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row {
                Column {
                    Text("HOUSE NAIL", fontSize = 10.sp, letterSpacing = 3.sp, color = p.ink)
                    Text("Luxury Manager", fontFamily = FontFamily.Serif, fontSize = 20.sp, fontWeight = FontWeight.Bold, color = p.ink)
                }
                Spacer(Modifier.weight(1f)); Icon(Icons.Default.WorkspacePremium, null, tint = p.champagne)
            }
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                listOf("Lịch hẹn" to "12", "Hoàn thành" to "08").forEach { (label, count) ->
                    Column(Modifier.weight(1f).clip(RoundedCornerShape(14.dp)).background(p.surface).padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(7.dp)) {
                        Icon(if (label == "Lịch hẹn") Icons.Default.CalendarMonth else Icons.Default.CheckCircle, null, tint = p.champagne)
                        Text(count, fontSize = 22.sp, fontWeight = FontWeight.Bold, color = p.ink)
                        Text(label, fontSize = 11.sp, color = p.ink)
                    }
                }
            }
            Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(p.surface).padding(12.dp),
                horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Text("Tổng quan", fontSize = 12.sp, color = p.ink)
                Icon(Icons.Default.QrCodeScanner, null, tint = p.ink, modifier = Modifier.size(18.dp))
                Icon(Icons.Default.Groups, null, tint = p.ink, modifier = Modifier.size(18.dp))
            }
        }
    }

    @Composable
    private fun SettingsDestination(p: Palette, title: String, subtitle: String, symbol: ImageVector, onClick: () -> Unit) {
        Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(p.surface)
            .border(1.dp, p.accent.copy(alpha = .13f), RoundedCornerShape(18.dp)).clickable(onClick = onClick).padding(16.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Box(Modifier.size(42.dp).clip(RoundedCornerShape(12.dp)).background(p.accent.copy(alpha = .10f)), contentAlignment = Alignment.Center) {
                Icon(symbol, null, tint = p.accent, modifier = Modifier.size(23.dp))
            }
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(title, fontSize = 16.sp, fontWeight = FontWeight.SemiBold, color = p.ink)
                Text(subtitle, fontSize = 12.sp, color = p.secondary)
            }
            Icon(Icons.Default.ChevronRight, null, tint = p.secondary, modifier = Modifier.size(18.dp))
        }
    }

    @Composable
    private fun SettingsLink(p: Palette, title: String, symbol: ImageVector, onClick: () -> Unit) {
        Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).clickable(onClick = onClick).padding(vertical = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(symbol, null, tint = p.accent, modifier = Modifier.size(20.dp))
            Text(title, color = p.ink, fontSize = 14.sp, modifier = Modifier.weight(1f))
            Icon(Icons.Default.ChevronRight, null, tint = p.secondary, modifier = Modifier.size(16.dp))
        }
    }

    @Composable
    private fun VIPMemberCard(p: Palette, card: JSONObject) {
        val midnight=Color(0xFF0E131A)
        val gold=Color(0xFFE0BD7D)
        val cardId=card.optString("cardId")
        val issueDate = remember(card.optString("createdAt")) {
            runCatching {
                Instant.parse(card.optString("createdAt")).atZone(zone)
                    .format(DateTimeFormatter.ofPattern("HH:mm dd/MM/yyyy", Locale.forLanguageTag("vi-VN")))
            }.getOrNull()
        }
        val code=card.opt("digitalQr") as? String
        val matrix=R96MemberQrPolicy.matrix(card)
        val qr=remember(cardId,card.optString("createdAt"),code,matrix) {
            runCatching {
                if(!R96MemberQrPolicy.validCode(code))return@runCatching null
                if(matrix!=null){
                    val step=4
                    val side=(matrix.size+8)*step
                    val pixels=IntArray(side*side){android.graphics.Color.WHITE}
                    matrix.forEachIndexed{y,row->row.forEachIndexed{x,value->
                        if(value=='1')for(dy in 0 until step)for(dx in 0 until step)
                            pixels[((y+4)*step+dy)*side+(x+4)*step+dx]=android.graphics.Color.BLACK
                    }}
                    Bitmap.createBitmap(pixels,side,side,Bitmap.Config.ARGB_8888)
                }else{
                    val payload=android.net.Uri.parse("https://housenail.sk/admin.html").buildUpon()
                        .appendQueryParameter("tab","loyalty").appendQueryParameter("memberPhone",code!!).build().toString()
                    val hints=mapOf(com.google.zxing.EncodeHintType.ERROR_CORRECTION to com.google.zxing.qrcode.decoder.ErrorCorrectionLevel.M)
                    val bits=QRCodeWriter().encode(payload,BarcodeFormat.QR_CODE,256,256,hints)
                    val pixels=IntArray(256*256){i->if(bits[i%256,i/256])android.graphics.Color.BLACK else android.graphics.Color.WHITE}
                    Bitmap.createBitmap(pixels,256,256,Bitmap.Config.ARGB_8888)
                }
            }.getOrNull()
        }
        Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(24.dp))
            .background(Brush.linearGradient(listOf(midnight,Color(0xFF273342))))
            .border(.8.dp,gold.copy(alpha=.45f),RoundedCornerShape(24.dp))
            .padding(20.dp),verticalArrangement=Arrangement.spacedBy(17.dp)) {
            Row {
                Column(Modifier.weight(1f)) {
                    Text("HOUSE NAIL",fontFamily=FontFamily.Serif,fontSize=21.sp,
                        letterSpacing=4.sp,color=Color.White)
                    Text("PRIVATE MEMBERSHIP",fontSize=9.sp,letterSpacing=3.sp,color=gold)
                }
                Column(horizontalAlignment=Alignment.End) {
                    Icon(Icons.Default.AutoAwesome,null,tint=gold)
                    Text(tierTitle(effectiveTier(card)).uppercase(),fontSize=11.sp,
                        fontWeight=FontWeight.Bold,letterSpacing=2.sp,color=gold)
                }
            }
            HorizontalDivider(color=gold.copy(alpha=.45f))
            Row(verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(10.dp)) {
                Column(Modifier.weight(1f),verticalArrangement=Arrangement.spacedBy(9.dp)) {
                    Text("THÀNH VIÊN",color=gold,letterSpacing=2.sp,fontSize=9.sp)
                    Text(card.optString("name","Khách hàng"),color=Color.White,
                        fontSize=23.sp,fontFamily=FontFamily.Serif,fontWeight=FontWeight.Medium)
                    Text("SỐ ĐIỆN THOẠI",color=gold,letterSpacing=2.sp,fontSize=9.sp)
                    Text(memberContactText(card),color=Color.White.copy(alpha=.85f),fontSize=12.sp,maxLines=2)
                    if (issueDate != null) Text("Ngày giờ cấp thẻ: " + issueDate,
                        color = Color.White.copy(alpha = .75f), fontSize = 11.sp)
                }
                if(qr!=null) Box(Modifier.size(112.dp).clip(RoundedCornerShape(12.dp))
                    .background(Color.White).padding(7.dp),contentAlignment=Alignment.Center) {
                    Image(qr.asImageBitmap(),"QR thẻ khách HouseNail",Modifier.fillMaxSize())
                } else Box(Modifier.size(112.dp),contentAlignment=Alignment.Center){
                    Text("QR chưa xác minh",color=gold,fontSize=11.sp)
                }
            }
            HorizontalDivider(color=gold.copy(alpha=.45f))
            Row(verticalAlignment=Alignment.CenterVertically) {
                Text("Hành trình thưởng",color=Color.White,fontSize=12.sp,modifier=Modifier.weight(1f))
                Text(card.optInt("cycleVisits").toString()+"/6",color=gold,fontWeight=FontWeight.Bold)
            }
            LinearProgressIndicator(progress={card.optInt("cycleVisits").coerceIn(0,6)/6f},
                modifier=Modifier.fillMaxWidth(),color=gold,trackColor=Color.White.copy(alpha=.18f))
            Text("Tổng "+card.optInt("totalVisits")+" lượt · Đã dùng "+
                card.optInt("rewardsRedeemed")+" ưu đãi",fontSize=11.sp,color=Color.White.copy(alpha=.75f))
        }
    }

    private fun setTheme(value: String) {
        val validated = R93ParityPolicy.managerTheme(value)
        themeName = validated
        getSharedPreferences("housenail_v10", MODE_PRIVATE).edit().putString("theme", validated).apply()
    }

    private fun logout() {
        if(!authenticated) return
        retrySessionWhenOnline=false
        offlineCandidate=null;offlineAccess=null
        sessionCheckGeneration++
        r93Session = UUID.randomUUID().toString()
        feedbackMessage=null
        feedbackSession=null
        authenticated = false
        actionLoading = true
        lifecycleScope.launch(Dispatchers.IO) {
            BookingAlerts.unregisterBeforeLogout(this@MainActivity)
            api.logoutOwnerSession()
            withContext(Dispatchers.Main) {
                authenticated = false
                actionLoading = false
                openLogin()
            }
        }
    }

    @Composable
    private fun R105FeedbackDialog(p: Palette, message: String, dismiss: () -> Unit) {
        val kind=R105FeedbackKind.classify(message)
        val tint=when(kind){
            R105FeedbackKind.Success,R105FeedbackKind.Information->p.accent
            R105FeedbackKind.Warning->Color(0xFFB77924)
            R105FeedbackKind.Error->MaterialTheme.colorScheme.error
        }
        val symbol=when(kind){
            R105FeedbackKind.Success->Icons.Default.CheckCircle
            R105FeedbackKind.Information->Icons.Default.Info
            R105FeedbackKind.Warning->Icons.Default.Warning
            R105FeedbackKind.Error->Icons.Default.Error
        }
        Dialog(onDismissRequest=dismiss){
            Surface(shape=RoundedCornerShape(22.dp),color=p.surface,contentColor=p.ink,
                shadowElevation=12.dp,modifier=Modifier.fillMaxWidth().widthIn(max=480.dp)){
                Column(Modifier.padding(16.dp),verticalArrangement=Arrangement.spacedBy(12.dp)){
                    Row(verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(10.dp)){
                        Box(Modifier.size(42.dp).clip(RoundedCornerShape(14.dp)).background(tint.copy(alpha=0.10f)),contentAlignment=Alignment.Center){
                            Icon(symbol,null,tint=tint,modifier=Modifier.size(22.dp))
                        }
                        Text(kind.label,fontWeight=FontWeight.SemiBold,fontSize=17.sp,color=p.ink,modifier=Modifier.weight(1f))
                        IconButton(onClick=dismiss){Icon(Icons.Default.Close,"Đóng thông báo",tint=p.secondary)}
                    }
                    Column(Modifier.fillMaxWidth().heightIn(max=220.dp).verticalScroll(rememberScrollState())){
                        SelectionContainer{Text(message,fontSize=15.sp,lineHeight=22.sp,color=p.ink)}
                    }
                    Button(onClick=dismiss,modifier=Modifier.fillMaxWidth(),shape=RoundedCornerShape(12.dp),
                        colors=ButtonDefaults.buttonColors(containerColor=p.accent)){
                        Text("Đóng",fontWeight=FontWeight.SemiBold)
                    }
                }
            }
        }
    }

    private fun toast(text: String) {
        runOnUiThread {
            if(!isFinishing && !isDestroyed && !loginInFlight) {
                feedbackSession=r93Session
                feedbackMessage=text.take(1200)
            }
        }
    }
    private fun bookingCategory(b: JSONObject): String = R93ParityPolicy.category(b.optString("status"),
        if(b.isNull("attendanceOutcome"))null else b.optString("attendanceOutcome"),
        if(b.isNull("serviceStage"))null else b.optString("serviceStage"))
    private fun matchesCalendarFilter(b: JSONObject, filter: String): Boolean =
        R93ParityPolicy.matches(bookingCategory(b),filter,b.optString("date"),b.optString("time"),b.optString("endTime"),LocalDateTime.now(zone))
    private fun bookingSourceLabel(b: JSONObject): String = when (b.optString("bookingSource").lowercase()) {
        "phone" -> "Điện thoại"
        "online" -> "Đặt trực tuyến"
        "website", "web" -> "Website"
        "app", "ios", "android", "customer_app" -> "Ứng dụng"
        "admin", "staff" -> "Admin / nhân viên"
        else -> "Nguồn chưa rõ"
    }
    private fun JSONObject.cancelled() = optString("status").lowercase() in listOf("cancelled", "canceled")
    private fun JSONObject.completed() = optString("status") == "completed"
    private fun JSONObject.noShow() = optString("attendanceOutcome") == "no_show" || optString("status").lowercase() == "no_show"
    private fun displayName(b: JSONObject) = b.optString("name").trim().ifBlank { "Khách hàng" }

    private fun durationMinutes(b: JSONObject): Int = try {
        Duration.between(LocalTime.parse(b.optString("time")), LocalTime.parse(b.optString("endTime"))).toMinutes().toInt().coerceAtLeast(0)
    } catch (_: Exception) { 0 }

    private fun tierTitle(value: String) = when (value) {
        "silver" -> "Trung bình"
        "gold" -> "Cao"
        "vip" -> "VIP"
        else -> "Thường"
    }

    private fun memberIdentifier(input: String): String? {
        val value = input.trim()
        val opaque = Regex("HNP?[A-F0-9]{32}")
        if (opaque.matches(value)) return value
        if (!value.contains("://")) return normalizePhone(value)
        val uri = runCatching { android.net.Uri.parse(value) }.getOrNull() ?: return null
        if (!uri.scheme.equals("https", true) || !uri.host.equals("housenail.sk", true) ||
            uri.userInfo != null || (uri.port != -1 && uri.port != 443) || uri.fragment != null) return null
        return when (uri.path) {
            "/loyalty", "/loyalty.html" -> uri.getQueryParameters("card").singleOrNull()?.takeIf(opaque::matches)
            "/admin", "/admin.html" -> uri.getQueryParameters("memberPhone").singleOrNull()?.let {
                if (opaque.matches(it)) it else if (!it.contains("://")) normalizePhone(it) else null
            }
            else -> null
        }
    }

    private fun normalizePhone(input: String): String? {
        var text = input.trim()
        if(text.isEmpty()) return null
        if(text.contains("://")) {
            val uri = runCatching { android.net.Uri.parse(text) }.getOrNull() ?: return null
            if(!uri.scheme.equals("https",true) || !uri.host.equals("housenail.sk",true) ||
                uri.userInfo != null || (uri.port != -1 && uri.port != 443) ||
                uri.path !in listOf("/admin.html","/admin")) return null
            val parts = uri.queryParameterNames
            if("memberPhone" !in parts) return null
            val values = uri.getQueryParameters("memberPhone")
            if(values.size != 1) return null
            text = values[0]
        }
        if(!text.matches(Regex("^[+0-9() .-]+$"))) return null
        var digits = text.filter { it in '0'..'9' }
        if(digits.startsWith("00421")) digits = "0" + digits.drop(5)
        else if(digits.startsWith("421")) digits = "0" + digits.drop(3)
        return digits.takeIf { it.length in 8..15 }
    }

    data class Palette(
        val paper: Color,
        val surface: Color,
        val ink: Color,
        val accent: Color,
        val champagne: Color,
        val secondary: Color,
        val border: Color
    )

    private fun palette(name: String): Palette {
        val paper: Color
        val surface: Color
        val ink: Color
        val accent: Color
        val metallic: Color
        when (name) {
            "obsidian" -> {
                paper = Color(.060f, .066f, .075f); surface = Color(.12f, .13f, .15f)
                ink = Color(.96f, .94f, .89f); accent = Color(.84f, .70f, .47f)
                metallic = Color(.84f, .69f, .44f)
            }
            "emerald" -> {
                paper = Color(.94f, .97f, .95f); surface = Color.White
                ink = Color(.11f, .32f, .27f); accent = Color(.06f, .32f, .24f)
                metallic = Color(.75f, .60f, .42f)
            }
            "pearl" -> {
                paper = Color(.995f, .978f, .976f); surface = Color.White
                ink = Color(.22f, .17f, .20f); accent = Color(.70f, .43f, .49f)
                metallic = Color(.79f, .63f, .55f)
            }
            else -> {
                paper = Color(.966f, .984f, .977f); surface = Color.White
                ink = Color(.11f, .32f, .27f); accent = Color(.14f, .44f, .34f)
                metallic = Color(.75f, .60f, .42f)
            }
        }
        return Palette(paper, surface, ink, accent, metallic, ink.copy(alpha = .75f), metallic.copy(alpha = .25f))
    }

    private fun Color.toArgbCompat() = AndroidColor.argb(
        (alpha * 255).toInt(), (red * 255).toInt(), (green * 255).toInt(), (blue * 255).toInt()
    )
}
