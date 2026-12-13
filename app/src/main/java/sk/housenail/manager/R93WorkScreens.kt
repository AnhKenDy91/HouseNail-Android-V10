@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
package sk.housenail.manager

import android.app.DatePickerDialog
import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.format.DateTimeFormatter

private val shortDate=DateTimeFormatter.ofPattern("dd/MM")
private val fullDate=DateTimeFormatter.ofPattern("dd/MM/yyyy")
private fun rows(a:JSONArray)= (0 until a.length()).map{a.getJSONObject(it)}

/** Read-only server availability; a selected slot must be revalidated in the actual editor. */
@Composable
internal fun R93AvailabilityScreen(api:ApiClient,p:MainActivity.Palette,lifecycle:Lifecycle,
    initial:LocalDate, session:String,onCalendar:()->Unit,
    onBook:(LocalDate,String,Int,String,Int)->Unit,onLogin:()->Unit) {
    var day by remember(session){mutableStateOf(initial.coerceAtLeast(LocalDate.now(R93ParityPolicy.salonZone)))}
    var week by remember(session){mutableStateOf(day)}
    var config by remember(session){mutableStateOf<JSONObject?>(null)}
    var service by remember(session){mutableStateOf("")}
    var guests by remember(session){mutableIntStateOf(1)}
    var generation by remember(session){mutableIntStateOf(0)}
    var configError by remember(session){mutableStateOf<String?>(null)}
    var configBusy by remember(session){mutableStateOf(false)}
    val services=remember(config){config?.optJSONArray("services")?.let(::rows).orEmpty()}
    val limit=config?.optJSONObject("bookingCapacity")?.let{c->if(c.optBoolean("groupEnabled",false))
        minOf(5,c.optInt("capacity",1),c.optInt("maxGroupSize",1)).coerceAtLeast(1) else 1}?:1
    val currentService=services.firstOrNull{it.optString("id")==service}
    val serviceMinutes=currentService?.optInt("minutes")?:0
    data class DayResult(val slots:List<String>,val at:Long)
    var verified by remember(session,week,service,guests,generation){mutableStateOf<Map<LocalDate,DayResult>>(emptyMap())}
    var failures by remember(session,week,service,guests,generation){mutableStateOf<Set<LocalDate>>(emptySet())}
    var selected by remember(session,day,service,guests,generation){mutableStateOf("")}
    var error by remember(session,week,service,guests,generation){mutableStateOf<String?>(null)}
    var busy by remember(session,week,service,guests,generation){mutableStateOf(false)}
    var clock by remember { mutableStateOf(System.currentTimeMillis()) }
    val today=LocalDate.now(R93ParityPolicy.salonZone)
    val context=LocalContext.current
    val online by produceState(initialValue=false,context){
        val manager=context.getSystemService(Context.CONNECTIVITY_SERVICE) as? android.net.ConnectivityManager
        while(true){
            val network=manager?.activeNetwork
            value=manager?.getNetworkCapabilities(network)?.hasCapability(android.net.NetworkCapabilities.NET_CAPABILITY_VALIDATED)==true
            delay(1000)
        }
    }
    LaunchedEffect(session,generation,online) {
        configBusy=true;configError=null;config=null
        if(!online){configBusy=false;configError="Đang ngoại tuyến. Cần kết nối để xác minh giờ trống.";return@LaunchedEffect}
        try {
            config=withContext(Dispatchers.IO){
                val scope=api.verifiedSessionScope()
                val value=api.call("adminBookingConfig",JSONArray())
                val all=rows(value.getJSONArray("services"))
                require(all.size<=100 && all.all{it.optString("id").isNotBlank() && it.optInt("minutes") in 5..720} &&
                    all.map{it.optString("id")}.toSet().size==all.size)
                check(api.verifiedSessionScope()==scope)
                value
            }
        } catch(e:CancellationException){throw e}
        catch(e:ApiClient.AuthException){onLogin()}
        catch(_:Exception){configError="Chưa tải được cấu hình dịch vụ."}
        finally{configBusy=false}
    }
    LaunchedEffect(session,week,day,service,guests,generation,config,online) {
        verified=emptyMap();failures=emptySet();error=null;selected=""
        if(!online||config==null||currentService==null||guests !in 1..limit)return@LaunchedEffect
        val days=(listOf(day)+(0L..6L).map{week.plusDays(it)}).distinct().filter{it>=LocalDate.now(R93ParityPolicy.salonZone)}
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED){
            while(true){
                busy=true;error=null;failures=emptySet()
                try {
                    val identity=withContext(Dispatchers.IO){api.verifiedSessionScope()}
                    val credential=HNNativeSession.current()
                    for(d in days){
                        if(d<LocalDate.now(R93ParityPolicy.salonZone))continue
                        try{
                            val result=withContext(Dispatchers.IO){
                                check(HNNativeSession.isCurrent(credential))
                                val args=JSONArray().put(d.toString()).put(service)
                                if(guests>1)args.put(JSONObject().put("guestCount",guests))
                                val response=api.callArray("adminAvailability",args)
                                val values=(0 until response.length()).map{response.get(it) as? String?:error("Giờ không hợp lệ")}
                                require(values.all{it.matches(Regex("(?:[01][0-9]|2[0-3]):[0-5][0-9]"))})
                                check(HNNativeSession.isCurrent(credential)&&api.verifiedSessionScope()==identity)
                                DayResult(R93ParityPolicy.validSlots(d,values,LocalDateTime.now(R93ParityPolicy.salonZone)),System.currentTimeMillis())
                            }
                            verified=verified+(d to result)
                            if(d==day&&selected.isNotBlank()&&selected !in result.slots)selected=""
                        }catch(e:CancellationException){throw e}
                        catch(e:ApiClient.AuthException){throw e}
                        catch(_:Exception){failures=failures+d;verified=verified-d;if(d==day)selected=""}
                    }
                } catch(e:CancellationException){throw e}
                catch(e:ApiClient.AuthException){onLogin();return@repeatOnLifecycle}
                catch(_:Exception){error="Chưa xác minh được giờ trống. Hãy kiểm tra lại.";verified=emptyMap();selected=""}
                finally{busy=false}
                delay(if(error==null&&failures.isEmpty())45_000L else 15_000L)
            }
        }
    }
    LaunchedEffect(session){while(true){clock=System.currentTimeMillis();delay(1000)}}
    val slots=verified[day]?.slots?.let{R93ParityPolicy.validSlots(day,it,LocalDateTime.now(R93ParityPolicy.salonZone))}
    val fresh=online&&verified[day]?.let{clock-it.at in 0L..60_000L}==true&&day !in failures&&error==null&&config!=null
    LazyColumn(contentPadding=PaddingValues(14.dp),verticalArrangement=Arrangement.spacedBy(14.dp)){
        item {
            Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(8.dp)){
                OutlinedButton(onClick=onCalendar,modifier=Modifier.weight(1f)){Text("Lịch hẹn")}
                Button(onClick={},enabled=false,modifier=Modifier.weight(1f)){Text("Giờ trống")}
            }
            Text("Tra cứu giờ trống",fontSize=22.sp,fontWeight=FontWeight.SemiBold,color=p.ink)
            Text("Tư vấn và đặt lịch khi khách gọi đến",fontSize=12.sp,color=p.secondary)
        }
        item {
            Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(p.surface).padding(10.dp)){
                Row(verticalAlignment=Alignment.CenterVertically){
                    IconButton(onClick={week=maxOf(today,week.minusDays(7));day=week;selected=""},enabled=week>today){Icon(Icons.Default.ChevronLeft,"Tuần trước")}
                    Text(week.format(shortDate)+" – "+week.plusDays(6).format(fullDate),modifier=Modifier.weight(1f),fontWeight=FontWeight.SemiBold,color=p.ink,fontSize=13.sp)
                    IconButton(onClick={week=week.plusDays(7);day=week;selected=""}){Icon(Icons.Default.ChevronRight,"Tuần sau")}
                }
                Row(horizontalArrangement=Arrangement.spacedBy(4.dp)){
                    (0L..6L).forEach{i->
                        val d=week.plusDays(i);val result=verified[d];val count=result?.slots?.let{R93ParityPolicy.validSlots(d,it,LocalDateTime.now(R93ParityPolicy.salonZone)).size};val checked=result!=null&&online&&clock-result.at in 0L..60_000L&&d !in failures
                        Column(Modifier.weight(1f).clip(RoundedCornerShape(10.dp)).background(if(d==day)p.accent.copy(alpha=.15f) else p.surface)
                            .clickable(enabled=d>=today){day=d;selected=""}.padding(vertical=9.dp),horizontalAlignment=Alignment.CenterHorizontally){
                            Text(d.format(shortDate),fontSize=10.sp,color=p.ink,maxLines=1)
                            Text(if(count==null||!checked)"—" else if(count==0)"Hết" else count.toString(),fontSize=12.sp,fontWeight=FontWeight.Bold,color=p.accent)
                        }
                    }
                }
                Text("—: chưa kiểm tra · Hết: không còn ca",fontSize=11.sp,color=p.secondary)
                TextButton(onClick={week=today;day=today;selected=""}){Text("Hôm nay")}
            }
        }
        item {
            Text("Dịch vụ",color=p.secondary,fontSize=12.sp)
            if(configBusy) LinearProgressIndicator(Modifier.fillMaxWidth())
            configError?.let{Text(it,color=MaterialTheme.colorScheme.error)}
            Row(Modifier.horizontalScroll(rememberScrollState()),horizontalArrangement=Arrangement.spacedBy(6.dp)){
                services.forEach{s->FilterChip(selected=service==s.optString("id"),onClick={service=s.optString("id");selected=""},label={Text(s.optString("vi").ifBlank{s.optString("sk")}+" · "+s.optInt("minutes")+" phút")})}
            }
            Text("Số khách",color=p.secondary,fontSize=12.sp)
            Row(horizontalArrangement=Arrangement.spacedBy(6.dp)){
                (1..limit).forEach{n->FilterChip(selected=guests==n,onClick={guests=n;selected=""},label={Text("$n")})}
            }
            if(guests>limit)Text("Số khách vượt giới hạn. Chọn lại.",color=MaterialTheme.colorScheme.error)
        }
        item {
            if(busy) LinearProgressIndicator(Modifier.fillMaxWidth())
            Text(when{!online->"Ngoại tuyến · chưa xác minh giờ trống";service.isBlank()->"Chọn dịch vụ để xem giờ trống";error!=null->error!!;day in failures->"Chưa kiểm tra được ngày này";slots==null||!fresh->"Chưa có kết quả được xác minh";else->"${slots.size} khung giờ trống"},color=p.ink,fontWeight=FontWeight.SemiBold)
            Text("Chỉ hiển thị giờ máy chủ xác nhận; máy chủ kiểm tra lại khi tạo lịch.",fontSize=12.sp,color=p.secondary)
            if(fresh && slots!=null){
                slots.chunked(3).forEach{group->
                    Row(horizontalArrangement=Arrangement.spacedBy(6.dp)){
                        group.forEach{time->
                            val end=LocalTime.parse(time).plusMinutes(serviceMinutes.toLong())
                            FilterChip(selected=selected==time,onClick={selected=time},label={Column{Text(time);Text("đến "+end.format(DateTimeFormatter.ofPattern("HH:mm")),fontSize=10.sp)}},modifier=Modifier.weight(1f))
                        }
                        repeat(3-group.size){Spacer(Modifier.weight(1f))}
                    }
                }
            }
            TextButton(onClick={generation++},enabled=!busy&&!configBusy){Text("Kiểm tra lại")}
            Button(onClick={if(fresh&&slots?.contains(selected)==true)onBook(day,service,guests,selected,serviceMinutes)},enabled=fresh&&slots?.contains(selected)==true&&selected.isNotBlank(),modifier=Modifier.fillMaxWidth()){Text("Tạo lịch")}
        }
    }
}

/** Staff report reads only authorized adminList results, never owner accounting endpoints. */
@Composable
internal fun R93StaffWorkReport(api:ApiClient,p:MainActivity.Palette,lifecycle:Lifecycle,session:String,
    onDirectory:()->Unit,onLogin:()->Unit) {
    var period by remember(session){mutableStateOf("Ngày")}
    var anchor by remember(session){mutableStateOf(LocalDate.now(R93ParityPolicy.salonZone))}
    val range=R93ParityPolicy.range(period,anchor)
    var report by remember(session,range){mutableStateOf<List<JSONObject>?>(null)}
    var error by remember(session,range){mutableStateOf<String?>(null)}
    var busy by remember(session,range){mutableStateOf(false)}
    var refresh by remember(session){mutableIntStateOf(0)}
    var filter by remember(session,range){mutableStateOf("Còn lại")}
    var detail by remember(session,range){mutableStateOf<Pair<String,List<JSONObject>>?>(null)}
    val filters=listOf("Còn lại","Hoàn thành","Tất cả","Đang chờ","Chờ làm","Đã đến (tổng)","Đang làm","Không đến","Đã hủy","Cần kiểm tra")
    fun matches(b:JSONObject,f:String):Boolean {
        val cat=R93ReportReader.category(b)
        return when(f){"Còn lại"->cat in listOf("Đang chờ","Đã đến","Đang làm");"Tất cả"->true;"Chờ làm"->cat=="Đã đến";"Đã đến (tổng)"->cat in listOf("Đã đến","Đang làm","Hoàn thành");else->cat==f}
    }
    LaunchedEffect(session,range,refresh) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED){
            while(true){
                busy=true;error=null
                try {
                    report=withContext(Dispatchers.IO){
                        val scope=api.verifiedSessionScope()
                        check(scope.startsWith("staff\n"))
                        val values=rows(api.callArray("adminList",JSONArray().put(range.from.toString()).put(range.to.toString())))
                        val map=linkedMapOf<String,JSONObject>()
                        for(b in values){
                            val id=b.optString("id")
                            require(id.isNotBlank()&&range.contains(b.optString("date")))
                            val old=map.putIfAbsent(id,b);require(old==null||old.toString()==b.toString())
                            R93ReportReader.category(b)
                        }
                        check(api.verifiedSessionScope()==scope)
                        map.values.sortedWith(compareBy<JSONObject>{it.optString("date")}.thenBy{it.optString("time")}.thenBy{it.optString("id")})
                    }
                }catch(e:CancellationException){throw e}
                catch(e:ApiClient.AuthException){report=null;onLogin();return@repeatOnLifecycle}
                catch(_:Exception){error="Chưa xác minh được báo cáo công việc."}
                finally{busy=false}
                delay(if(error==null)60_000L else 15_000L)
            }
        }
    }
    val list=report
    LazyColumn(contentPadding=PaddingValues(14.dp),verticalArrangement=Arrangement.spacedBy(12.dp)){
        item {
            Text("Báo cáo công việc",fontSize=23.sp,fontWeight=FontWeight.SemiBold,color=p.ink)
            Text("Tiến độ chung của lịch được cấp quyền · không phải năng suất cá nhân",fontSize=12.sp,color=p.secondary)
            Row(horizontalArrangement=Arrangement.spacedBy(8.dp)){listOf("Ngày","Tuần","Tháng").forEach{value->FilterChip(selected=period==value,onClick={period=value},label={Text(value)},modifier=Modifier.weight(1f))}}
            Row(verticalAlignment=Alignment.CenterVertically){
                IconButton(onClick={anchor=R93ParityPolicy.shift(period,anchor,-1)}){Icon(Icons.Default.ChevronLeft,"Kỳ trước")}
                Text(range.from.format(shortDate)+" – "+range.to.format(fullDate),modifier=Modifier.weight(1f),color=p.ink,fontWeight=FontWeight.SemiBold)
                IconButton(onClick={anchor=R93ParityPolicy.shift(period,anchor,1)}){Icon(Icons.Default.ChevronRight,"Kỳ sau")}
                TextButton(onClick={anchor=LocalDate.now(R93ParityPolicy.salonZone)}){Text("Hiện tại")}
            }
        }
        item {
            if(busy) LinearProgressIndicator(Modifier.fillMaxWidth())
            error?.let{Text(it,color=MaterialTheme.colorScheme.error)}
            if(list!=null && (busy||error!=null))Text("Bản xác nhận trước · chỉ xem",fontSize=12.sp,color=p.secondary)
            if(list!=null){
                val completed=list.count{matches(it,"Hoàn thành")}
                val active=list.count{!matches(it,"Đã hủy")}
                Text("HOÀN THÀNH",fontSize=12.sp,color=p.accent,fontWeight=FontWeight.Bold)
                Text("$completed / $active",fontSize=32.sp,fontWeight=FontWeight.Bold,color=p.ink)
                LinearProgressIndicator(progress={if(active==0)0f else completed.toFloat()/active},modifier=Modifier.fillMaxWidth())
            }
            TextButton(onClick={refresh++},enabled=!busy){Text("Kiểm tra lại")}
        }
        item{
            filters.chunked(2).forEach{group->
                Row(horizontalArrangement=Arrangement.spacedBy(8.dp)){
                    group.forEach{f->Column(Modifier.weight(1f).clip(RoundedCornerShape(14.dp)).background(if(filter==f)p.accent.copy(alpha=.15f)else p.surface).clickable{filter=f}.padding(12.dp)){
                        Text(list?.count{matches(it,f)}?.toString()?:"—",fontWeight=FontWeight.Bold,fontSize=22.sp,color=p.ink)
                        Text(f,color=p.secondary,fontSize=12.sp)
                    }}
                    if(group.size==1)Spacer(Modifier.weight(1f))
                }
                Spacer(Modifier.height(6.dp))
            }
        }
        item{
            OutlinedButton(onClick=onDirectory,modifier=Modifier.fillMaxWidth()){Text("Tra cứu khách theo lịch")}
            Text("Chi tiết lịch · $filter",fontWeight=FontWeight.SemiBold,color=p.ink)
        }
        items(list?.filter{matches(it,filter)}.orEmpty()){b->
            Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(p.surface).padding(12.dp)){
                Text(b.optString("name").ifBlank{"Khách hàng"},fontWeight=FontWeight.Bold,color=p.ink)
                Text(b.optString("date")+" · "+b.optString("time")+"–"+b.optString("endTime"),color=p.accent,fontSize=13.sp)
                Text(b.optString("service")+" · "+R93ReportReader.category(b),color=p.secondary,fontSize=12.sp)
            }
        }
    }
}
