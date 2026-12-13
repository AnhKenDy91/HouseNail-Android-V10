package sk.housenail.manager

import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.time.Instant
import java.time.LocalDate
import java.time.format.DateTimeFormatter

private val noticeDay=DateTimeFormatter.ofPattern("dd/MM/yyyy")
private val noticeStamp=DateTimeFormatter.ofPattern("dd/MM/yyyy · HH:mm").withZone(R93ParityPolicy.salonZone)
internal fun formatNoticeDay(day:String)=runCatching{LocalDate.parse(day).format(noticeDay)}.getOrDefault("Ngày chưa xác định")
private fun formatNoticeStamp(at:Long)=noticeStamp.format(Instant.ofEpochMilli(at))

@Composable
internal fun R93InboxButton(p:MainActivity.Palette,session:String,onOpen:()->Unit){
    val context=LocalContext.current
    val revision by R93InboxStore.revision.collectAsState()
    var unread by remember(session){mutableStateOf<Int?>(null)}
    LaunchedEffect(session,revision){
        unread=withContext(Dispatchers.IO){
            runCatching{R93InboxStore.snapshot(context,HNNativeSession.current()).count{!it.read}}.getOrNull()
        }
    }
    Box(contentAlignment=Alignment.TopEnd){
        IconButton(onClick=onOpen){
            Icon(Icons.Default.Notifications,contentDescription=unread?.let{"Thông báo · $it chưa đọc"}?:"Thông báo",tint=p.accent)
        }
        val count=unread?:0
        if(count>0)Box(Modifier.offset(x=(-2).dp,y=2.dp).clip(CircleShape).background(Color(0xFFC83D43)).padding(horizontal=5.dp,vertical=2.dp)){
            Text(if(count>99)"99+" else count.toString(),color=Color.White,fontSize=10.sp,fontWeight=FontWeight.Bold)
        }
    }
}

@Composable
internal fun R93InboxScreen(api:ApiClient,p:MainActivity.Palette,session:String,lifecycle:Lifecycle,onLogin:()->Unit,onBooking:(JSONObject)->Unit){
    val context=LocalContext.current
    val scope=rememberCoroutineScope()
    val credential=remember(session){runCatching{HNNativeSession.current()}.getOrNull()}
    var foreground by remember(session){mutableStateOf(lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED))}
    val revision by R93InboxStore.revision.collectAsState()
    var rows by remember(session){mutableStateOf<List<R93InboxStore.Notice>?>(null)}
    var filter by remember(session){mutableStateOf("Tất cả")}
    var selected by remember(session){mutableStateOf<R93InboxStore.Notice?>(null)}
    var preview by remember(session){mutableStateOf<JSONObject?>(null)}
    var checkedAt by remember(session){mutableStateOf<Long?>(null)}
    var checkedElapsed by remember(session){mutableLongStateOf(-1L)}
    var checkedNetwork by remember(session){mutableStateOf<android.net.Network?>(null)}
    val manager=remember(context){context.getSystemService(android.content.Context.CONNECTIVITY_SERVICE) as? android.net.ConnectivityManager}
    fun validatedNetwork():android.net.Network?{
        val m=manager?:return null
        val n=m.activeNetwork?:return null
        return n.takeIf{m.getNetworkCapabilities(it)?.hasCapability(android.net.NetworkCapabilities.NET_CAPABILITY_VALIDATED)==true}
    }
    var currentNetwork by remember(session){mutableStateOf<android.net.Network?>(null)}
    var elapsed by remember(session){mutableLongStateOf(android.os.SystemClock.elapsedRealtime())}
    LaunchedEffect(session,foreground){
        if(!foreground)return@LaunchedEffect
        while(true){
            val next=validatedNetwork()
            if(next!=currentNetwork){currentNetwork=next;checkedElapsed=-1L;checkedNetwork=null}
            elapsed=android.os.SystemClock.elapsedRealtime()
            kotlinx.coroutines.delay(1000L)
        }
    }
    fun previewCurrent(now:Long):Boolean=foreground&&HNNativeSession.isCurrent(credential)&&checkedNetwork!=null&&
        checkedNetwork==validatedNetwork()&&checkedElapsed>=0&&now>=checkedElapsed&&now-checkedElapsed<=60_000L
    var busy by remember(session){mutableStateOf(false)}
    var detailBusy by remember(session){mutableStateOf(false)}
    var error by remember(session){mutableStateOf<String?>(null)}
    var detailError by remember(session){mutableStateOf<String?>(null)}
    var refresh by remember(session){mutableIntStateOf(0)}
    DisposableEffect(lifecycle,session){
        val observer=LifecycleEventObserver{_,event->when(event){
            Lifecycle.Event.ON_RESUME->foreground=true
            Lifecycle.Event.ON_PAUSE,Lifecycle.Event.ON_STOP->{foreground=false;selected=null;preview=null;checkedAt=null;checkedElapsed=-1L;checkedNetwork=null}
            else->Unit
        }}
        lifecycle.addObserver(observer);onDispose{lifecycle.removeObserver(observer)}
    }
    LaunchedEffect(session,revision,refresh,foreground){
        if(!foreground)return@LaunchedEffect
        try{
            rows=withContext(Dispatchers.IO){R93InboxStore.snapshot(context,credential?:throw ApiClient.AuthException())}
            error=null
        }catch(e:CancellationException){throw e}
        catch(_:Exception){rows=null;error="Chưa đọc được hộp thông báo trên thiết bị."}
    }
    fun mark(ids:Set<String>){
        val ticket=credential?:return
        if(ids.isEmpty()||!foreground||!HNNativeSession.isCurrent(ticket))return
        scope.launch{
            try{withContext(Dispatchers.IO){R93InboxStore.markRead(context,ticket,ids)}}
            catch(e:CancellationException){throw e}
            catch(_:Exception){error="Chưa cập nhật được trạng thái đã đọc."}
        }
    }
    LaunchedEffect(session,selected?.id,currentNetwork){
        preview=null;checkedAt=null;checkedElapsed=-1L;checkedNetwork=null;detailError=null
        val item=selected?:return@LaunchedEffect
        val ticket=credential?:return@LaunchedEffect
        if(!foreground||!HNNativeSession.isCurrent(ticket))return@LaunchedEffect
        val expectedNetwork=validatedNetwork()?:run{detailError="Mất kết nối. Chưa thể xác minh lịch.";return@LaunchedEffect}
        detailBusy=true
        try{
            val booking=withContext(Dispatchers.IO){
                check(HNNativeSession.isCurrent(ticket))
                val identity=api.verifiedSessionScope()
                check(HNNativeSession.isCurrent(ticket))
                val anchor=LocalDate.parse(item.bookingDate)
                val dates=listOf(anchor to anchor,anchor.minusDays(30) to anchor.plusDays(60))
                var found:JSONObject?=null
                for((from,to) in dates){
                    val all=api.callForSession(ticket,"adminList",JSONArray().put(from.toString()).put(to.toString())).getJSONArray("_value")
                    val matches=R93ReportReader.rows(all).filter{it.optString("id")==item.bookingId}
                    require(matches.size<=1)
                    if(matches.isNotEmpty()){
                        val row=matches.single();val date=LocalDate.parse(row.getString("date"))
                        require(!date.isBefore(from)&&!date.isAfter(to)&&row.opt("localSnapshotOnly")!=true)
                        found=row;break
                    }
                }
                check(HNNativeSession.isCurrent(ticket)&&api.verifiedSessionScope()==identity&&HNNativeSession.isCurrent(ticket))
                found
            }
            if(!foreground||validatedNetwork()!=expectedNetwork||!HNNativeSession.isCurrent(ticket))return@LaunchedEffect
            preview=booking
            if(booking==null)detailError="Chưa tìm được lịch trong phạm vi kiểm tra. Lịch có thể đã đổi ngày hoặc bị xóa."
            else{checkedAt=System.currentTimeMillis();checkedElapsed=android.os.SystemClock.elapsedRealtime();checkedNetwork=expectedNetwork}
        }catch(e:CancellationException){throw e}
        catch(e:ApiClient.AuthException){onLogin()}
        catch(_:Exception){detailError="Chưa xác minh được lịch. Kết nối lại trước khi mở chi tiết."}
        finally{detailBusy=false}
    }
    val data=rows.orEmpty()
    val visible=data.filter{when(filter){"Chưa đọc"->!it.read;"Lịch mới"->it.event=="new";"Đổi / hủy"->it.event!="new";else->true}}
    LazyColumn(contentPadding=PaddingValues(16.dp),verticalArrangement=Arrangement.spacedBy(10.dp)){
        item {
            Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(20.dp)).background(p.surface).padding(16.dp),verticalArrangement=Arrangement.spacedBy(8.dp)){
                Text("HOUSE NAIL · THÔNG BÁO",fontSize=11.sp,fontWeight=FontWeight.Bold,letterSpacing=1.5.sp,color=p.accent)
                Text(rows?.let{"${it.count{n->!n.read}} chưa đọc"}?:"Chưa xác minh hộp thư",fontSize=25.sp,fontWeight=FontWeight.SemiBold,color=p.ink)
                Text("Lịch sử đã xác minh trên thiết bị Android trong 30 ngày gần đây. Chưa phải hộp thư chung của máy chủ.",fontSize=12.sp,color=p.secondary)
                OutlinedButton(onClick={mark(data.filter{!it.read}.map{it.id}.toSet())},enabled=data.any{!it.read},modifier=Modifier.fillMaxWidth()){Text("Đánh dấu tất cả đã đọc")}
                Button(onClick={
                    busy=true;error=null
                    scope.launch{
                        try{withContext(Dispatchers.IO){check(credential?.let(HNNativeSession::isCurrent)==true);BookingAlerts.checkNow(context)};refresh++}
                        catch(e:CancellationException){throw e}
                        catch(e:ApiClient.AuthException){onLogin()}
                        catch(_:Exception){error="Chưa kiểm tra được thông báo. Hãy thử lại."}
                        finally{busy=false}
                    }
                },enabled=!busy&&foreground&&credential?.let(HNNativeSession::isCurrent)==true,modifier=Modifier.fillMaxWidth()){Text("Đồng bộ thông báo")}
                if(!BookingAlerts.enabled(context))Text("Thông báo đang tắt trong cài đặt HouseNail.",fontSize=12.sp,color=p.secondary)
                if(!BookingAlerts.canNotify(context))TextButton(onClick={
                    context.startActivity(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE,context.packageName))
                }){Text("Mở cài đặt thông báo Android")}
                if(busy)LinearProgressIndicator(Modifier.fillMaxWidth())
                error?.let{Text(it,color=MaterialTheme.colorScheme.error,fontSize=12.sp)}
            }
        }
        item{
            listOf(listOf("Tất cả","Chưa đọc"),listOf("Lịch mới","Đổi / hủy")).forEach{group->
                Row(horizontalArrangement=Arrangement.spacedBy(8.dp)){
                    group.forEach{label->FilterChip(selected=filter==label,onClick={filter=label},label={Text(label)},modifier=Modifier.weight(1f))}
                }
            }
        }
        if(rows!=null&&visible.isEmpty())item{Text("Không có thông báo phù hợp trên thiết bị này.",color=p.secondary)}
        visible.groupBy{Instant.ofEpochMilli(it.receivedAt).atZone(R93ParityPolicy.salonZone).toLocalDate()}.forEach{(date,items)->
            item{Text(date.format(noticeDay),fontWeight=FontWeight.SemiBold,color=p.accent)}
            items(items,key={it.id}){notice->
                val tint=when(notice.event){"cancel"->Color(0xFFC83D43);"move"->Color(0xFFD58C31);else->p.accent}
                Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(15.dp)).background(p.surface).clickable{
                    selected=notice;mark(setOf(notice.id))
                }.padding(14.dp),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(12.dp)){
                    Icon(when(notice.event){"cancel"->Icons.Default.EventBusy;"move"->Icons.Default.Update;else->Icons.Default.EventAvailable},null,tint=tint,modifier=Modifier.size(28.dp))
                    Column(Modifier.weight(1f),verticalArrangement=Arrangement.spacedBy(5.dp)){
                        Text(notice.title,fontWeight=FontWeight.SemiBold,color=p.ink)
                        Text("Nhận: "+formatNoticeStamp(notice.receivedAt),fontSize=12.sp,color=p.secondary)
                        Text("Lịch: "+formatNoticeDay(notice.bookingDate)+" · "+notice.bookingTime,color=p.ink,fontSize=13.sp)
                        if(notice.event=="new")Text(notice.sourceLabel,color=p.secondary,fontSize=12.sp)
                    }
                    if(!notice.read)Box(Modifier.size(8.dp).clip(CircleShape).background(p.accent))
                    Icon(Icons.Default.ChevronRight,null,tint=p.secondary)
                }
            }
        }
    }
    selected?.let{item->
        AlertDialog(onDismissRequest={selected=null},title={Text(item.title)},text={Column(verticalArrangement=Arrangement.spacedBy(9.dp)){
            Text("Nhận: "+formatNoticeStamp(item.receivedAt),fontSize=12.sp,color=p.secondary)
            if(item.event=="new")Text("Nguồn tạo: "+item.sourceLabel,color=p.ink)
            Text("Ngày lịch lúc gửi: "+formatNoticeDay(item.bookingDate)+" · "+item.bookingTime,color=p.ink)
            if(detailBusy)LinearProgressIndicator(Modifier.fillMaxWidth())
            preview?.let{row->
                HorizontalDivider()
                Text(if(previewCurrent(elapsed))"DỮ LIỆU ĐÃ XÁC MINH" else "BẢN XÁC NHẬN TRƯỚC · CHỈ XEM",fontWeight=FontWeight.Bold,fontSize=11.sp,color=p.accent)
                checkedAt?.let{Text("Kiểm tra: "+formatNoticeStamp(it),fontSize=12.sp,color=p.secondary)}
                Text(row.optString("name").ifBlank{"Khách hàng"},fontWeight=FontWeight.SemiBold,color=p.ink)
                Text(row.optString("service"),color=p.ink)
                Text(formatNoticeDay(row.optString("date"))+" · "+row.optString("time"),color=p.ink)
                Text(R93ReportReader.category(row),color=p.accent)
            }
            detailError?.let{Text(it,color=p.secondary,fontSize=12.sp)}
        }},dismissButton={TextButton(onClick={selected=null}){Text("Quay lại")}},
            confirmButton={TextButton(onClick={
                val row=preview
                if(row!=null&&previewCurrent(android.os.SystemClock.elapsedRealtime())){
                    selected=null;onBooking(row)
                }else{detailError="Dữ liệu đã hết hạn. Đóng và mở lại để kiểm tra."}
            },enabled=!detailBusy&&preview!=null&&previewCurrent(elapsed)){Text("Xem lịch hẹn")}})
    }
}
