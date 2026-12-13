package sk.housenail.manager

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.os.SystemClock
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Notifications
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
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.time.Instant
import java.time.format.DateTimeFormatter

private fun network(context:Context):Network? {
    val cm=context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager?:return null
    val n=cm.activeNetwork?:return null
    return n.takeIf{cm.getNetworkCapabilities(it)?.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)==true}
}
private val stamp=DateTimeFormatter.ofPattern("dd/MM/yyyy · HH:mm").withZone(R93ParityPolicy.salonZone)
private fun title(event:String)=when(event){
    "new"->"Lịch hẹn mới";"move"->"Khách đổi lịch";"cancel"->"Lịch hẹn đã hủy"
    "member_card_created"->"Có thẻ thành viên mới";else->"Cập nhật lịch hẹn"
}
private fun source(value:String?)=when(value){
    "customer_ios"->"App khách · iOS";"customer_android"->"App khách · Android";"customer_web"->"Website khách"
    "manager_app"->"App quản lý";"manager_web"->"Website quản trị";else->"Chưa xác định nguồn"
}

@Composable
internal fun R97InboxButton(api:ApiClient,p:MainActivity.Palette,session:String,lifecycle:Lifecycle,onOpen:()->Unit){
    var unread by remember(session){mutableStateOf<Long?>(null)}
    var confirmedShared by remember(session){mutableStateOf(false)}
    val context=LocalContext.current
    val revision by R97SharedInboxReader.revision.collectAsState()
    val localRevision by R93InboxStore.revision.collectAsState()
    LaunchedEffect(session,revision,localRevision){
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED){
            while(true){
                val ticket=runCatching{HNNativeSession.current()}.getOrNull()
                try{
                    val page=withContext(Dispatchers.IO){
                        requireNotNull(ticket)
                        R97SharedInboxReader.read(api,ticket)
                    }
                    if(ticket!=null&&HNNativeSession.isCurrent(ticket)){
                        if(page!=null){unread=page.unread;confirmedShared=true}else unread=null
                    }else unread=null
                }catch(e:CancellationException){throw e}
                catch(e:Exception){
                    // Before the first shared snapshot, the old local counter may be used
                    // only for the already verified active credential. Never combine counts.
                    unread=if(!confirmedShared&&ticket!=null&&HNNativeSession.isCurrent(ticket)&&
                        e !is ApiClient.AuthException)withContext(Dispatchers.IO){
                        runCatching{R93InboxStore.snapshot(context,ticket).count{!it.read}.toLong()}.getOrNull()
                    }else null
                }
                delay(30_000L)
            }
        }
    }
    Box(contentAlignment=Alignment.TopEnd){
        IconButton(onClick=onOpen){
            Icon(Icons.Default.Notifications,contentDescription=unread?.let{"Thông báo · $it chưa đọc"}?:"Thông báo",tint=p.accent)
        }
        val count=unread?:0L
        if(count>0)Box(Modifier.offset(x=(-2).dp,y=2.dp).clip(CircleShape).background(Color(0xFFC83D43)).padding(horizontal=5.dp,vertical=2.dp)){
            Text(if(count>99)"99+" else count.toString(),color=Color.White,fontSize=10.sp,fontWeight=FontWeight.Bold)
        }
    }
}

@Composable
internal fun R97InboxScreen(api:ApiClient,p:MainActivity.Palette,session:String,lifecycle:Lifecycle,onLogin:()->Unit,
                            onMember:(String)->Unit,onBooking:(JSONObject)->Unit){
    var legacy by remember(session){mutableStateOf(false)}
    if(legacy){
        Column(Modifier.fillMaxSize()){
            TextButton(onClick={legacy=false}){Text("Quay lại hộp thư chung")}
            Box(Modifier.weight(1f)){R93InboxScreen(api,p,session,lifecycle,onLogin,onBooking)}
        }
        return
    }
    val context=LocalContext.current
    val coroutine=rememberCoroutineScope()
    val ticket=remember(session){runCatching{HNNativeSession.current()}.getOrNull()}
    var page by remember(session){mutableStateOf<R97SharedInboxReader.Page?>(null)}
    var cursors by remember(session){mutableStateOf<List<Long>>(emptyList())}
    var confirmedAt by remember(session){mutableLongStateOf(-1L)}
    var checkedNetwork by remember(session){mutableStateOf<Network?>(null)}
    var online by remember(session){mutableStateOf<Network?>(null)}
    var clock by remember(session){mutableLongStateOf(SystemClock.elapsedRealtime())}
    var generation by remember(session){mutableIntStateOf(0)}
    var busy by remember(session){mutableStateOf(false)}
    var error by remember(session){mutableStateOf<String?>(null)}
    var confirmAll by remember(session){mutableStateOf<Pair<String,Long>?>(null)}
    var filter by remember(session){mutableStateOf("Tất cả")}
    var selected by remember(session){mutableStateOf<R97InboxPolicy.Route?>(null)}
    var detailBusy by remember(session){mutableStateOf(false)}
    var detailError by remember(session){mutableStateOf<String?>(null)}
    var detailBooking by remember(session){mutableStateOf<JSONObject?>(null)}
    var detailCard by remember(session){mutableStateOf<String?>(null)}
    var detailAt by remember(session){mutableLongStateOf(-1L)}
    var detailNetwork by remember(session){mutableStateOf<Network?>(null)}
    var detailScope by remember(session){mutableStateOf<String?>(null)}
    val revision by R97SharedInboxReader.revision.collectAsState()
    fun clearDetail(){selected=null;detailBooking=null;detailCard=null;detailAt=-1L;detailNetwork=null;detailScope=null;detailError=null}
    fun invalidate(){confirmedAt=-1L;checkedNetwork=null;confirmAll=null;clearDetail()}
    fun current(now:Long):Boolean=page!=null&&ticket!=null&&HNNativeSession.isCurrent(ticket)&&
        lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)&&checkedNetwork!=null&&checkedNetwork==network(context)&&
        confirmedAt>=0&&now>=confirmedAt&&now-confirmedAt<=90_000L&&error==null
    fun detailCurrent(now:Long):Boolean=current(now)&&detailScope==page?.scope&&detailNetwork!=null&&
        detailNetwork==network(context)&&detailAt>=0&&now>=detailAt&&now-detailAt<=60_000L
    LaunchedEffect(session){
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED){
            try{
                while(true){
                    val n=network(context)
                    if(n!=online){online=n;invalidate();generation++}
                    clock=SystemClock.elapsedRealtime()
                    delay(1000L)
                }
            }finally{invalidate();online=null}
        }
    }
    suspend fun refresh(payload:JSONObject?=null,replaceCursors:List<Long>?=null,mutation:Boolean=false){
        val credential=ticket?:return
        if(!HNNativeSession.isCurrent(credential)||busy)return
        val n=network(context)
        if(n==null){invalidate();error="Mất kết nối · bản đã xác nhận chỉ để xem.";return}
        val token=generation
        val old=page
        val before=(replaceCursors?:cursors).lastOrNull()
        val args=payload?:if(before!=null&&old!=null)JSONObject().put("scope",old.scope).put("beforeId",before)else JSONObject()
        busy=true
        try{
            val next=withContext(Dispatchers.IO){R97SharedInboxReader.read(api,credential,args)}
            if(token!=generation||network(context)!=n||!HNNativeSession.isCurrent(credential)||
                !lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED))return
            if(next==null){page=null;cursors=emptyList();invalidate();error="Máy chủ chưa cấp hộp thư chung.";return}
            if(old!=null&&old.scope!=next.scope){invalidate();cursors=emptyList();page=null}
            page=next;error=null;checkedNetwork=n;confirmedAt=SystemClock.elapsedRealtime()
            if(replaceCursors!=null)cursors=replaceCursors
            if(mutation)cursors=emptyList()
        }catch(e:CancellationException){throw e}
        catch(e:ApiClient.AuthException){page=null;cursors=emptyList();invalidate();onLogin()}
        catch(e:Exception){
            invalidate()
            if(e !is java.io.IOException){page=null;cursors=emptyList()}
            error=if(mutation)"Chưa xác nhận được thao tác. Tải lại hộp thư trước khi thử lại."
            else "Chưa kết nối được hộp thư chung. Có thể máy chủ đang dùng phiên bản cũ."
        }finally{busy=false}
    }
    LaunchedEffect(session,online,generation,revision){
        if(online==null)return@LaunchedEffect
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED){
            while(true){refresh();delay(30_000L)}
        }
    }
    fun loadOlder(){
        val old=page?:return
        val next=old.next?:return
        if(!busy&&current(SystemClock.elapsedRealtime())){
            clearDetail()
            coroutine.launch{refresh(replaceCursors=cursors+next)}
        }
    }
    fun mark(all:Boolean,id:Long?=null,expected:Pair<String,Long>?=null){
        val old=page?:return
        if(busy||!current(SystemClock.elapsedRealtime()))return
        if(!all&&old.items.none{it.id==id})return
        if(all&&(expected==null||expected.first!=old.scope||expected.second<=0||expected.second>old.cursor))return
        val payload=JSONObject().put("scope",old.scope).put(if(all)"readThrough"else"readId",if(all)expected?.second else id)
        coroutine.launch{refresh(payload,emptyList(),mutation=true)}
    }
    fun openNotice(item:R97InboxPolicy.Route){
        val old=page?:return
        val credential=ticket?:return
        if(busy||!current(SystemClock.elapsedRealtime())||item !in old.items)return
        val n=network(context)?:return
        val token=generation
        clearDetail();selected=item;detailBusy=true
        coroutine.launch{
            try{
                val result=withContext(Dispatchers.IO){
                    if(item.event=="member_card_created")null to R97SharedInboxReader.card(api,credential,item)
                    else R97SharedInboxReader.booking(api,credential,item) to null
                }
                if(token!=generation||selected!=item||page?.scope!=old.scope||network(context)!=n||!HNNativeSession.isCurrent(credential))return@launch
                detailBooking=result.first;detailCard=result.second
                detailAt=SystemClock.elapsedRealtime();detailNetwork=n;detailScope=old.scope
                if(result.first==null&&result.second==null)detailError="Không tìm thấy dữ liệu còn hiệu lực."
                if(!item.read&&current(SystemClock.elapsedRealtime()))mark(false,item.id)
            }catch(e:CancellationException){throw e}
            catch(e:ApiClient.AuthException){onLogin()}
            catch(e:Exception){if(selected==item)detailError="Chưa xác minh được chi tiết. Hãy thử lại."}
            finally{detailBusy=false}
        }
    }
    val displayed=page
    val fresh=current(clock)
    val visible=displayed?.items.orEmpty().filter{
        when(filter){"Chưa đọc"->!it.read;"Lịch hẹn"->it.event!="member_card_created";"Thẻ mới"->it.event=="member_card_created";else->true}
    }
    LazyColumn(contentPadding=PaddingValues(16.dp),verticalArrangement=Arrangement.spacedBy(10.dp)){
        item{
            Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(20.dp)).background(p.surface).padding(16.dp),verticalArrangement=Arrangement.spacedBy(8.dp)){
                Text("HOUSE NAIL · THÔNG BÁO",fontSize=11.sp,fontWeight=FontWeight.Bold,color=p.accent,letterSpacing=1.5.sp)
                Text(displayed?.let{"${it.unread} chưa đọc"}?:"Hộp thư chung",fontSize=25.sp,fontWeight=FontWeight.SemiBold,color=p.ink)
                Text(if(fresh)"Đồng bộ cùng tài khoản trên Android, iOS và web" else if(displayed!=null)"Bản xác nhận trước · chỉ xem" else "Đang kiểm tra máy chủ",fontSize=12.sp,color=p.secondary)
                if(busy&&displayed==null)LinearProgressIndicator(Modifier.fillMaxWidth())
                error?.let{Text(it,color=MaterialTheme.colorScheme.error,fontSize=12.sp)}
                Button(onClick={if(!busy){clearDetail();coroutine.launch{refresh(JSONObject(),emptyList())}}},enabled=!busy,modifier=Modifier.fillMaxWidth()){Text("Đồng bộ thông báo")}
                OutlinedButton(onClick={displayed?.let{confirmAll=it.scope to it.cursor}},enabled=fresh&&!busy&&(displayed?.unread?:0L)>0,modifier=Modifier.fillMaxWidth()){Text("Đánh dấu tất cả đã đọc")}
                TextButton(onClick={legacy=true}){Text("Lịch sử cũ trên thiết bị")}
            }
        }
        item{
            listOf(listOf("Tất cả","Chưa đọc"),listOf("Lịch hẹn","Thẻ mới")).forEach{group->
                Row(horizontalArrangement=Arrangement.spacedBy(8.dp)){
                    group.forEach{label->FilterChip(selected=filter==label,onClick={filter=label},label={Text(label)},modifier=Modifier.weight(1f))}
                }
            }
        }
        if(displayed!=null&&visible.isEmpty())item{Text("Không có thông báo phù hợp trên trang này.",color=p.secondary)}
        items(visible,key={it.id}){notice->
            Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(15.dp)).background(p.surface)
                .clickable(enabled=fresh&&!busy){openNotice(notice)}.padding(14.dp),
                verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(10.dp)){
                Column(Modifier.weight(1f),verticalArrangement=Arrangement.spacedBy(4.dp)){
                    Text(title(notice.event),fontWeight=FontWeight.SemiBold,color=p.ink)
                    Text(stamp.format(Instant.ofEpochSecond(notice.createdAt)),fontSize=12.sp,color=p.secondary)
                    notice.date?.let{Text("Ngày lịch: "+formatNoticeDay(it),color=p.ink,fontSize=13.sp)}
                    notice.source?.let{Text(source(it),color=p.secondary,fontSize=12.sp)}
                }
                if(!notice.read)Box(Modifier.size(8.dp).clip(CircleShape).background(p.accent))
            }
        }
        item{
            Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.SpaceBetween){
                TextButton(onClick={clearDetail();coroutine.launch{refresh(replaceCursors=cursors.dropLast(1))}},enabled=fresh&&!busy&&cursors.isNotEmpty()){Text("Trang trước")}
                TextButton(onClick=::loadOlder,enabled=fresh&&!busy&&displayed?.hasMore==true){Text("Trang sau")}
            }
        }
    }
    confirmAll?.takeIf{fresh}?.let{expected->
        AlertDialog(onDismissRequest={confirmAll=null},title={Text("Đánh dấu tất cả đã đọc?")},
            text={Text("Chỉ đánh dấu thông báo đã có khi mở hộp xác nhận.")},
            confirmButton={TextButton(onClick={confirmAll=null;mark(true,expected=expected)}){Text("Xác nhận")}},
            dismissButton={TextButton(onClick={confirmAll=null}){Text("Hủy")}})
    }
    selected?.let{item->
        AlertDialog(onDismissRequest={clearDetail()},title={Text(title(item.event))},text={
            Column(verticalArrangement=Arrangement.spacedBy(8.dp)){
                Text(stamp.format(Instant.ofEpochSecond(item.createdAt)),color=p.secondary,fontSize=12.sp)
                if(detailBusy)LinearProgressIndicator(Modifier.fillMaxWidth())
                detailBooking?.let{row->
                    Text(row.optString("name").ifBlank{"Khách hàng"},fontWeight=FontWeight.SemiBold)
                    Text(row.optString("service"))
                    Text(formatNoticeDay(row.optString("date"))+" · "+row.optString("time"))
                    Text(R93ReportReader.category(row))
                }
                if(detailCard!=null)Text("Thẻ đã được xác minh. Mở hồ sơ để xem chi tiết.")
                detailError?.let{Text(it,color=p.secondary)}
            }
        },confirmButton={TextButton(enabled=!detailBusy&&detailCurrent(clock)&&(detailBooking!=null||detailCard!=null),onClick={
            if(detailCurrent(SystemClock.elapsedRealtime())){
                val row=detailBooking;val card=detailCard;clearDetail()
                if(card!=null)onMember(card)else if(row!=null)onBooking(row)
            }
        }){Text(if(item.event=="member_card_created")"Mở thẻ" else "Mở lịch hẹn")}},
            dismissButton={TextButton(onClick={clearDetail()}){Text("Đóng")}})
    }
}
