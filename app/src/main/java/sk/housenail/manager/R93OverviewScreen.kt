@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
package sk.housenail.manager

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter

/** R93 owner home read-only analytics; deliberately not an authority for edits. */
@Composable
internal fun R93OwnerOverview(
    reader: R93ReportReader, p: MainActivity.Palette, lifecycle: Lifecycle,
    session: String, onDetails: (String,LocalDate)->Unit, onLogin: ()->Unit
) {
    var period by remember(session) { mutableStateOf("Tháng") }
    var anchor by remember(session) { mutableStateOf(LocalDate.now(R93ParityPolicy.salonZone)) }
    val range=R93ParityPolicy.range(period,anchor)
    var entry by remember(session,range) { mutableStateOf<R93ReportReader.Entry?>(null) }
    var previous by remember(session,range) { mutableStateOf<Pair<R93ParityPolicy.Comparison,Int>?>(null) }
    var usage by remember(session) { mutableStateOf<R93ParityPolicy.Usage?>(null) }
    var usageFresh by remember(session) { mutableStateOf(false) }
    var busy by remember(session,range) { mutableStateOf(false) }
    var error by remember(session,range) { mutableStateOf<String?>(null) }
    var refresh by remember(session) { mutableIntStateOf(0) }
    var list by remember(session,range) { mutableStateOf<Pair<String,List<JSONObject>>?>(null) }
    var showUsage by remember(session) { mutableStateOf(false) }
    val gold=Color(0xFFE0CCA0)
    val today=LocalDate.now(R93ParityPolicy.salonZone)
    LaunchedEffect(session,period,range,refresh) {
        var forceNext=refresh>0
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            while(true) {
                busy=true
                try {
                    val value=withContext(Dispatchers.IO){ reader.read(range,force=forceNext) }
                    forceNext=false
                    if(entry?.version!=value.version||entry?.range!=value.range)entry=value
                    error=null
                    val comparison=R93ParityPolicy.comparison(period,anchor,LocalDate.now(R93ParityPolicy.salonZone))
                    if(previous?.first!=comparison)previous=null
                    if(comparison!=null) {
                        try {
                            val count=withContext(Dispatchers.IO){ reader.previous(comparison.previous) }
                            previous=comparison to count
                        } catch(e:CancellationException){throw e}
                        catch(e:ApiClient.AuthException){onLogin(); return@repeatOnLifecycle}
                        catch(e:Exception){if(e !is java.io.IOException)previous=null}
                    }
                    try {
                        usage=withContext(Dispatchers.IO){reader.usage()}
                        usageFresh=true
                    } catch(e:CancellationException){throw e}
                    catch(e:ApiClient.AuthException){onLogin(); return@repeatOnLifecycle}
                    catch(e:Exception){usageFresh=false;if(e !is java.io.IOException)usage=null}
                } catch(e:CancellationException){throw e}
                catch(e:ApiClient.AuthException){entry=null; usage=null; onLogin(); return@repeatOnLifecycle}
                catch(e:Exception){
                    if(e !is java.io.IOException){entry=null;usage=null;previous=null;list=null}
                    error="Chưa xác minh được báo cáo. Hãy đồng bộ lại.";usageFresh=false
                }
                finally {busy=false}
                delay(if(error==null) 60_000L else 15_000L)
            }
        }
    }
    Column(verticalArrangement=Arrangement.spacedBy(10.dp)) {
        Row(verticalAlignment=Alignment.CenterVertically) {
            Text("Tổng quan báo cáo", fontSize=19.sp,fontWeight=FontWeight.SemiBold,color=p.ink,modifier=Modifier.weight(1f))
            TextButton(onClick={onDetails(period,anchor)}){Text("Chi tiết",color=p.accent)}
        }
        Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(15.dp)).background(p.surface).padding(10.dp),
            verticalArrangement=Arrangement.spacedBy(5.dp)) {
            Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(4.dp)) {
                R93ParityPolicy.periods.forEach{item->
                    FilterChip(selected=period==item,onClick={period=item},label={Text(item,fontSize=11.sp,maxLines=1)},
                        modifier=Modifier.weight(1f))
                }
            }
            Row(verticalAlignment=Alignment.CenterVertically) {
                IconButton(onClick={anchor=R93ParityPolicy.shift(period,anchor,-1)}) { Icon(Icons.Default.ChevronLeft,"Kỳ trước",tint=p.accent) }
                Text(range.from.format(r93Date)+(if(range.from==range.to) "" else " – "+range.to.format(r93Date)),
                    color=p.ink,fontSize=12.sp,fontWeight=FontWeight.SemiBold,modifier=Modifier.weight(1f))
                IconButton(onClick={anchor=R93ParityPolicy.shift(period,anchor,1)}){Icon(Icons.Default.ChevronRight,"Kỳ sau",tint=p.accent)}
                TextButton(onClick={anchor=today}) {Text("Hiện tại",fontSize=11.sp,color=p.accent)}
            }
        }
        val value=entry
        if(value==null) {
            Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(p.surface).padding(14.dp)) {
                if(busy) LinearProgressIndicator(Modifier.fillMaxWidth())
                Text(if(busy) "Đang tải báo cáo…" else "Chưa có báo cáo đã xác minh cho kỳ này.",color=p.ink)
                Text("Chưa có dữ liệu không đồng nghĩa với 0 lượt.",fontSize=12.sp,color=p.secondary)
            }
        } else {
            val via=value.visits.filter{it.optString("source")=="booking"}
            val direct=value.visits.filter{it.optString("source")!="booking"}
            val comparison=previous
            val change=comparison?.let{(c,n)->c.label(value.visits.count{c.current.contains(it.optString("date"))},n)}
            Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(20.dp)).background(
                Brush.linearGradient(listOf(Color(0xFF144A38),Color(0xFF29664F)))).padding(15.dp),
                verticalArrangement=Arrangement.spacedBy(10.dp)) {
                Text("KẾT QUẢ KINH DOANH",fontWeight=FontWeight.Bold,fontSize=11.sp,letterSpacing=1.sp,color=gold)
                Column(Modifier.fillMaxWidth().clickable{list="Tổng lượt phục vụ" to value.visits}) {
                    Text(value.visits.size.toString(),fontSize=38.sp,fontWeight=FontWeight.Bold,color=Color.White)
                    Text("Tổng lượt phục vụ",fontSize=14.sp,color=Color.White)
                }
                Text(change ?: "Chưa có số liệu kỳ trước",fontSize=12.sp,color=Color.White.copy(alpha=.85f))
                LinearProgressIndicator(progress={if(value.visits.isEmpty()) 0f else via.size.toFloat()/value.visits.size},
                    modifier=Modifier.fillMaxWidth().height(7.dp),color=gold,trackColor=Color(0xFF80B5A3))
                Row(horizontalArrangement=Arrangement.spacedBy(12.dp)) {
                    listOf("Qua đặt lịch" to via,"Đến trực tiếp" to direct).forEach{(title,rows)->
                        Column(Modifier.weight(1f).clickable{list=title to rows}) {
                            Text(rows.size.toString(),color=gold,fontSize=22.sp,fontWeight=FontWeight.Bold)
                            Text(title,color=Color.White,fontSize=12.sp)
                        }
                    }
                }
            }
            Text("Khách hàng",fontWeight=FontWeight.SemiBold,color=p.ink)
            Row(horizontalArrangement=Arrangement.spacedBy(8.dp)) {
                R93Metric(p,"Khách mới qua lịch",value.newContacts?.size,Modifier.weight(1f),value.newContacts!=null){list="Khách mới qua lịch" to value.newContacts.orEmpty()}
                R93Metric(p,"Khách quay lại qua lịch",value.returningContacts?.size,Modifier.weight(1f),value.returningContacts!=null){list="Khách quay lại qua lịch" to value.returningContacts.orEmpty()}
            }
            Row(horizontalArrangement=Arrangement.spacedBy(8.dp)) {
                R93Metric(p,"Thẻ tích điểm mới",value.cards?.size,Modifier.weight(1f),value.cards!=null){list="Thẻ tích điểm mới" to value.cards.orEmpty()}
                R93Metric(p,"Tài khoản dùng app",usage?.appAccounts,Modifier.weight(1f),true){showUsage=true}
            }
            Text("Khách mới/quay lại tính theo lịch đã hoàn thành và số điện thoại xác định. Tài khoản app tính tại thời điểm kiểm tra, không phải lượt tải.",color=p.secondary,fontSize=11.sp)
            Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(p.surface).padding(12.dp)) {
                Text("Nguồn đặt lịch",fontWeight=FontWeight.SemiBold,color=p.ink)
                listOf("App khách" to value.sources.app,"Website" to value.sources.web,
                    "Điện thoại / quản lý" to value.sources.management,"Chưa xác định nguồn" to value.sources.unknown).forEach{(title,ids)->
                    val wanted=ids.toSet()
                    Row(Modifier.fillMaxWidth().clickable{list=title to value.bookings.filter{it.optString("id") in wanted}}.heightIn(min=38.dp),verticalAlignment=Alignment.CenterVertically){
                        Text(title,modifier=Modifier.weight(1f),color=p.ink,fontSize=13.sp)
                        Text(ids.size.toString(),fontWeight=FontWeight.SemiBold,color=p.ink)
                        Icon(Icons.Default.ChevronRight,null,tint=p.secondary)
                    }
                }
                Text("Theo ngày hẹn trong kỳ · gồm cả lịch hủy",fontSize=11.sp,color=p.secondary)
            }
            val now=LocalDateTime.now(R93ParityPolicy.salonZone)
            val remaining=value.bookings.filter{R93ParityPolicy.matches(R93ReportReader.category(it),"Lịch còn lại",
                it.optString("date"),it.optString("time"),it.optString("endTime"),now)}
            R93Metric(p,"Lịch còn lại trong kỳ",remaining.size,Modifier.fillMaxWidth(),true){list="Lịch còn lại trong kỳ" to remaining}
        }
        Row(verticalAlignment=Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(if(value==null) "Chưa xác minh báo cáo" else if(error!=null || busy) "Bản xác nhận trước · chỉ xem" else "Đã xác minh báo cáo",color=p.secondary,fontSize=12.sp)
                error?.let{Text(it,color=p.secondary,fontSize=11.sp)}
            }
            IconButton(onClick={refresh++},enabled=!busy){Icon(Icons.Default.Refresh,"Đồng bộ tổng quan",tint=p.accent)}
        }
        list?.let{(title,rows)->R93RowsDialog(title,rows,p){list=null}}
        if(showUsage) AlertDialog(onDismissRequest={showUsage=false},title={Text("Khách dùng app")},
            text={
                Column(Modifier.verticalScroll(rememberScrollState()),verticalArrangement=Arrangement.spacedBy(8.dp)){
                    Text("Tài khoản có phiên iOS hoặc Android còn hiệu lực",color=p.secondary)
                    val u=usage
                    listOf("Tổng tài khoản khách" to u?.totalAccounts,"Tài khoản dùng app" to u?.appAccounts,
                        "iPhone / iPad" to u?.iosAccounts,"Android" to u?.androidAccounts,
                        "Hoạt động 30 ngày" to u?.recentAppAccounts,"Website" to u?.webAccounts,
                        "Cả app và web" to u?.bothAccounts,"Chưa phân loại" to u?.unclassifiedAccounts).forEach{(label,n)->
                        Row{Text(label,Modifier.weight(1f));Text(n?.toString()?:"—",fontWeight=FontWeight.Bold)}
                    }
                    Text(if(usageFresh) "Đã xác minh" else "Chưa xác minh mới · không phải lượt tải",fontSize=12.sp,color=p.secondary)
                }
            },confirmButton={TextButton(onClick={showUsage=false}){Text("Đóng")}})
    }
}
private val r93Date=DateTimeFormatter.ofPattern("dd/MM/yyyy")
@Composable
internal fun R108CustomerUsageReport(reader:R93ReportReader,p:MainActivity.Palette,lifecycle:Lifecycle,
    session:String,online:Boolean,connectionEpoch:Long,eventRevision:Long,onLogin:()->Unit) {
    var usage by remember(session){mutableStateOf<R93ParityPolicy.Usage?>(null)}
    var verifiedTicket by remember(session){mutableStateOf<HNNativeSession.Ticket?>(null)}
    var confirmedEpoch by remember(session){mutableLongStateOf(-1L)}
    var confirmedRevision by remember(session){mutableLongStateOf(-1L)}
    var checkedAt by remember(session){mutableLongStateOf(-1L)}
    var clock by remember(session){mutableLongStateOf(android.os.SystemClock.elapsedRealtime())}
    var failed by remember(session){mutableStateOf(false)}
    var busy by remember(session){mutableStateOf(false)}
    var refresh by remember(session){mutableIntStateOf(0)}
    var platformList by remember(session) { mutableStateOf<String?>(null) }
    val latestRevision by rememberUpdatedState(eventRevision)
    LaunchedEffect(session,online,connectionEpoch,refresh){
        if(!online){busy=false;return@LaunchedEffect}
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED){
            var lastAttempt=-1L
            var lastRevision=-1L
            while(true){
                clock=android.os.SystemClock.elapsedRealtime()
                if(R96ReadFreshness.usageRefreshDue(lastAttempt,clock,lastRevision!=latestRevision,failed)){
                    val revision=latestRevision
                    val ticket=try{HNNativeSession.current()}catch(e:ApiClient.AuthException){onLogin();return@repeatOnLifecycle}
                    busy=true
                    try{
                        val value=withContext(Dispatchers.IO){reader.usage(force=lastAttempt<0)}
                        if(HNNativeSession.isCurrent(ticket)){
                            if(usage!=value)usage=value
                            verifiedTicket=ticket;confirmedEpoch=connectionEpoch;confirmedRevision=revision
                            checkedAt=android.os.SystemClock.elapsedRealtime();failed=false
                        }
                    }catch(e:CancellationException){throw e}
                    catch(e:ApiClient.AuthException){usage=null;verifiedTicket=null;onLogin();return@repeatOnLifecycle}
                    catch(e:Exception){failed=true;if(!HNNativeSession.isCurrent(verifiedTicket)){usage=null;verifiedTicket=null}}
                    finally{busy=false}
                    lastAttempt=android.os.SystemClock.elapsedRealtime()
                    lastRevision=revision
                }
                delay(1_000L)
            }
        }
    }
    val shown=usage.takeIf{HNNativeSession.isCurrent(verifiedTicket)}
    val fresh=shown!=null && online && !failed && confirmedEpoch==connectionEpoch &&
        confirmedRevision==eventRevision && checkedAt>=0 && clock>=checkedAt && clock-checkedAt<120_000L
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(p.surface).padding(12.dp),
        verticalArrangement=Arrangement.spacedBy(6.dp)){
        Text("Khách dùng app iOS / Android",fontWeight=FontWeight.SemiBold,color=p.ink)
        Text("Tài khoản có phiên còn hiệu lực · không phải lượt tải",fontSize=12.sp,color=p.secondary)
        listOf("iPhone / iPad" to shown?.iosAccounts,"Android" to shown?.androidAccounts,
            "Tổng dùng app" to shown?.appAccounts,"Website" to shown?.webAccounts,
            "Cả app và web" to shown?.bothAccounts,"Tổng tài khoản khách" to shown?.totalAccounts,
            "Hoạt động app trong 30 ngày" to shown?.recentAppAccounts,
            "Chưa xác định / không có phiên" to shown?.unclassifiedAccounts).forEach{(label,n)->
            val platform = when(label) { "iPhone / iPad" -> "ios"; "Android" -> "android"; "Website" -> "web"; else -> null }
            Row(Modifier.fillMaxWidth().then(if(platform != null) Modifier.heightIn(min=44.dp)
                .clickable(enabled=online && shown != null) { platformList = platform } else Modifier),
                verticalAlignment=Alignment.CenterVertically){
                Text(label,Modifier.weight(1f),fontSize=13.sp,color=p.ink)
                Text(n?.toString()?:"—",fontWeight=FontWeight.Bold,color=p.ink)
                if(platform != null) Icon(Icons.Default.ChevronRight,"Xem danh sách",tint=p.accent)
            }
        }
        Row(verticalAlignment=Alignment.CenterVertically){
            Text(when{fresh->"Đã xác minh";!online->"Ngoại tuyến · chỉ xem";busy->"Đang đồng bộ…";shown!=null->"Bản đã lưu · chưa xác minh mới";else->"Chưa tải được thống kê"},
                Modifier.weight(1f),fontSize=11.sp,color=p.secondary)
            TextButton(onClick={refresh++},enabled=online&&!busy){Text("Đồng bộ")}
        }
    }
    platformList?.let { platform ->
        R158UsageDialog(reader,p,session,platform,online,connectionEpoch,eventRevision,
            onLogin={platformList=null;onLogin()},onClose={platformList=null})
    }
}

@Composable
private fun R158UsageDialog(reader:R93ReportReader,p:MainActivity.Palette,session:String,
    platform:String,online:Boolean,epoch:Long,eventRevision:Long,onLogin:()->Unit,onClose:()->Unit){
    var rows by remember(session,platform){mutableStateOf<List<R158UsageRow>>(emptyList())}
    var next by remember(session,platform){mutableStateOf<String?>(null)}
    var loaded by remember(session,platform){mutableStateOf(false)}
    var busy by remember(session,platform){mutableStateOf(false)}
    var error by remember(session,platform){mutableStateOf<String?>(null)}
    var refresh by remember(session,platform){mutableIntStateOf(0)}
    var append by remember(session,platform){mutableStateOf(false)}
    var verified by remember(session,platform){mutableStateOf<HNNativeSession.Ticket?>(null)}
    var checkedEpoch by remember(session,platform){mutableLongStateOf(-1L)}
    var asOf by remember(session,platform){mutableStateOf<Long?>(null)}
    var checkedRevision by remember(session,platform){mutableLongStateOf(-1L)}
    val latestRevision by rememberUpdatedState(eventRevision)
    LaunchedEffect(session,platform,online,epoch,eventRevision,refresh){
        if(!online){busy=false;error="Mất kết nối. Danh sách cũ chỉ dùng để xem.";return@LaunchedEffect}
        val adding=append && loaded && checkedEpoch==epoch && checkedRevision==eventRevision && HNNativeSession.isCurrent(verified)
        val cursor=if(adding) next else null
        if(adding && cursor==null)return@LaunchedEffect
        val ticket=try{HNNativeSession.current()}catch(e:ApiClient.AuthException){onLogin();return@LaunchedEffect}
        busy=true;error=null
        try{
            val page=withContext(Dispatchers.IO){reader.usagePage(ticket,platform,cursor)}
            if(!HNNativeSession.isCurrent(ticket) || latestRevision!=eventRevision)return@LaunchedEffect
            val combined=if(adding)rows+page.rows else page.rows
            check(combined.map{it.id}.distinct().size==combined.size)
            rows=combined;next=page.next;loaded=true;verified=ticket;checkedEpoch=epoch;checkedRevision=eventRevision;append=false
            if(!adding)asOf=page.asOf?:System.currentTimeMillis()
        }catch(e:CancellationException){throw e}
        catch(e:ApiClient.AuthException){rows=emptyList();verified=null;onLogin()}
        catch(e:Exception){error="Chưa tải được danh sách. Kiểm tra kết nối hoặc phiên bản máy chủ."}
        finally{busy=false}
    }
    val validSession=HNNativeSession.isCurrent(verified)
    val visible=if(validSession)rows else emptyList()
    val title=when(platform){"ios"->"iPhone / iPad";"android"->"Android";else->"Website"}
    val formatter=DateTimeFormatter.ofPattern("dd/MM/yyyy HH:mm").withZone(R93ParityPolicy.salonZone)
    AlertDialog(onDismissRequest=onClose,title={Text("Khách dùng "+title)},text={
        Column(verticalArrangement=Arrangement.spacedBy(8.dp)){
            Text("Tài khoản có phiên còn hiệu lực · có thể dùng nhiều nền tảng",fontSize=12.sp,color=p.secondary)
            if(loaded && validSession){
                Text("Đã tải "+visible.size+" tài khoản"+(if(next!=null)" · còn trang tiếp" else ""),fontSize=12.sp)
                asOf?.let{Text("Trang đầu: "+formatter.format(java.time.Instant.ofEpochMilli(it)),fontSize=11.sp,color=p.secondary)}
                if(!online || checkedEpoch!=epoch || checkedRevision!=eventRevision || error!=null)Text("Bản đã xác nhận trước · chỉ xem",fontSize=12.sp,color=p.secondary)
                if(visible.isEmpty())Text("Không có tài khoản.")
                LazyColumn(Modifier.heightIn(max=300.dp),verticalArrangement=Arrangement.spacedBy(8.dp)){
                    items(visible,key={it.id}){row->
                        Column{
                            Text(row.name.ifBlank{"Khách hàng"},fontWeight=FontWeight.SemiBold)
                            Text(row.platforms.joinToString(" · "){when(it){"ios"->"iOS";"android"->"Android";else->"Web"}},fontSize=12.sp,color=p.secondary)
                            row.lastSeenAt?.let{Text("Truy cập: "+formatter.format(java.time.Instant.ofEpochMilli(it)),fontSize=11.sp,color=p.secondary)}
                            HorizontalDivider(color=p.border)
                        }
                    }
                }
            }
            if(busy)LinearProgressIndicator(Modifier.fillMaxWidth())
            error?.let{Text(it,color=MaterialTheme.colorScheme.error,fontSize=12.sp)}
            if(next!=null && checkedEpoch==epoch && checkedRevision==eventRevision && validSession && error==null)
                TextButton(onClick={append=true;refresh++},enabled=online&&!busy){Text("Tải thêm")}
            TextButton(onClick={append=false;refresh++},enabled=online&&!busy){Text("Tải lại danh sách")}
        }
    },confirmButton={TextButton(onClick=onClose){Text("Đóng")}})
}

@Composable
private fun R93Metric(p:MainActivity.Palette,title:String,count:Int?,modifier:Modifier,enabled:Boolean,onClick:()->Unit) {
    Column(modifier.clip(RoundedCornerShape(13.dp)).background(p.surface).clickable(enabled=enabled,onClick=onClick)
        .padding(10.dp).heightIn(min=75.dp),verticalArrangement=Arrangement.spacedBy(5.dp)) {
        Text(count?.toString()?:"—",fontSize=23.sp,fontWeight=FontWeight.Bold,color=p.ink)
        Text(title,fontSize=12.sp,color=p.ink)
    }
}
@Composable
internal fun R93RowsDialog(title:String,rows:List<JSONObject>,p:MainActivity.Palette,onClose:()->Unit) {
    var query by remember(title){mutableStateOf("")}
    val visible=rows.filter{row->query.isBlank() || listOf("name","service","date","time").any{row.optString(it).contains(query.trim(),ignoreCase=true)}}
    AlertDialog(onDismissRequest=onClose,title={Text(title)},text={
        Column(verticalArrangement=Arrangement.spacedBy(6.dp)) {
            Text("${rows.size} mục · chỉ xem",fontSize=12.sp,color=p.secondary)
            OutlinedTextField(query,{query=it},singleLine=true,label={Text("Tìm trong danh sách")},modifier=Modifier.fillMaxWidth())
            LazyColumn(Modifier.heightIn(max=360.dp),verticalArrangement=Arrangement.spacedBy(8.dp)) {
                if(visible.isEmpty()) item{Text("Không có mục phù hợp.",color=p.secondary)}
                items(visible){row->
                    Column(Modifier.fillMaxWidth().padding(vertical=4.dp)){
                        Text(row.optString("name").ifBlank{"Khách hàng"},fontWeight=FontWeight.SemiBold,color=p.ink)
                        val date=runCatching{LocalDate.parse(row.optString("date")).format(r93Date)}.getOrDefault(row.optString("date"))
                        Text(date+" · "+row.optString("time")+(if(row.optString("endTime").isNotBlank()) "–"+row.optString("endTime") else ""),color=p.accent,fontSize=13.sp)
                        Text(row.optString("service"),fontSize=12.sp,color=p.secondary)
                    }
                    HorizontalDivider(color=p.border)
                }
            }
        }
    },confirmButton={TextButton(onClick=onClose){Text("Đóng")}})
}
