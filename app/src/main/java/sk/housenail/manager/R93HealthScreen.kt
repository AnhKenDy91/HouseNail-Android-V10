package sk.housenail.manager

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.time.Instant
import java.time.format.DateTimeFormatter

/** Read-only R92 health and integrity contract from the iOS reference.
 * No unavailable number is silently mapped to zero; no repair action is sent. */
internal object R93HealthPolicy {
    data class Check(val id:String,val status:String,val count:Int?,val truncated:Boolean){
        val title get()=titles[id]?:id
        val clearConfirmed get()=status=="clear"&&count==0&&!truncated
        val needsReview get()=status=="review"||(count?:0)>0
        val result get()=when{
            clearConfirmed->"Không phát hiện"
            status=="review"&&count!=null&&count>0->"Cần xem: "+count+(if(truncated)"+" else "")
            else->"Chưa xác minh"
        }
    }
    data class Audit(val checkedAt:String,val complete:Boolean,val requiresReview:Boolean,val checks:List<Check>){
        val reviewNeeded get()=requiresReview||checks.any{it.needsReview}
        val allChecksClear get()=complete&&!reviewNeeded&&checks.isNotEmpty()&&checks.all{it.clearConfirmed}
    }
    private val titles=mapOf("loyaltyBalance" to "Số dư tích điểm","activePaperIssuance" to "Phiên phát hành QR giấy",
        "duplicateActivePaper" to "QR giấy trùng","orphanBookingAccount" to "Liên kết lịch / tài khoản",
        "orphanPhoneAccount" to "Liên kết số điện thoại","ambiguousPhone" to "Số điện thoại trùng",
        "orphanCompletion" to "Lịch hoàn thành","contradictoryAttendance" to "Trạng thái đến làm",
        "orphanServiceLink" to "Liên kết lượt phục vụ","notificationPayload" to "Dữ liệu thông báo","invalidBooking" to "Ngày giờ lịch hẹn")
    private fun checkedCount(raw:Any?):Int{
        val value=raw as? Number?:error("Invalid health count")
        val n=value.toInt();require(value.toDouble()==n.toDouble()&&n>=0);return n
    }
    private fun JSONObject.integer(key:String):Int=checkedCount(get(key))
    private fun JSONObject.countReader():(String)->Any?={key->if(isNull(key))null else get(key)}
    // Validate the full R92 counter contract, including fields not currently
    // displayed by the APK. Missing legacy objects remain unknown, but an
    // object that is present must satisfy the same required counters as IPA.
    internal fun validateHealthCounters(
        performance:(String)->Any?,
        metrics:(String)->Any?,
        cache:(String)->Any?,
        queue:((String)->Any?)?,
        receipts:((String)->Any?)?
    ){
        fun validate(read:(String)->Any?,required:List<String>,optional:List<String> = emptyList()){
            required.forEach{checkedCount(read(it))}
            optional.forEach{read(it)?.let{value->checkedCount(value)}}
        }
        validate(performance,listOf("indexCount","indexExpected"))
        validate(metrics,listOf("windowMinutes","requests","serverErrors","slowRequests","overflow"),
            listOf("p50UpperMs","p95UpperMs"))
        validate(cache,emptyList(),listOf("entries","unexpired"))
        queue?.let{validate(it,listOf("pending","due","failed","uncertain"),listOf("oldestDueAgeSeconds"))}
        receipts?.let{validate(it,listOf("staleSending","uncertainReceipts","failedReceipts"),listOf("expiredLeases"))}
    }
    private fun JSONObject.flag(key:String)=get(key) as? Boolean?:error("Invalid health flag")
    private fun JSONObject.optionalInt(key:String):Int?=if(isNull(key))null else integer(key)
    private fun JSONObject.optionalTime(key:String):String?=if(isNull(key))null else getString(key)
    data class Health(val checkedAt:String,val sections:List<Section>)
    data class Section(val title:String,val rows:List<Pair<String,String>>,val note:String?=null)
    private fun ready(value:Boolean)=if(value)"Đã xác minh" else "Chưa sẵn sàng"
    internal fun configurationText(value:String?):String=when(value){
        "configured"->"Đã cấu hình"
        "not-configured"->"Chưa cấu hình"
        else->"Chưa xác minh"
    }
    internal fun databaseText(value:String?):String=if(value=="read-confirmed")"Đã đọc dữ liệu" else "Chưa xác minh"
    internal fun maintenanceText(state:String?,lastSuccessAt:String?):String{
        if(lastSuccessAt==null||runCatching{Instant.parse(lastSuccessAt)}.isFailure)return "Chưa xác minh"
        return when(state){
            "recent"->"Có lần chạy gần đây"
            "stale"->"Cần kiểm tra lịch chạy"
            else->"Chưa xác minh"
        }
    }
    private fun number(value:Int?)=value?.toString()?:"Chưa xác minh"
    private fun time(value:String?):String{
        if(value==null)return "Chưa xác minh"
        return runCatching{DateTimeFormatter.ofPattern("dd/MM/yyyy · HH:mm").withZone(R93ParityPolicy.salonZone)
            .format(Instant.parse(value))}.getOrDefault("Chưa xác minh")
    }
    fun health(j:JSONObject):Health{
        require(j.integer("protocol")==1&&j.getString("release")=="R92")
        val build=HNCoreReadPolicyR105.backendBuild(j.getString("release"),
            j.opt("backendBuild") as? String)
        val checked=j.getString("checkedAt");require(time(checked)!="Chưa xác minh")
        val perf=j.getJSONObject("performance")
        val history=j.getJSONObject("scopedHistory")
        val cache=j.getJSONObject("reportCache")
        val metrics=j.getJSONObject("metrics")
        val backup=j.getJSONObject("backup")
        require(metrics.getString("scope")=="worker-isolate")
        val queue=if(perf.isNull("queue"))null else perf.getJSONObject("queue")
        val receipts=if(j.isNull("notificationReceipts"))null else j.getJSONObject("notificationReceipts")
        validateHealthCounters(perf.countReader(),metrics.countReader(),cache.countReader(),
            queue?.countReader(),receipts?.countReader())
        history.flag("legacyFallback")
        j.flag("structuredLogsEnabled")
        val count=perf.integer("indexCount");val expected=perf.integer("indexExpected")
        val window=metrics.integer("windowMinutes")
        val diagnostics=j.optJSONObject("systemDiagnostics")?.takeIf{it.opt("protocol")==1}
        fun diagnostic(key:String):String?=diagnostics?.opt(key) as? String
        val maintenance=diagnostics?.optJSONObject("maintenance")
        val lastMaintenance=maintenance?.opt("lastSuccessAt") as? String
        return Health(checked,listOf(
            Section("Máy chủ và dữ liệu",listOf(
                "Backend" to build,"Phiên bản dữ liệu" to ready(perf.flag("versionReady")),
                "Chỉ mục R91" to "$count/$expected","Đồng bộ theo khách" to ready(history.flag("ready")),
                "Báo cáo lưu sẵn" to ready(cache.flag("ready")),
                "Bản tổng hợp còn hiệu lực" to number(cache.optionalInt("unexpired")),"Kiểm tra lúc" to time(checked))),
            Section("Kết nối và kênh thông báo",listOf(
                "D1" to databaseText(diagnostic("database")),
                "Realtime" to configurationText(diagnostic("realtime")),
                "Resend" to configurationText(diagnostic("resend")),
                "Telegram" to configurationText(diagnostic("telegram")),
                "APNs Manager" to configurationText(diagnostic("managerAPNs")),
                "APNs Customer" to configurationText(diagnostic("customerAPNs")),
                "FCM Customer" to configurationText(diagnostic("customerFCM")),
                "Marketing Android" to configurationText(diagnostic("marketingFCM")),
                "Nhận push trên thiết bị" to "Chưa xác minh"),
                "Đã cấu hình không chứng minh nhà cung cấp đã nhận hoặc gửi thông báo thành công."),
            Section("Bảo trì tự động",listOf(
                "Lịch chạy" to maintenanceText(maintenance?.opt("state") as? String,lastMaintenance),
                "Lần thành công gần nhất" to time(lastMaintenance)),
                "Theo kết quả kiểm tra gần nhất; không chứng minh mọi thông báo đã được giao."),
            Section("Thông báo",listOf(
                "Chờ xử lý" to number(queue?.integer("pending")),"Đến hạn" to number(queue?.integer("due")),
                "Tác vụ lỗi" to number(queue?.integer("failed")),"Tác vụ chưa rõ kết quả" to number(queue?.integer("uncertain")),
                "Biên nhận treo" to number(receipts?.integer("staleSending")),
                "Biên nhận chưa rõ" to number(receipts?.integer("uncertainReceipts")),
                "Biên nhận lỗi" to number(receipts?.integer("failedReceipts")),
                "Lease hết hạn" to number(receipts?.optionalInt("expiredLeases"))),
                "Tác vụ và biên nhận là hai loại số liệu, không cộng chung. Biên nhận không chứng minh thiết bị đã nhận thông báo; không tự gửi lại tác vụ chưa rõ kết quả."),
            Section("Hiệu năng · $window phút",listOf(
                "Yêu cầu" to number(metrics.integer("requests")),"Lỗi máy chủ" to number(metrics.integer("serverErrors")),
                "Yêu cầu ≥ 1 giây" to number(metrics.integer("slowRequests")),
                "P95 (cận trên)" to (metrics.optionalInt("p95UpperMs")?.let{"≤ $it ms"}?:"Chưa xác minh"),
                "Analytics" to if(j.flag("analyticsConfigured"))"Đã cấu hình" else "Chưa cấu hình"),
                "Chỉ số của một Worker isolate, không phải toàn bộ hệ thống hoặc tốc độ điện thoại."),
            Section("Sao lưu",listOf("Xuất dữ liệu nghiệp vụ" to time(backup.optionalTime("businessExportAt")),
                "Phục hồi D1 đầy đủ" to if(backup.flag("fullRestoreVerified"))"Đã xác minh" else "Chưa xác minh"),
                "Xuất dữ liệu không thay thế backup D1 đầy đủ. Cần thử phục hồi trên staging.")
        ))
    }
    fun audit(j:JSONObject):Audit{
        require(j.integer("protocol")==1&&j.flag("readOnly"))
        val a=j.getJSONArray("checks");require(a.length() in 1..100)
        val rows=List(a.length()){i->
            val row=a.getJSONObject(i)
            Check(row.getString("id"),row.getString("status"),row.optionalInt("count"),row.flag("truncated"))
        }
        require(rows.all{it.id.isNotBlank()}&&rows.map{it.id}.distinct().size==rows.size)
        val checked=j.getString("checkedAt");require(time(checked)!="Chưa xác minh")
        return Audit(time(checked),j.flag("complete"),j.flag("requiresReview"),rows)
    }
}
@Composable
internal fun R93HealthScreen(api:ApiClient,p:MainActivity.Palette,session:String,lifecycle:Lifecycle,onLogin:()->Unit){
    val scope=rememberCoroutineScope()
    val credential=remember(session){runCatching{HNNativeSession.current()}.getOrNull()}
    var health by remember(session){mutableStateOf<R93HealthPolicy.Health?>(null)}
    var audit by remember(session){mutableStateOf<R93HealthPolicy.Audit?>(null)}
    var busy by remember(session){mutableStateOf(false)}
    var generation by remember(session){mutableStateOf(0L)}
    var healthCurrent by remember(session){mutableStateOf(false)}
    var auditCurrent by remember(session){mutableStateOf(false)}
    var healthReceipt by remember(session){mutableStateOf(0L)}
    var auditReceipt by remember(session){mutableStateOf(0L)}
    var pending by remember(session){mutableStateOf<kotlinx.coroutines.Job?>(null)}
    var error by remember(session){mutableStateOf<String?>(null)}
    var active by remember(session){mutableStateOf(lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED))}
    fun load(auditOnly:Boolean){
        val ticket=credential?:return
        if(!active||busy||!HNNativeSession.isCurrent(ticket))return
        val request=++generation
        busy=true;error=null
        if(auditOnly)auditCurrent=false else healthCurrent=false
        pending=scope.launch{
            try{
                val data=withContext(Dispatchers.IO){
                    val identity=api.verifiedSessionScope()
                    check(identity.startsWith("owner\n")&&HNNativeSession.isCurrent(ticket))
                    val raw=api.callForSession(ticket,if(auditOnly)"adminIntegrityAudit" else "adminSystemHealth",org.json.JSONArray())
                    val verified=if(auditOnly)R93HealthPolicy.audit(raw) else R93HealthPolicy.health(raw)
                    check(HNNativeSession.isCurrent(ticket)&&api.verifiedSessionScope()==identity)
                    verified
                }
                check(HNNativeSession.isCurrent(ticket))
                if(active&&request==generation)when(data){
                    is R93HealthPolicy.Audit->{audit=data;auditCurrent=true;auditReceipt++}
                    is R93HealthPolicy.Health->{health=data;healthCurrent=true;healthReceipt++}
                }
            }catch(e:CancellationException){throw e}
            catch(e:ApiClient.AuthException){if(active&&request==generation)onLogin()}
            catch(_:Exception){if(active&&request==generation)error="Chưa đọc được trạng thái. Kiểm tra kết nối và phiên bản backend."}
            finally{if(request==generation){busy=false;pending=null}}
        }
    }
    DisposableEffect(lifecycle,session){
        val observer=LifecycleEventObserver{_,event->when(event){
            Lifecycle.Event.ON_RESUME->active=true
            Lifecycle.Event.ON_PAUSE,Lifecycle.Event.ON_STOP->{
                active=false;generation++;pending?.cancel();pending=null;busy=false
                healthCurrent=false;auditCurrent=false;health=null;audit=null
            }
            else->Unit
        }}
        lifecycle.addObserver(observer);onDispose{
            lifecycle.removeObserver(observer);generation++;pending?.cancel();pending=null
        }
    }
    // Expire the label without automatically sending a new API request.
    LaunchedEffect(session,healthReceipt){
        if(healthCurrent){delay(300_000L);healthCurrent=false}
    }
    LaunchedEffect(session,auditReceipt){
        if(auditCurrent){delay(300_000L);auditCurrent=false}
    }
    LaunchedEffect(session,active){if(active&&!busy)load(false)}
    LazyColumn(contentPadding=PaddingValues(16.dp),verticalArrangement=Arrangement.spacedBy(12.dp)){
        item{
            Text("Sức khỏe hệ thống",fontSize=24.sp,fontWeight=FontWeight.SemiBold,color=p.ink)
            Text("Chỉ chủ tiệm · Kiểm tra trạng thái thực từ máy chủ",fontSize=13.sp,color=p.secondary)
            R93HealthRow(p,"Manager APK",BuildConfig.VERSION_NAME+" ("+BuildConfig.VERSION_CODE+")")
            if(health!=null&&!healthCurrent)Text("Kết quả lần trước · chưa xác minh lại",fontSize=12.sp,color=p.secondary)
            if(busy)LinearProgressIndicator(Modifier.fillMaxWidth())
            error?.let{Text(it,color=MaterialTheme.colorScheme.error,fontSize=13.sp)}
            Button(onClick={load(false)},enabled=active&&!busy,modifier=Modifier.fillMaxWidth()){Text("Cập nhật trạng thái")}
            if(health==null&&!busy)Text("Chưa có kết quả xác minh từ máy chủ.",fontSize=12.sp,color=p.secondary)
        }
        health?.sections?.forEach{section->
            item{R93HealthSection(p,section.title,section.rows,section.note)}
        }
        item{
            val a=audit
            Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(p.surface).padding(14.dp),verticalArrangement=Arrangement.spacedBy(8.dp)){
                Text("Toàn vẹn dữ liệu",fontWeight=FontWeight.Bold,color=p.ink)
                if(a!=null){
                    if(!auditCurrent)Text("Kết quả kiểm tra lần trước",fontSize=12.sp,color=p.secondary)
                    Text(if(a.reviewNeeded)"Có dữ liệu cần đối chiếu." else if(a.allChecksClear)"Không phát hiện bất thường theo quy tắc đã chạy." else "Một số quy tắc chưa kiểm tra được.",fontSize=13.sp,color=p.secondary)
                    a.checks.forEach{check->R93HealthRow(p,check.title,check.result)}
                    R93HealthRow(p,"Kiểm tra lúc",a.checkedAt)
                }
                OutlinedButton(onClick={load(true)},enabled=active&&!busy,modifier=Modifier.fillMaxWidth()){Text("Kiểm tra dữ liệu")}
                Text("Chỉ đọc, không tự sửa hoặc xóa dữ liệu.",fontSize=12.sp,color=p.secondary)
            }
        }
    }
}
@Composable private fun R93HealthSection(p:MainActivity.Palette,title:String,rows:List<Pair<String,String>>,note:String?){
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(p.surface).padding(14.dp),verticalArrangement=Arrangement.spacedBy(8.dp)){
        Text(title,fontWeight=FontWeight.Bold,color=p.ink)
        rows.forEach{(key,value)->R93HealthRow(p,key,value)}
        note?.let{Text(it,fontSize=12.sp,color=p.secondary)}
    }
}
@Composable private fun R93HealthRow(p:MainActivity.Palette,key:String,value:String){
    Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(12.dp),verticalAlignment=Alignment.CenterVertically){
        Text(key,color=p.secondary,fontSize=13.sp,modifier=Modifier.weight(1f))
        Text(value,color=p.ink,fontSize=13.sp,fontWeight=FontWeight.SemiBold,modifier=Modifier.weight(1f))
    }
}
