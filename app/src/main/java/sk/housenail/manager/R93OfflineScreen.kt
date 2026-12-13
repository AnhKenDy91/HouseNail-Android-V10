package sk.housenail.manager

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.time.Instant
import java.time.LocalDate
import java.time.format.DateTimeFormatter

/** Isolated native read-only workspace. No booking, points, QR, API or export controls. */
@Composable
internal fun R93OfflineScreen(p:MainActivity.Palette,grant:R93LocalStore.Grant,onLock:()->Unit,onReconnect:()->Unit) {
    var section by remember(grant){mutableStateOf("Lịch")}
    var day by remember(grant){mutableStateOf(LocalDate.now(R93ParityPolicy.salonZone))}
    var memberPage by remember(grant){mutableIntStateOf(1)}
    var historyInput by remember(grant){mutableStateOf("")}
    var historyPhone by remember(grant){mutableStateOf<String?>(null)}
    var period by remember(grant){mutableStateOf("Gần nhất")}
    var reportAnchor by remember(grant){mutableStateOf(LocalDate.now(R93ParityPolicy.salonZone))}
    val reportRange=if(period=="Gần nhất")null else R93ParityPolicy.range(period,reportAnchor)
    var data by remember(grant,section,day,memberPage,period,reportRange,historyPhone){mutableStateOf<JSONObject?>(null)}
    var loaded by remember(grant,section,day,memberPage,period,reportRange,historyPhone){mutableStateOf(false)}
    var active by remember(grant){mutableStateOf(true)}
    var query by remember(grant,section){mutableStateOf("")}
    val stamp=DateTimeFormatter.ofPattern("dd/MM/yyyy · HH:mm").withZone(R93ParityPolicy.salonZone)
    val dayFormat=DateTimeFormatter.ofPattern("dd/MM/yyyy")
    LaunchedEffect(grant){
        while(true){
            val valid=withContext(Dispatchers.IO){grant.same(R93LocalStore.grant())}
            if(!valid){active=false;data=null;onLock();break}
            delay(1000)
        }
    }
    LaunchedEffect(grant,section,day,memberPage,period,reportRange,historyPhone){
        val prefix=if(grant.staff())"staff-report" else "report"
        val slot=when(section){
            "Lịch"->"calendar:"+day
            "Khách"->"members:"+memberPage
            "Lịch sử"->if(grant.staff())return@LaunchedEffect else historyPhone?.let{"history:"+it}?:"history:latest"
            else->reportRange?.let{"$prefix:${it.from}:${it.to}"}?:"$prefix:latest"
        }
        data=withContext(Dispatchers.IO){
            R93LocalStore.display(grant,slot)?:if(section=="Khách"&&memberPage==1)R93LocalStore.display(grant,"members")else null
        }
        loaded=true
    }
    val value=data?.optJSONObject("value")
    val rows=value?.optJSONArray("rows")?.let{a->(0 until a.length()).mapNotNull{a.optJSONObject(it)}}.orEmpty()
    val visible=rows.filter{query.isBlank()||listOf("name","service","time").any{k->it.optString(k).contains(query.trim(),ignoreCase=true)}}
    if(!active)return
    Column(Modifier.fillMaxSize().background(p.paper).statusBarsPadding().navigationBarsPadding().padding(16.dp),verticalArrangement=Arrangement.spacedBy(9.dp)){
        Text("HOUSE NAIL",color=p.accent,fontSize=11.sp,fontWeight=FontWeight.Bold,letterSpacing=2.sp)
        Text("Dữ liệu ngoại tuyến",color=p.ink,fontSize=24.sp,fontWeight=FontWeight.SemiBold)
        Text("Chỉ xem · "+if(grant.staff())"Nhân viên" else "Chủ tiệm",color=p.accent,fontWeight=FontWeight.Bold)
        Text("Phiên xem đến "+stamp.format(Instant.ofEpochMilli(grant.expiresAt()))+". Không phải dữ liệu mới nhất.",color=p.secondary,fontSize=12.sp)
        Row(horizontalArrangement=Arrangement.spacedBy(8.dp)){
            OutlinedButton(onClick=onLock,modifier=Modifier.weight(1f)){Text("Khóa")}
            Button(onClick=onReconnect,modifier=Modifier.weight(1f)){Text("Kết nối lại")}
        }
        Row(horizontalArrangement=Arrangement.spacedBy(5.dp)){
            (listOf("Lịch","Khách","Báo cáo")+(if(grant.staff())emptyList()else listOf("Lịch sử"))).forEach{s->
                FilterChip(selected=section==s,onClick={section=s;query=""},label={Text(s)},modifier=Modifier.weight(1f))
            }
        }
        if(section=="Lịch"){
            Row(verticalAlignment=Alignment.CenterVertically){
                TextButton(onClick={day=day.minusDays(1)}){Text("Trước")}
                Text(day.format(dayFormat),Modifier.weight(1f),color=p.ink,fontWeight=FontWeight.SemiBold)
                TextButton(onClick={day=day.plusDays(1)}){Text("Sau")}
            }
        }
        if(section=="Khách"){
            Row(verticalAlignment=Alignment.CenterVertically){
                TextButton(onClick={memberPage--;query=""},enabled=memberPage>1){Text("Trước")}
                Text("Trang "+memberPage,Modifier.weight(1f),fontWeight=FontWeight.SemiBold,color=p.ink)
                val size=value?.optInt("pageSize",0)?:0
                val total=value?.optInt("total",0)?:0
                TextButton(onClick={memberPage++;query=""},enabled=memberPage<100&&size>0&&memberPage.toLong()*size<total){Text("Sau")}
            }
        }
        if(section=="Lịch sử"&&!grant.staff()){
            OutlinedTextField(historyInput,{historyInput=it.take(24)},label={Text("Số điện thoại đã xem trước đó")},singleLine=true,modifier=Modifier.fillMaxWidth())
            Row(horizontalArrangement=Arrangement.spacedBy(8.dp)){
                TextButton(onClick={historyPhone=null;historyInput=""}){Text("Gần nhất")}
                Button(onClick={historyPhone=R96CustomerHistoryPolicy.key(historyInput)},enabled=R96CustomerHistoryPolicy.key(historyInput)!=null){Text("Tìm lịch sử")}
            }
            value?.let{v->
                Text("Khách "+v.optString("label")+" · "+v.optInt("page")+" trang đã lưu",color=p.ink)
                Text("Hoàn thành: "+(if(v.has("arrived"))v.optInt("arrived").toString()else "—")+
                    " · Không đến: "+(if(v.has("noShows"))v.optInt("noShows").toString()else "—"),color=p.secondary,fontSize=12.sp)
                if(v.optBoolean("hasMore"))Text("Chưa lưu toàn bộ lịch sử.",color=p.secondary,fontSize=12.sp)
            }
        }
        if(section=="Báo cáo"){
            Row(horizontalArrangement=Arrangement.spacedBy(4.dp)){
                (listOf("Gần nhất","Ngày","Tuần","Tháng")+(if(grant.staff())emptyList()else listOf("Năm"))).forEach{s->
                    FilterChip(selected=period==s,onClick={period=s},label={Text(s,fontSize=10.sp)},modifier=Modifier.weight(1f))
                }
            }
            reportRange?.let{range->
                Row(verticalAlignment=Alignment.CenterVertically){
                    TextButton(onClick={reportAnchor=R93ParityPolicy.shift(period,reportAnchor,-1)}){Text("Trước")}
                    Text(range.from.format(dayFormat)+" – "+range.to.format(dayFormat),Modifier.weight(1f),fontSize=12.sp,color=p.ink)
                    TextButton(onClick={reportAnchor=R93ParityPolicy.shift(period,reportAnchor,1)}){Text("Sau")}
                }
            }
        }
        if(!loaded)LinearProgressIndicator(Modifier.fillMaxWidth())
        if(loaded&&value==null)Text("Chưa có dữ liệu đã lưu cho mục này.",color=p.secondary)
        data?.let{record->Text("Đã lưu "+stamp.format(Instant.ofEpochMilli(record.getLong("at"))),color=p.secondary,fontSize=12.sp)}
        if(section=="Báo cáo"&&value!=null){
            Text("Kỳ "+value.optString("from")+" – "+value.optString("to"),color=p.ink)
            val metrics=if(grant.staff())listOf("Tổng lịch" to "bookings","Hoàn thành" to "completed","Còn lại" to "remaining","Đã hủy" to "cancelled","Cần kiểm tra" to "review")
                else listOf("Lượt phục vụ" to "visits","Tổng lịch" to "bookings","Hoàn thành" to "completed","Đến trực tiếp" to "direct")
            metrics.forEach{(label,key)->
                Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(p.surface).padding(14.dp),verticalAlignment=Alignment.CenterVertically){
                    Text(label,Modifier.weight(1f),color=p.ink);Text(if(value.has(key))value.optInt(key).toString() else "—",color=p.accent,fontWeight=FontWeight.Bold,fontSize=21.sp)
                }
            }
        }else if(section!="Báo cáo"&&value!=null){
            if(section=="Khách")Text("Trang ${memberPage} đã lưu: ${rows.size} mục · tổng danh sách lúc xác nhận: ${value.optInt("total")}.",fontSize=12.sp,color=p.secondary)
            OutlinedTextField(query,{query=it},label={Text("Tìm trong dữ liệu đã lưu")},singleLine=true,modifier=Modifier.fillMaxWidth())
            LazyColumn(Modifier.weight(1f),verticalArrangement=Arrangement.spacedBy(8.dp)){
                if(visible.isEmpty())item{Text("Không có mục phù hợp trong bản đã lưu.",color=p.secondary)}
                items(visible){row->
                    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(p.surface).padding(12.dp)){
                        Text(if(section=="Lịch sử")runCatching{LocalDate.parse(row.optString("date")).format(dayFormat)}.getOrDefault(row.optString("date"))
                            else row.optString("name").ifBlank{"Khách hàng"},color=p.ink,fontWeight=FontWeight.SemiBold)
                        if(section=="Lịch"||section=="Lịch sử"){
                            Text(row.optString("time")+" – "+row.optString("endTime")+" · "+row.optString("category"),color=p.accent,fontSize=13.sp)
                            Text(row.optString("service"),color=p.secondary,fontSize=12.sp)
                        }else{
                            val points=row.optInt("points",-1)
                            val visits=row.optInt("totalVisits",-1)
                            Text("Điểm: "+(if(points<0)"—" else points.toString())+" · Lượt: "+(if(visits<0)"—" else visits.toString()),color=p.secondary,fontSize=12.sp)
                            val status=row.optString("lockStatus")
                            if(status.isNotBlank())Text(if(status=="locked")"Thẻ đã khóa" else if(status=="active")"Thẻ hoạt động" else "Trạng thái chưa xác định",color=p.secondary,fontSize=11.sp)
                        }
                    }
                }
            }
        }
    }
}
