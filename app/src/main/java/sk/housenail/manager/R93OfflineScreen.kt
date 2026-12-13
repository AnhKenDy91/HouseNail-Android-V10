package sk.housenail.manager

import android.app.DatePickerDialog
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextAlign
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
    val context=LocalContext.current
    var section by remember(grant){mutableStateOf("Lịch")}
    var statusFilter by remember(grant,section){mutableStateOf("Tất cả")}
    var day by remember(grant){mutableStateOf(LocalDate.now(R93ParityPolicy.salonZone))}
    var memberPage by remember(grant){mutableIntStateOf(1)}
    var historyInput by remember(grant){mutableStateOf("")}
    var historyPhone by remember(grant){mutableStateOf<String?>(null)}
    var historyRef by remember(grant){mutableStateOf<String?>(null)}
    var reportPane by remember(grant){mutableStateOf("Lịch hẹn")}
    var selectedSlot by remember(grant,section){mutableStateOf<String?>(null)}
    var slots by remember(grant,section){mutableStateOf<List<String>>(emptyList())}
    var slotsOpen by remember(grant,section){mutableStateOf(false)}
    var period by remember(grant){mutableStateOf("Gần nhất")}
    var reportAnchor by remember(grant){mutableStateOf(LocalDate.now(R93ParityPolicy.salonZone))}
    val reportRange=if(period=="Gần nhất")null else R93ParityPolicy.range(period,reportAnchor)
    var data by remember(grant,section,day,memberPage,period,reportRange,historyPhone,historyRef,selectedSlot){mutableStateOf<JSONObject?>(null)}
    var loaded by remember(grant,section,day,memberPage,period,reportRange,historyPhone,historyRef,selectedSlot){mutableStateOf(false)}
    var selectedMember by remember(grant,section,day,memberPage,period,reportRange,historyPhone,historyRef,selectedSlot){mutableStateOf<JSONObject?>(null)}
    var clock by remember(grant){mutableLongStateOf(System.currentTimeMillis())}
    var active by remember(grant){mutableStateOf(true)}
    var query by remember(grant,section){mutableStateOf("")}
    val stamp=DateTimeFormatter.ofPattern("dd/MM/yyyy · HH:mm").withZone(R93ParityPolicy.salonZone)
    val dayFormat=DateTimeFormatter.ofPattern("dd/MM/yyyy")
    LaunchedEffect(grant){
        while(true){
            val valid=withContext(Dispatchers.IO){grant.same(R93LocalStore.grant())}
            if(!valid){active=false;onLock();break}
            clock=System.currentTimeMillis()
            delay(1000)
        }
    }
    LaunchedEffect(grant,section){
        val prefix=when(section){
            "Lịch"->"calendar:"
            "Khách"->"members:"
            "Báo cáo"->if(grant.staff())"staff-report:" else "report:"
            else->null
        }
        slots=if(prefix==null)emptyList()else withContext(Dispatchers.IO){R93LocalStore.savedSlots(grant,prefix)}
    }
    LaunchedEffect(grant,section,day,memberPage,period,reportRange,historyPhone,historyRef,selectedSlot){
        val prefix=if(grant.staff())"staff-report" else "report"
        val slot=when(section){
            "Lịch"->"calendar:"+day
            "Khách"->"members:"+memberPage
            "Lịch sử"->if(grant.staff())return@LaunchedEffect else historyPhone?.let{"history:"+it}?:"history:latest"
            else->selectedSlot?:reportRange?.let{"$prefix:${it.from}:${it.to}"}?:"$prefix:latest"
        }
        data=withContext(Dispatchers.IO){
            if(section=="Lịch sử"&&historyRef!=null)R93LocalStore.historyByReference(grant,historyRef)
            else R93LocalStore.display(grant,slot)?:if(section=="Khách"&&memberPage==1)R93LocalStore.display(grant,"members")else null
        }
        loaded=true
    }
    val currentData=data?.takeIf{record->
        val at=record.optLong("at",-1L);val until=record.optLong("expiresAt",-1L)
        at>0&&clock>=at&&clock<until
    }
    LaunchedEffect(data,currentData){if(currentData==null)selectedMember=null}
    val value=currentData?.optJSONObject("value")
    val rows=value?.optJSONArray("rows")?.let{a->(0 until a.length()).mapNotNull{a.optJSONObject(it)}}.orEmpty()
    val visible=rows.filter{row->
        (statusFilter=="Tất cả"||R96StaffReportPolicy.matches(row.optString("category"),statusFilter))&&
            (if(section=="Khách")R107OfflineMember.matches(row.optString("name"),row.optString("last4"),query)
            else query.isBlank()||listOf("name","service","time","date").any{k->R107OfflineMember.normalized(row.optString(k)).contains(R107OfflineMember.normalized(query))})
    }
    fun chooseDate(initial:LocalDate,apply:(LocalDate)->Unit){
        DatePickerDialog(context,{_,y,m,d->apply(LocalDate.of(y,m+1,d))},initial.year,initial.monthValue-1,initial.dayOfMonth).show()
    }
    fun number(value:JSONObject,key:String):String =
        (value.opt(key) as? Number)?.toLong()?.takeIf{it>=0}?.toString()?:"—"
    if(!active)return
    fun slotLabel(key:String):String=key.substringAfter(':').split(':').joinToString(" – "){part->
        runCatching{LocalDate.parse(part).format(dayFormat)}.getOrDefault(part)
    }
    if(currentData!=null&&section=="Khách")selectedMember?.let{member->
        AlertDialog(onDismissRequest={selectedMember=null},title={Text("Thẻ đã lưu")},text={
            Column(verticalArrangement=Arrangement.spacedBy(8.dp)){
                Text(member.optString("name").ifBlank{"Khách hàng"},fontWeight=FontWeight.Bold,color=p.ink)
                Text(member.optString("last4").takeIf{it.matches(Regex("[0-9]{4}"))}?.let{"Điện thoại: •••• $it"}?:"Điện thoại: —")
                Text("Tích lũy: "+R107OfflineMember.cycle(member))
                Text("Tổng lượt: "+number(member,"totalVisits"))
                Text("Đã dùng ưu đãi: "+number(member,"rewardsRedeemed"))
                Text("Hạng: "+R107OfflineMember.tier(member))
                Text(when(member.optString("lockStatus")){"locked"->"Thẻ đã khóa";"active"->"Thẻ hoạt động";else->"Trạng thái chưa xác định"})
                Text("Bản đã lưu · chỉ xem. Không dùng để tích điểm hoặc xác nhận thẻ.",fontSize=12.sp,color=p.secondary)
            }
        },confirmButton={TextButton(onClick={selectedMember=null}){Text("Đóng")}},dismissButton={
            val reference=member.optString("historyRef")
            if(!grant.staff()&&R107OfflineCatalog.historyRef(reference))TextButton(onClick={
                selectedMember=null;historyRef=reference;historyPhone=null;historyInput="";section="Lịch sử"
            }){Text("Xem lịch sử đã lưu")}
        })
    }
    LazyColumn(Modifier.fillMaxSize().background(p.paper).statusBarsPadding().navigationBarsPadding(),
        contentPadding=PaddingValues(16.dp),verticalArrangement=Arrangement.spacedBy(9.dp)){
      item {
       Column(verticalArrangement=Arrangement.spacedBy(9.dp)){
        Text("HOUSE NAIL",color=p.accent,fontSize=11.sp,fontWeight=FontWeight.Bold,letterSpacing=2.sp)
        Text("Ngoại tuyến · chỉ xem",color=p.ink,fontSize=24.sp,fontWeight=FontWeight.SemiBold)
        Text("Chỉ xem · "+if(grant.staff())"Nhân viên" else "Chủ tiệm",color=p.accent,fontWeight=FontWeight.Bold)
        Text("Phiên xem đến "+stamp.format(Instant.ofEpochMilli(grant.expiresAt()))+". Không phải dữ liệu mới nhất.",color=p.secondary,fontSize=12.sp)
        Row(horizontalArrangement=Arrangement.spacedBy(8.dp)){
            OutlinedButton(onClick=onLock,modifier=Modifier.weight(1f)){Text("Khóa")}
            Button(onClick=onReconnect,modifier=Modifier.weight(1f)){Text("Kết nối lại")}
        }
        Row(Modifier.horizontalScroll(rememberScrollState()),horizontalArrangement=Arrangement.spacedBy(5.dp)){
            (listOf("Lịch","Khách","Báo cáo")+(if(grant.staff())emptyList()else listOf("Lịch sử"))).forEach{s->
                FilterChip(selected=section==s,onClick={section=s;query="";statusFilter="Tất cả";selectedMember=null;reportPane="Lịch hẹn"},label={Text(s)})
            }
        }
        if(slots.isNotEmpty()){
            Box{
                OutlinedButton(onClick={slotsOpen=true},modifier=Modifier.fillMaxWidth()){Text("Chọn dữ liệu đã lưu (${slots.size})")}
                DropdownMenu(expanded=slotsOpen,onDismissRequest={slotsOpen=false}){
                    slots.forEach{key->
                        DropdownMenuItem(text={Text(slotLabel(key))},onClick={
                            slotsOpen=false;query="";statusFilter="Tất cả"
                            when(section){
                                "Lịch"->day=LocalDate.parse(key.substringAfter(':'))
                                "Khách"->memberPage=key.substringAfter(':').toInt()
                                "Báo cáo"->{selectedSlot=key;period="Gần nhất"}
                            }
                        })
                    }
                }
            }
        }
        if(section=="Lịch"){
            Row(verticalAlignment=Alignment.CenterVertically){
                TextButton(onClick={day=day.minusDays(1)}){Text("Trước")}
                TextButton(onClick={chooseDate(day){day=it}},modifier=Modifier.weight(1f)){
                    Text(day.format(dayFormat),color=p.ink,fontWeight=FontWeight.SemiBold)
                }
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
                TextButton(onClick={historyPhone=null;historyRef=null;historyInput=""}){Text("Gần nhất")}
                Button(onClick={historyRef=null;historyPhone=R96CustomerHistoryPolicy.key(historyInput)},enabled=R96CustomerHistoryPolicy.key(historyInput)!=null){Text("Tìm lịch sử")}
            }
            value?.let{v->
                Text("Khách "+v.optString("label")+" · "+v.optInt("page")+" trang đã lưu",color=p.ink)
                listOf("Tổng lịch" to "total","Đã đến (tổng)" to "checkedIn","Hoàn thành" to "arrived",
                    "Không đến" to "noShows","Đã hủy" to "cancelled").forEach{(label,key)->
                    Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.SpaceBetween){
                        Text(label,color=p.secondary,fontSize=13.sp);Text(number(v,key),color=p.ink,fontWeight=FontWeight.SemiBold)
                    }
                }
                Text("Tích lũy: "+R107OfflineMember.cycle(v),fontSize=13.sp,color=p.accent)
                if(v.optBoolean("hasMore"))Text("Chưa lưu toàn bộ lịch sử.",color=p.secondary,fontSize=12.sp)
            }
        }
        if(section=="Báo cáo"){
            Row(Modifier.horizontalScroll(rememberScrollState()),horizontalArrangement=Arrangement.spacedBy(4.dp)){
                (listOf("Gần nhất","Ngày","Tuần","Tháng")+(if(grant.staff())emptyList()else listOf("Năm"))).forEach{s->
                    FilterChip(selected=period==s&&selectedSlot==null,onClick={selectedSlot=null;period=s;query="";statusFilter="Tất cả"},label={Text(s,fontSize=12.sp)})
                }
            }
            if(selectedSlot!=null)Text("Kỳ đã lưu: "+slotLabel(selectedSlot!!),color=p.ink,fontWeight=FontWeight.SemiBold)
            if(!grant.staff())Row(Modifier.horizontalScroll(rememberScrollState()),horizontalArrangement=Arrangement.spacedBy(5.dp)){
                listOf("Lịch hẹn","Lượt phục vụ","Phân công").forEach{pane->
                    FilterChip(selected=reportPane==pane,onClick={reportPane=pane;query="";statusFilter="Tất cả"},label={Text(pane,fontSize=12.sp)})
                }
            }
            reportRange?.takeIf{selectedSlot==null}?.let{range->
                Row(verticalAlignment=Alignment.CenterVertically){
                    TextButton(onClick={reportAnchor=R96StaffReportPolicy.shift(period,range,-1)}){Text("Trước")}
                    TextButton(onClick={chooseDate(reportAnchor){reportAnchor=it}},modifier=Modifier.weight(1f)){
                        Text(R96StaffReportPolicy.dateLabel(range),fontSize=12.sp,color=p.ink,textAlign=TextAlign.Center)
                    }
                    TextButton(onClick={reportAnchor=R96StaffReportPolicy.shift(period,range,1)}){Text("Sau")}
                }
            }
        }
        if(!loaded)LinearProgressIndicator(Modifier.fillMaxWidth())
        if(loaded&&value==null)Text("Chưa có dữ liệu đã lưu cho mục này.",color=p.secondary)
        currentData?.let{record->Text("Đã lưu "+stamp.format(Instant.ofEpochMilli(record.getLong("at"))),color=p.secondary,fontSize=12.sp)}
        if(value!=null&&section in listOf("Lịch","Báo cáo")){
            val counts=if(section=="Lịch"){
                val categories=rows.map{it.optString("category")}
                JSONObject().put("bookings",rows.size)
                    .put("completed",categories.count{R96StaffReportPolicy.matches(it,"Hoàn thành")})
                    .put("attended",categories.count{R96StaffReportPolicy.matches(it,"Đã đến (tổng)")})
                    .put("remaining",categories.count{R96StaffReportPolicy.matches(it,"Còn lại")})
                    .put("noShows",categories.count{it=="Không đến"})
                    .put("cancelled",categories.count{it=="Đã hủy"})
                    .put("review",categories.count{it=="Cần kiểm tra"})
            }else value
            if(section=="Báo cáo")Text("Kỳ "+value.optString("from")+" – "+value.optString("to"),color=p.ink,fontWeight=FontWeight.SemiBold)
            listOf("Còn phải phục vụ" to "remaining","Hoàn thành" to "completed","Đã đến (tổng)" to "attended",
                "Tổng lịch" to "bookings","Không đến" to "noShows","Đã hủy" to "cancelled").chunked(2).forEach{group->
                Row(horizontalArrangement=Arrangement.spacedBy(8.dp)){
                    group.forEach{(label,key)->
                        Column(Modifier.weight(1f).clip(RoundedCornerShape(15.dp)).background(p.surface).padding(13.dp),
                            verticalArrangement=Arrangement.spacedBy(5.dp)){
                            Text(label,fontSize=12.sp,color=p.secondary)
                            Text(number(counts,key),fontSize=27.sp,fontWeight=FontWeight.SemiBold,color=p.ink)
                        }
                    }
                }
            }
            if(counts.optInt("review",0)>0)Text(number(counts,"review")+" lịch cần kiểm tra trạng thái",fontSize=12.sp,color=p.secondary)
            if(section=="Báo cáo"&&!grant.staff()){
                listOf("Lượt phục vụ" to "visits","Qua đặt lịch" to "bookingVisits","Đến trực tiếp" to "direct").forEach{(label,key)->
                    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(p.surface).padding(12.dp),verticalAlignment=Alignment.CenterVertically){
                        Text(label,Modifier.weight(1f),color=p.ink)
                        Text(number(value,key),color=p.accent,fontWeight=FontWeight.Bold)
                    }
                }
            }
        }
        if(value!=null&&section=="Báo cáo"&&!grant.staff()){
            val accounting=value.optJSONObject("accountingDisplay")
            if(reportPane=="Lượt phục vụ"){
                accounting?.let{a->
                    listOf("Số người đặt lịch" to "bookedPeople","Số người thực tế đã xác nhận" to "confirmedActualPeople",
                        "Lịch chưa xác nhận số người" to "unknownActualAppointments").forEach{(label,key)->
                        Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.SpaceBetween){
                            Text(label,Modifier.weight(1f),fontSize=13.sp,color=p.secondary)
                            Text(number(a,key),fontWeight=FontWeight.SemiBold,color=p.ink)
                        }
                    }
                    Text("Điểm tích lũy không đồng nghĩa số người.",fontSize=12.sp,color=p.secondary)
                }
                val visits=value.optJSONArray("visitRows")
                Text(if(visits==null)"Chưa có chi tiết lượt phục vụ. Mở báo cáo khi có mạng để lưu."
                    else "Đã lưu ${visits.length()}/"+number(value,"visits")+" lượt phục vụ.",color=p.secondary,fontSize=12.sp)
            }
            if(reportPane=="Phân công"){
                val assignment=value.optJSONObject("assignmentDisplay")
                if(assignment==null)Text("Chưa có số liệu phân công đã lưu.",color=p.secondary)
                else{
                    listOf("Có phân công" to "uniqueAssigned","Chưa phân công" to "unassigned","Lịch chung" to "shared").forEach{(label,key)->
                        Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.SpaceBetween){
                            Text(label,color=p.secondary);Text(number(assignment,key),color=p.ink,fontWeight=FontWeight.SemiBold)
                        }
                    }
                    Text("Một lịch chung có thể được tính cho nhiều nhân viên; không phải năng suất cá nhân.",fontSize=12.sp,color=p.secondary)
                    Text("Đã lưu "+(assignment.optJSONArray("rows")?.length()?:0)+"/"+number(assignment,"totalStaff")+" nhân viên.",fontSize=12.sp,color=p.secondary)
                }
            }
        }
        if(value!=null&&(section!="Báo cáo"||reportPane=="Lịch hẹn"||grant.staff())){
            if(section=="Khách")Text("Trang ${memberPage} đã lưu: ${rows.size} mục · tổng danh sách lúc xác nhận: "+number(value,"total")+".",fontSize=12.sp,color=p.secondary)
            if(section=="Báo cáo"){
                if(!value.has("rows"))Text("Bản báo cáo cũ chỉ lưu tổng số. Mở báo cáo khi có mạng để lưu chi tiết mới.",fontSize=12.sp,color=p.secondary)
                else Text("Đã lưu ${rows.size}/"+number(value,"bookings")+" dòng lịch. Chỉ xem phần đã lưu; tổng số ở trên là cả kỳ.",fontSize=12.sp,color=p.secondary)
            }
            if(section!="Khách"&&value.has("rows")){
                Row(Modifier.horizontalScroll(rememberScrollState()),horizontalArrangement=Arrangement.spacedBy(6.dp)){
                    R96StaffReportPolicy.filters.forEach{f->FilterChip(selected=statusFilter==f,onClick={statusFilter=f},label={Text(f,fontSize=12.sp)})}
                }
            }
            if(value.has("rows"))OutlinedTextField(query,{query=it.take(160)},label={Text(if(section=="Khách")"Tên hoặc 4 số cuối điện thoại" else "Tìm trong dữ liệu đã lưu")},singleLine=true,modifier=Modifier.fillMaxWidth())
        }
       }
      }
      if(value!=null&&section=="Báo cáo"&&!grant.staff()&&reportPane=="Lượt phục vụ"){
        val visits=value.optJSONArray("visitRows")
        val list=visits?.let{a->(0 until a.length()).mapNotNull{a.optJSONObject(it)}}.orEmpty()
        if(visits!=null&&list.isEmpty())item{Text("Không có lượt phục vụ trong bản đã lưu.",color=p.secondary)}
        items(list){row->
            Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(p.surface).padding(12.dp),verticalArrangement=Arrangement.spacedBy(4.dp)){
                Text(row.optString("name").ifBlank{"Khách hàng"},color=p.ink,fontWeight=FontWeight.SemiBold)
                val date=row.optString("date")
                Text(runCatching{LocalDate.parse(date).format(dayFormat)}.getOrDefault(date)+" · "+row.optString("time"),color=p.accent,fontSize=13.sp)
                Text(row.optString("sourceLabel"),color=p.secondary,fontSize=12.sp)
                if(row.optString("service").isNotBlank())Text(row.optString("service"),fontSize=12.sp,color=p.secondary)
                Text("Điểm: "+number(row,"points"),fontSize=12.sp,color=p.secondary)
            }
        }
      }
      if(value!=null&&section=="Báo cáo"&&!grant.staff()&&reportPane=="Phân công"){
        val assignment=value.optJSONObject("assignmentDisplay")
        val staff=assignment?.optJSONArray("rows")?.let{a->(0 until a.length()).mapNotNull{a.optJSONObject(it)}}.orEmpty()
        items(staff){row->
            Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(p.surface).padding(12.dp),verticalArrangement=Arrangement.spacedBy(4.dp)){
                Text(row.optString("name").ifBlank{"Nhân viên"},color=p.ink,fontWeight=FontWeight.SemiBold)
                if(row.optBoolean("disabled"))Text("Ngừng hoạt động",fontSize=12.sp,color=p.secondary)
                Text("Được giao "+number(row,"assigned")+" · Hoàn thành "+number(row,"completed")+" · Còn lại "+number(row,"remaining"),fontSize=12.sp,color=p.secondary)
                Text("Không đến "+number(row,"noShow")+" · Hủy "+number(row,"cancelled")+" · Kiểm tra "+number(row,"review"),fontSize=12.sp,color=p.secondary)
            }
        }
      }
      if(value!=null&&value.has("rows")&&(section!="Báo cáo"||grant.staff()||reportPane=="Lịch hẹn")){
        if(visible.isEmpty())item{Text("Không có mục phù hợp trong bản đã lưu.",color=p.secondary)}
        items(visible){row->
            Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(p.surface).padding(12.dp),
                verticalArrangement=Arrangement.spacedBy(4.dp)){
                val date=row.optString("date")
                val formatted=runCatching{LocalDate.parse(date).format(dayFormat)}.getOrDefault(date)
                Text(if(section=="Lịch sử")formatted else row.optString("name").ifBlank{"Khách hàng"},color=p.ink,fontWeight=FontWeight.SemiBold)
                if(section!="Khách"){
                    if(section=="Báo cáo")Text(formatted,fontSize=12.sp,color=p.secondary)
                    Text(row.optString("time")+" – "+row.optString("endTime")+" · "+row.optString("category"),color=p.accent,fontSize=13.sp)
                    Text(row.optString("service"),color=p.secondary,fontSize=12.sp)
                }else{
                    val last4=row.optString("last4")
                    if(last4.matches(Regex("[0-9]{4}")))Text("•••• $last4",color=p.secondary,fontSize=12.sp)
                    Text("Tích lũy: "+R107OfflineMember.cycle(row)+" · Tổng lượt: "+number(row,"totalVisits"),color=p.secondary,fontSize=12.sp)
                    TextButton(onClick={selectedMember=row}){Text("Xem thẻ đã lưu")}
                    val status=row.optString("lockStatus")
                    if(status.isNotBlank())Text(if(status=="locked")"Thẻ đã khóa" else if(status=="active")"Thẻ hoạt động" else "Trạng thái chưa xác định",color=p.secondary,fontSize=11.sp)
                }
            }
        }
      }
    }
}
