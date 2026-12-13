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
    var data by remember(grant,section,day){mutableStateOf<JSONObject?>(null)}
    var loaded by remember(grant,section,day){mutableStateOf(false)}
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
    LaunchedEffect(grant,section,day){
        val slot=when(section){"Lịch"->"calendar:"+day;"Khách"->"members";else->"report:latest"}
        data=withContext(Dispatchers.IO){R93LocalStore.display(grant,slot)}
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
            (if(grant.staff())listOf("Lịch","Khách")else listOf("Lịch","Khách","Báo cáo")).forEach{s->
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
        if(!loaded)LinearProgressIndicator(Modifier.fillMaxWidth())
        if(loaded&&value==null)Text("Chưa có dữ liệu đã lưu cho mục này.",color=p.secondary)
        data?.let{record->Text("Đã lưu "+stamp.format(Instant.ofEpochMilli(record.getLong("at"))),color=p.secondary,fontSize=12.sp)}
        if(section=="Báo cáo"&&value!=null){
            Text("Kỳ "+value.optString("from")+" – "+value.optString("to"),color=p.ink)
            listOf("Lượt phục vụ" to "visits","Tổng lịch" to "bookings","Hoàn thành" to "completed","Đến trực tiếp" to "direct").forEach{(label,key)->
                Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(p.surface).padding(14.dp),verticalAlignment=Alignment.CenterVertically){
                    Text(label,Modifier.weight(1f),color=p.ink);Text(value.optInt(key).toString(),color=p.accent,fontWeight=FontWeight.Bold,fontSize=21.sp)
                }
            }
        }else if(section!="Báo cáo"&&value!=null){
            if(section=="Khách")Text("Trang đã lưu: ${rows.size} / ${value.optInt("total")} thẻ. Không phải toàn bộ danh sách.",fontSize=12.sp,color=p.secondary)
            OutlinedTextField(query,{query=it},label={Text("Tìm trong dữ liệu đã lưu")},singleLine=true,modifier=Modifier.fillMaxWidth())
            LazyColumn(Modifier.weight(1f),verticalArrangement=Arrangement.spacedBy(8.dp)){
                if(visible.isEmpty())item{Text("Không có mục phù hợp trong bản đã lưu.",color=p.secondary)}
                items(visible){row->
                    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(p.surface).padding(12.dp)){
                        Text(row.optString("name").ifBlank{"Khách hàng"},color=p.ink,fontWeight=FontWeight.SemiBold)
                        if(section=="Lịch"){
                            Text(row.optString("time")+" – "+row.optString("endTime")+" · "+row.optString("category"),color=p.accent,fontSize=13.sp)
                            Text(row.optString("service"),color=p.secondary,fontSize=12.sp)
                        }else{
                            val points=row.optInt("points",-1)
                            val visits=row.optInt("totalVisits",-1)
                            Text("Điểm: "+(if(points<0)"—" else points.toString())+" · Lượt: "+(if(visits<0)"—" else visits.toString()),color=p.secondary,fontSize=12.sp)
                        }
                    }
                }
            }
        }
    }
}
