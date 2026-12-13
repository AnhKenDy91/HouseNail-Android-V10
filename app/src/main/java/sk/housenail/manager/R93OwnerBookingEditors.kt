package sk.housenail.manager

import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.UUID

/** Owner-only native R89 assignment editor; follows the iOS version/revision guards. */
internal object R93OwnerBookingPolicy {
    data class Staff(val id:String,val name:String,val disabled:Boolean)
    data class Assignment(val id:String,val date:String,val time:String,val end:String,val service:String,
        val people:Int,val version:Int?,val revision:Int?,val category:String,val selected:Set<String>,val staff:List<Staff>) {
        val editable get()=version!=null&&version>=0&&revision!=null&&revision in 0 until Int.MAX_VALUE&&category !in setOf("Hoàn thành","Không đến","Đã hủy")
        fun canSave(ids:Set<String>)=editable&&ids!=selected&&ids.size<=minOf(5,people)&&ids.all{id->staff.any{it.id==id&&!it.disabled}}
    }
    fun int(j:JSONObject,key:String):Int{
        val value=j.get(key) as? Number?:error("Phản hồi không hợp lệ.")
        val n=value.toInt();require(value.toDouble()==n.toDouble());return n
    }
    fun string(j:JSONObject,key:String)=j.get(key) as? String?:error("Phản hồi không hợp lệ.")
    private fun ids(a:JSONArray)=List(a.length()){a.get(it) as? String?:error("Danh sách nhân viên không hợp lệ.")}
    fun assignment(raw:JSONObject,bookingId:String,day:String):Assignment{
        val rows=R93ReportReader.rows(raw.getJSONArray("rows"))
        val keys=rows.map{string(it,"id")}
        require(keys.all{it.isNotBlank()}&&keys.distinct().size==keys.size&&rows.all{string(it,"date")==day&&it.opt("localSnapshotOnly")!=true})
        val b=rows.single{string(it,"id")==bookingId}
        val selected=ids(b.getJSONArray("staffIds"))
        require(selected.distinct().size==selected.size&&selected.all{it.isNotBlank()})
        val roster=R93ReportReader.rows(raw.getJSONArray("roster")).map{
            Staff(string(it,"id"),string(it,"name"),it.get("disabled") as? Boolean?:error("Phản hồi nhân viên không hợp lệ."))
        }.toMutableList()
        require(roster.all{it.id.isNotBlank()}&&roster.map{it.id}.distinct().size==roster.size)
        selected.filter{id->roster.none{it.id==id}}.forEach{roster.add(Staff(it,"Nhân viên không còn trong danh sách",true))}
        val version=if(b.isNull("version"))null else int(b,"version")
        val revision=if(b.isNull("operationRevision"))null else int(b,"operationRevision")
        val count=if(b.isNull("guestCount"))1 else maxOf(1,int(b,"guestCount"))
        return Assignment(bookingId,day,string(b,"time"),string(b,"endTime"),b.optString("service"),count,version,revision,R93ReportReader.category(b),selected.toSet(),roster)
    }
}
@Composable
private fun ownerOnline(lifecycle:Lifecycle):Boolean {
    val context=LocalContext.current
    var online by remember { mutableStateOf(false) }
    var resumed by remember { mutableStateOf(lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) }
    DisposableEffect(lifecycle){
        val observer=LifecycleEventObserver{_,event->when(event){
            Lifecycle.Event.ON_RESUME->resumed=true
            Lifecycle.Event.ON_PAUSE,Lifecycle.Event.ON_STOP->resumed=false
            else->Unit
        }}
        lifecycle.addObserver(observer);onDispose{lifecycle.removeObserver(observer)}
    }
    LaunchedEffect(context,resumed){
        online=false
        if(resumed){
            val cm=context.getSystemService(Context.CONNECTIVITY_SERVICE) as? android.net.ConnectivityManager
            while(true){
                online=cm?.getNetworkCapabilities(cm.activeNetwork)?.hasCapability(android.net.NetworkCapabilities.NET_CAPABILITY_VALIDATED)==true
                delay(1000)
            }
        }
    }
    return online&&resumed
}
private val ownerDayFormat=DateTimeFormatter.ofPattern("dd/MM/yyyy")
private fun formatOwnerDay(day:String)=runCatching{LocalDate.parse(day).format(ownerDayFormat)}.getOrDefault(day)

@Composable
internal fun R93AssignmentEditor(api:ApiClient,p:MainActivity.Palette,lifecycle:Lifecycle,session:String,
    bookingId:String,day:String,onClose:()->Unit,onChanged:()->Unit,onLogin:()->Unit){
    val scope=rememberCoroutineScope()
    val online=ownerOnline(lifecycle)
    var credential by remember(session,bookingId,day){mutableStateOf<HNNativeSession.Ticket?>(null)}
    var snapshot by remember(session,bookingId,day){mutableStateOf<R93OwnerBookingPolicy.Assignment?>(null)}
    var selected by remember(session,bookingId,day){mutableStateOf<Set<String>>(emptySet())}
    var verified by remember(session,bookingId,day){mutableStateOf(false)}
    var busy by remember(session,bookingId,day){mutableStateOf(false)}
    var message by remember(session,bookingId,day){mutableStateOf<String?>(null)}
    val editable=online&&verified&&!busy&&snapshot?.editable==true&&credential?.let(HNNativeSession::isCurrent)==true
    suspend fun read(t:HNNativeSession.Ticket)=withContext(Dispatchers.IO){
        check(HNNativeSession.isCurrent(t)&&api.verifiedSessionScope().startsWith("owner\n"))
        val result=api.callForSession(t,"adminOperations",JSONArray().put(day).put(day))
        R93OwnerBookingPolicy.assignment(result,bookingId,day)
    }
    fun load(){
        if(busy||!online)return
        busy=true;verified=false;message=null
        scope.launch{
            try{
                val t=withContext(Dispatchers.IO){HNNativeSession.current()}
                val value=read(t)
                check(HNNativeSession.isCurrent(t))
                credential=t;snapshot=value;selected=value.selected;verified=true
            }catch(e:CancellationException){throw e}
            catch(e:ApiClient.AuthException){onLogin()}
            catch(e:Exception){message=e.message?:"Chưa xác minh được phân công."}
            finally{busy=false}
        }
    }
    fun save(){
        val t=credential?:return
        val b=snapshot?:return
        if(!editable||!b.canSave(selected))return
        val ids=selected.toSortedSet()
        val version=b.version?:return
        val revision=b.revision?:return
        busy=true;verified=false;message=null
        scope.launch{
            try{
                val receipt=withContext(Dispatchers.IO){
                    check(HNNativeSession.isCurrent(t)&&api.verifiedSessionScope().startsWith("owner\n"))
                    api.callForSession(t,"adminOperationSave",JSONArray().put(JSONObject().put("id",bookingId)
                        .put("revision",revision).put("expectedVersion",version).put("staffIds",JSONArray().also{j->ids.forEach{j.put(it)}})))
                }
                check(HNNativeSession.isCurrent(t)&&receipt.optString("id")==bookingId&&R93OwnerBookingPolicy.int(receipt,"revision")==revision+1)
                val value=read(t)
                check(HNNativeSession.isCurrent(t)&&value.selected==ids&&(value.revision?:-1)>=revision+1)
                snapshot=value;selected=value.selected;verified=true;message="Đã xác nhận phân công trên máy chủ.";onChanged()
            }catch(e:CancellationException){throw e}
            catch(e:ApiClient.AuthException){onLogin()}
            catch(_:Exception){message="Chưa xác nhận được thao tác. Tải lại từ máy chủ trước khi lưu tiếp.";onChanged()}
            finally{busy=false}
        }
    }
    LaunchedEffect(online){if(!online)verified=false else if(!busy)load()}
    AlertDialog(onDismissRequest={if(!busy)onClose()},properties=DialogProperties(dismissOnBackPress=!busy,dismissOnClickOutside=!busy),
        title={Text("Phân công nhân viên")},
        text={
            Column(verticalArrangement=Arrangement.spacedBy(8.dp)){
                snapshot?.let{b->
                    Text(formatOwnerDay(b.date)+" · "+b.time+" – "+b.end,fontWeight=FontWeight.Bold,color=p.ink)
                    Text(b.service,color=p.secondary)
                    Text("Số người đăng ký: ${b.people} · Đã chọn: ${selected.size}",color=p.ink,fontSize=13.sp)
                    LazyColumn(Modifier.heightIn(max=300.dp),verticalArrangement=Arrangement.spacedBy(4.dp)){
                        items(b.staff,key={it.id}){staff->
                            Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically){
                                Checkbox(checked=staff.id in selected,onCheckedChange={checked->
                                    if(checked&&selected.size<minOf(5,b.people)&&!staff.disabled)selected=selected+staff.id
                                    else if(!checked)selected=selected-staff.id
                                },enabled=editable&&(!staff.disabled||staff.id in selected))
                                Text(staff.name+if(staff.disabled)" · Ngừng hoạt động" else "",color=p.ink,fontSize=14.sp)
                            }
                        }
                    }
                }
                Text("Máy chủ kiểm tra lịch trùng và phiên bản. Không tự cộng điểm hoặc hoàn thành lịch.",fontSize=12.sp,color=p.secondary)
                if(!verified)Text("Chưa xác minh mới nhất · chỉ xem",fontSize=12.sp,color=p.secondary)
                if(busy)LinearProgressIndicator(Modifier.fillMaxWidth())
                message?.let{Text(it,fontSize=13.sp,color=p.ink)}
                TextButton(onClick={load()},enabled=online&&!busy){Text("Tải lại từ máy chủ")}
            }
        },
        dismissButton={TextButton(onClick=onClose,enabled=!busy){Text("Đóng")}},
        confirmButton={TextButton(onClick={save()},enabled=editable&&snapshot?.canSave(selected)==true){Text("Lưu phân công")}})
}

/** Actual attendance changes are separate from booking capacity and loyalty. */
@Composable
internal fun R93AttendanceEditor(api:ApiClient,p:MainActivity.Palette,lifecycle:Lifecycle,session:String,
    entry:R93ReportReader.Entry,stillCurrent:()->Boolean,onClose:()->Unit,onChanged:()->Unit,onLogin:()->Unit){
    val scope=rememberCoroutineScope()
    val online=ownerOnline(lifecycle)
    var credential by remember(session,entry.version){mutableStateOf<HNNativeSession.Ticket?>(null)}
    var blocked by remember(session,entry.version){mutableStateOf(false)}
    var saving by remember(session,entry.version){mutableStateOf(false)}
    var search by remember(session,entry.version){mutableStateOf("")}
    var selected by remember(session,entry.version){mutableStateOf<JSONObject?>(null)}
    var input by remember(session,entry.version){mutableStateOf("")}
    var message by remember(session,entry.version){mutableStateOf<String?>(null)}
    val attendance=remember(entry){R93ReportReader.rows(entry.report.getJSONObject("accounting").getJSONArray("attendance"))}
    val bookings=remember(entry){entry.bookings.associateBy{it.optString("id")}}
    val allowed=online&&!blocked&&!saving&&stillCurrent()&&credential?.let(HNNativeSession::isCurrent)==true
    LaunchedEffect(session,entry.version){
        try{
            credential=withContext(Dispatchers.IO){
                val t=HNNativeSession.current();check(api.verifiedSessionScope().startsWith("owner\n")&&HNNativeSession.isCurrent(t));t
            }
        }catch(e:CancellationException){throw e}
        catch(e:ApiClient.AuthException){onLogin()}
        catch(_:Exception){blocked=true;message="Chưa xác minh được phiên chủ tiệm."}
    }
    fun save(){
        val row=selected?:return
        val n=input.toIntOrNull()?:return
        val t=credential?:return
        if(!allowed||n !in 1..100)return
        saving=true;message=null
        val id=row.getString("bookingId")
        val revision=R93OwnerBookingPolicy.int(row,"revision")
        val requestId=UUID.randomUUID().toString()
        scope.launch{
            try{
                val result=withContext(Dispatchers.IO){
                    check(HNNativeSession.isCurrent(t)&&api.verifiedSessionScope().startsWith("owner\n"))
                    val payload=JSONObject().put("bookingId",id).put("version",R93OwnerBookingPolicy.int(row,"version"))
                        .put("completedAt",row.getString("completedAt")).put("expectedRevision",revision).put("people",n).put("requestId",requestId)
                    api.callForSession(t,"adminRecordServiceAttendance",JSONArray().put(payload))
                }
                check(HNNativeSession.isCurrent(t)&&result.optString("bookingId")==id&&result.optString("requestId")==requestId&&
                    R93OwnerBookingPolicy.int(result,"actualPeople")==n&&R93OwnerBookingPolicy.int(result,"revision")>revision)
                message="Đã nhận biên nhận. Đóng để xem báo cáo cập nhật; không đổi điểm."
            }catch(e:CancellationException){throw e}
            catch(e:ApiClient.AuthException){onLogin()}
            catch(_:Exception){message="Chưa xác minh được kết quả. Đóng và tải lại báo cáo trước khi thử tiếp."}
            finally{saving=false;blocked=true;selected=null;onChanged()}
        }
    }
    val list=attendance.filter{r->val b=bookings[r.optString("bookingId")];b!=null&&(search.isBlank()||listOf("name","date","time").any{b.optString(it).contains(search.trim(),true)})}
        .sortedByDescending{r->bookings[r.optString("bookingId")]?.let{it.optString("date")+it.optString("time")}.orEmpty()}
    AlertDialog(onDismissRequest={if(!saving)onClose()},properties=DialogProperties(dismissOnBackPress=!saving,dismissOnClickOutside=!saving),
        title={Text("Số người thực tế")},
        text={Column(verticalArrangement=Arrangement.spacedBy(8.dp)){
            Text("Chỉ xác nhận số người thực tế đã phục vụ. Không đổi lịch, sức chứa hoặc điểm tích lũy.",fontSize=12.sp,color=p.secondary)
            if(!allowed&&!saving)Text("Cần xác minh hoặc tải lại báo cáo trước khi xác nhận.",fontSize=12.sp,color=p.secondary)
            message?.let{Text(it,color=p.ink,fontSize=13.sp)}
            if(saving)LinearProgressIndicator(Modifier.fillMaxWidth())
            if(selected==null){
                OutlinedTextField(search,{search=it},label={Text("Tên khách hoặc ngày")},singleLine=true,modifier=Modifier.fillMaxWidth())
                LazyColumn(Modifier.heightIn(max=330.dp),verticalArrangement=Arrangement.spacedBy(6.dp)){
                    items(list,key={it.getString("bookingId")}){r->
                        val b=bookings.getValue(r.getString("bookingId"))
                        Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(p.surface).clickable(enabled=allowed){
                            selected=r;input=(if(r.isNull("actualPeople"))r.getInt("bookedPeople")else r.getInt("actualPeople")).toString()
                        }.padding(9.dp)){
                            Text(b.optString("name").ifBlank{"Khách"},fontWeight=FontWeight.SemiBold,color=p.ink)
                            Text(formatOwnerDay(b.optString("date"))+" · "+b.optString("time"),color=p.secondary,fontSize=12.sp)
                            Text("Đặt ${r.getInt("bookedPeople")} · Thực tế "+if(r.isNull("actualPeople"))"Chưa xác nhận" else r.getInt("actualPeople").toString(),color=p.ink,fontSize=13.sp)
                        }
                    }
                }
            }else{
                Text("Số người đặt lịch: "+selected!!.getInt("bookedPeople"),color=p.ink)
                OutlinedTextField(input,{input=it},singleLine=true,keyboardOptions=KeyboardOptions(keyboardType=KeyboardType.Number),
                    label={Text("Số người thực tế")},enabled=allowed,modifier=Modifier.fillMaxWidth())
                TextButton(onClick={selected=null},enabled=!saving){Text("Quay lại danh sách")}
            }
        }},
        dismissButton={TextButton(onClick=onClose,enabled=!saving){Text("Đóng")}},
        confirmButton={if(selected!=null)TextButton(onClick={save()},enabled=allowed&&input.toIntOrNull()?.let{it in 1..100}==true){Text("Xác nhận")}})
}
