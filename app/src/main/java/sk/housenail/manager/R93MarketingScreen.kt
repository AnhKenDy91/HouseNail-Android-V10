package sk.housenail.manager

import android.app.DatePickerDialog
import android.app.TimePickerDialog
import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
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
import androidx.lifecycle.LifecycleEventObserver
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.UUID

private fun JSONObject.string(k:String):String=get(k) as? String?:error("Phản hồi Marketing không hợp lệ.")
private fun JSONObject.long(k:String):Long{
    val n=get(k) as? Number?:error("Phản hồi Marketing không hợp lệ.")
    return n.toLong().also{require(it.toDouble()==n.toDouble())}
}
private fun JSONObject.int(k:String):Int=long(k).also{require(it in Int.MIN_VALUE.toLong()..Int.MAX_VALUE.toLong())}.toInt()
private fun JSONObject.flag(k:String):Boolean=get(k) as? Boolean?:error("Phản hồi Marketing không hợp lệ.")
private fun JSONObject.optionalFlag(k:String):Boolean?=if(isNull(k))null else flag(k)
private fun JSONObject.statusModel()=R93MarketingPolicy.Status(int("version"),flag("deliveryEnabled"),int("eligibleAccounts"),int("maxRecipients"),
    optionalFlag("birthdayAudience")==true,optionalFlag("publicOffersEnabled")==true,optionalFlag("pushAllHours")==true,optionalFlag("pushPerCampaignOnly")==true).also{require(it.valid)}
private fun JSONObject.previewModel()=R93MarketingPolicy.Preview(string("id"),int("recipientCount"),long("sendAt"),long("expiresAt"),string("previewToken"),long("validUntil"),optionalFlag("publicOffer")==true)
private fun JSONObject.receiptModel()=R93MarketingPolicy.Receipt(string("id"),string("status"),long("expiresAt"),int("recipients"),optionalFlag("publicOffer")==true,optionalFlag("pushRequested"))
private fun JSONObject.copyModel():Map<String,R93MarketingPolicy.Copy>{
    val obj=getJSONObject("copy")
    return obj.keys().asSequence().associateWith{k->obj.getJSONObject(k).let{R93MarketingPolicy.Copy(it.string("title"),it.string("body"))}}
}
private fun R93MarketingPolicy.Draft.payload()=JSONObject().put("id",id).put("audience",audience).put("sendAt",sendAt).put("expiresAt",expiresAt)
    .put("copy",JSONObject().also{j->copy.forEach{(key,value)->j.put(key,JSONObject().put("title",value.title).put("body",value.body))}})
private val marketingDate=DateTimeFormatter.ofPattern("dd/MM/yyyy · HH:mm")
private val marketingZone=ZoneId.of("Europe/Bratislava")
private fun formatMarketingDate(t:Long)=if(t==0L)"Ngay khi phát hành" else Instant.ofEpochMilli(t).atZone(marketingZone).format(marketingDate)
private fun pickDateTime(context:Context,initial:Long,onPick:(Long)->Unit){
    val date=Instant.ofEpochMilli(initial.coerceAtLeast(System.currentTimeMillis())).atZone(marketingZone)
    DatePickerDialog(context,{_,y,m,d->
        TimePickerDialog(context,{_,h,minute->
            val local=LocalDateTime.of(y,m+1,d,h,minute)
            val offsets=marketingZone.rules.getValidOffsets(local)
            if(offsets.size==1)onPick(local.atOffset(offsets.first()).toInstant().toEpochMilli())
            else android.app.AlertDialog.Builder(context).setMessage("Giờ này không xác định duy nhất do đổi giờ mùa hè. Hãy chọn giờ khác.").setPositiveButton("Đóng",null).show()
        },date.hour,date.minute,true).show()
    },date.year,date.monthValue-1,date.dayOfMonth).show()
}
private val audiences=linkedMapOf("all" to "Tất cả khách","sk" to "Tiếng Slovak","en" to "Tiếng Anh","vi" to "Tiếng Việt","birthday7" to "Sinh nhật 7 ngày tới")
private val filters=linkedMapOf("all" to "Tất cả","draft" to "Bản nháp","scheduled" to "Đã lên lịch","active" to "Đang áp dụng","finished" to "Đã kết thúc")
private fun statusLabel(s:String)=when(s){"draft"->"Bản nháp";"scheduled"->"Đã lên lịch";"active"->"Đang áp dụng";"cancelled"->"Đã hủy";"expired"->"Hết hạn";else->"Cần kiểm tra"}

/** Native owner-only campaign composer. Writes require an explicit user confirmation.
 *  Never auto-publishes, retries a lost write, or sends a real notification as a QA step. */
@Composable
internal fun R93MarketingScreen(api:ApiClient,p:MainActivity.Palette,lifecycle:Lifecycle,session:String,
    onLogin:()->Unit){
    val scope=rememberCoroutineScope()
    val context=LocalContext.current
    var credential by remember(session){mutableStateOf<HNNativeSession.Ticket?>(null)}
    var status by remember(session){mutableStateOf<R93MarketingPolicy.Status?>(null)}
    var campaigns by remember(session){mutableStateOf<List<JSONObject>>(emptyList())}
    var verified by remember(session){mutableStateOf(false)}
    var busy by remember(session){mutableStateOf(false)}
    var problem by remember(session){mutableStateOf<String?>(null)}
    var notice by remember(session){mutableStateOf<String?>(null)}
    var draftId by remember(session){mutableStateOf(UUID.randomUUID().toString())}
    var pending by remember(session){mutableStateOf<R93MarketingPolicy.Draft?>(null)}
    var tab by remember(session){mutableStateOf("campaigns")}
    var filter by remember(session){mutableStateOf("all")}
    var audience by remember(session){mutableStateOf("all")}
    var language by remember(session){mutableStateOf("sk")}
    var copies by remember(session){mutableStateOf(mapOf("sk" to R93MarketingPolicy.Copy("","")))}
    var scheduled by remember(session){mutableStateOf(false)}
    var sendAt by remember(session){mutableStateOf(System.currentTimeMillis()+3600000)}
    var expiresAt by remember(session){mutableStateOf(System.currentTimeMillis()+7*R93MarketingPolicy.DAY)}
    var preview by remember(session){mutableStateOf<R93MarketingPolicy.Preview?>(null)}
    var previewAt by remember(session){mutableStateOf(0L)}
    var sendPush by remember(session){mutableStateOf(false)}
    var confirmation by remember(session){mutableStateOf<Pair<R93MarketingPolicy.Preview,R93MarketingPolicy.Mode>?>(null)}
    var cancelId by remember(session){mutableStateOf<String?>(null)}
    var clock by remember(session){mutableStateOf(System.currentTimeMillis())}
    var online by remember(session){mutableStateOf(false)}
    var foreground by remember(session){mutableStateOf(lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED))}
    val canWrite=verified&&online&&foreground&&!busy&&credential?.let(HNNativeSession::isCurrent)==true
    fun clearPreview(){preview=null;previewAt=0L;confirmation=null;sendPush=false}
    fun resetDraft(){pending=null;draftId=UUID.randomUUID().toString();copies=mapOf("sk" to R93MarketingPolicy.Copy("",""));audience="all";language="sk";scheduled=false;sendAt=System.currentTimeMillis()+3600000;expiresAt=System.currentTimeMillis()+7*R93MarketingPolicy.DAY}
    fun current(t:HNNativeSession.Ticket)=HNNativeSession.isCurrent(t)
    fun rememberCampaign(row:JSONObject){campaigns=(campaigns.filter{it.string("id")!=row.string("id")}+row).sortedByDescending{it.long("createdAt")}}
    suspend fun ownerTicket():HNNativeSession.Ticket=withContext(Dispatchers.IO){
        val t=HNNativeSession.current()
        check(api.verifiedSessionScope().startsWith("owner\n")&&current(t)){"Chỉ chủ tiệm được dùng Smart Marketing."}
        t
    }
    fun fail(e:Exception,write:Boolean){
        verified=false;clearPreview()
        if(e is ApiClient.AuthException){onLogin();return}
        problem=if(write)"Chưa xác nhận được thao tác. Tải lại danh sách chiến dịch trước khi thử lại." else e.message?:"Không tải được dữ liệu Marketing."
    }
    fun reload(){
        if(busy||!online||!foreground)return
        busy=true;verified=false;status=null;problem=null;clearPreview()
        scope.launch{
            try{
                val t=ownerTicket()
                val pair=withContext(Dispatchers.IO){
                    val s=api.callForSession(t,"adminMarketingStatus",JSONArray()).statusModel()
                    val data=api.callForSession(t,"adminMarketingList",JSONArray()).getJSONArray("_value")
                    val rows=R93ReportReader.rows(data)
                    require(rows.map{it.string("id")}.toSet().size==rows.size&&rows.all{R93MarketingPolicy.isUUID(it.string("id"))&&it.copyModel().isNotEmpty()&&it.int("recipients")>=0&&it.int("opened")>=0&&it.long("createdAt")>=0})
                    s to rows.sortedByDescending{it.long("createdAt")}
                }
                check(current(t));credential=t;status=pair.first;campaigns=pair.second;verified=true
                pending?.let{draft->
                    val saved=campaigns.firstOrNull{it.string("id")==draft.id}
                    if(saved!=null){
                        require(saved.copyModel()==draft.copy&&saved.string("audience")==draft.audience)
                        resetDraft();tab="campaigns";filter="all";notice="Đã tìm thấy chiến dịch trên máy chủ."
                    }
                }
            }catch(e:CancellationException){throw e}
            catch(e:Exception){fail(e,false)}
            finally{busy=false}
        }
    }
    fun loadPreview(id:String){
        val t=credential?:return
        if(!canWrite||campaigns.none{it.string("id")==id&&it.string("status")=="draft"})return
        busy=true;clearPreview();problem=null;notice=null
        scope.launch{
            try{
                val v=withContext(Dispatchers.IO){api.callForSession(t,"adminMarketingPreview",JSONArray().put(id)).previewModel()}
                check(current(t)&&v.id==id&&v.recipientCount>=0&&R93MarketingPolicy.isUUID(v.previewToken)&&v.validUntil>System.currentTimeMillis())
                preview=v;previewAt=System.currentTimeMillis()
                sendPush=!v.publicOffer;filter="draft";tab="campaigns"
            }catch(e:CancellationException){throw e}
            catch(e:Exception){fail(e,false)}
            finally{busy=false}
        }
    }
    fun saveDraft(){
        val t=credential?:return
        val s=status?:return
        val v=pending?:R93MarketingPolicy.draft(draftId,copies,audience,if(scheduled)sendAt else 0,expiresAt,System.currentTimeMillis())?:return
        if(!canWrite||(v.audience=="birthday7"&&!s.birthdayAudience))return
        pending=v;busy=true;problem=null;notice=null;clearPreview()
        scope.launch{
            try{
                val saved=withContext(Dispatchers.IO){api.callForSession(t,"adminMarketingCreate",JSONArray().put(v.payload()))}
                check(current(t)&&saved.string("id")==v.id&&saved.copyModel()==v.copy&&saved.string("audience")==v.audience)
                rememberCampaign(saved);resetDraft();tab="campaigns";filter=if(saved.string("status")=="draft")"draft" else "all"
                notice="Đã lưu chiến dịch. Chọn Xem trước để phát hành."
            }catch(e:CancellationException){throw e}
            catch(e:Exception){fail(e,true)}
            finally{busy=false}
        }
    }
    fun publish(value:Pair<R93MarketingPolicy.Preview,R93MarketingPolicy.Mode>){
        val t=credential?:return
        val s=status?:return
        val v=value.first;val mode=value.second
        val row=campaigns.firstOrNull{it.string("id")==v.id}?:return
        if(!canWrite||preview!=v||row.string("status")!="draft"||R93MarketingPolicy.mode(s,row.string("audience"),v,sendPush)!=mode||
            !R93MarketingPolicy.canPublish(v,s.maxRecipients,previewAt,System.currentTimeMillis(),mode)){
            clearPreview();problem="Xem trước đã hết hạn. Hãy tải lại.";return
        }
        busy=true;confirmation=null;problem=null;notice=null
        scope.launch{
            try{
                val args=JSONArray().put(v.id).put(v.recipientCount).put(v.previewToken)
                if(mode.isPublic)args.put(mode.sendsPush)
                val saved=withContext(Dispatchers.IO){
                    check(R93MarketingPolicy.canPublish(v,s.maxRecipients,previewAt,System.currentTimeMillis(),mode))
                    api.callForSession(t,if(mode.isPublic)"adminMarketingPublishOffer" else "adminMarketingPublish",args)
                }
                check(current(t)&&R93MarketingPolicy.verifiedReceipt(saved.receiptModel(),v,mode))
                rememberCampaign(saved);clearPreview();filter="all";notice="Máy chủ đã xác nhận phát hành."
            }catch(e:CancellationException){throw e}
            catch(e:Exception){fail(e,true)}
            finally{busy=false}
        }
    }
    fun cancel(id:String){
        val t=credential?:return
        if(!canWrite||campaigns.none{it.string("id")==id&&it.string("status") in setOf("draft","scheduled","active")})return
        busy=true;cancelId=null;clearPreview();problem=null;notice=null
        scope.launch{
            try{
                val saved=withContext(Dispatchers.IO){api.callForSession(t,"adminMarketingCancel",JSONArray().put(id))}
                check(current(t)&&saved.string("id")==id&&saved.string("status")=="cancelled")
                rememberCampaign(saved);filter="finished";notice="Đã xác nhận dừng chiến dịch."
            }catch(e:CancellationException){throw e}
            catch(e:Exception){fail(e,true)}
            finally{busy=false}
        }
    }
    DisposableEffect(lifecycle,session){
        val observer=LifecycleEventObserver{_,event->when(event){
            Lifecycle.Event.ON_RESUME->{foreground=true}
            Lifecycle.Event.ON_PAUSE,Lifecycle.Event.ON_STOP->{foreground=false;verified=false;clearPreview()}
            else->Unit
        }}
        lifecycle.addObserver(observer);onDispose{lifecycle.removeObserver(observer)}
    }
    LaunchedEffect(session){
        val manager=context.getSystemService(Context.CONNECTIVITY_SERVICE) as? android.net.ConnectivityManager
        while(true){
            clock=System.currentTimeMillis()
            online=manager?.getNetworkCapabilities(manager.activeNetwork)?.hasCapability(android.net.NetworkCapabilities.NET_CAPABILITY_VALIDATED)==true
            if(!online){verified=false;clearPreview()}
            delay(1000)
        }
    }
    LaunchedEffect(online,foreground){if(online&&foreground&&!busy)reload()}
    val candidate=R93MarketingPolicy.draft(draftId,copies,audience,if(scheduled)sendAt else 0,expiresAt,clock)
    LazyColumn(contentPadding=PaddingValues(16.dp),verticalArrangement=Arrangement.spacedBy(14.dp)){
        item {
            Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(20.dp)).background(p.surface).padding(16.dp)){
                Text("SMART MARKETING",fontSize=11.sp,fontWeight=FontWeight.Bold,letterSpacing=1.5.sp,color=p.accent)
                Text("Chiến dịch & ưu đãi",fontSize=25.sp,fontWeight=FontWeight.SemiBold,color=p.ink)
                Text("Gửi thông báo khách đã đồng ý hoặc đăng ưu đãi công khai.",fontSize=13.sp,color=p.secondary)
                val s=status
                Text(if(s==null)"Chưa xác minh cấu hình Marketing" else "Tài khoản đủ điều kiện: ${s.eligibleAccounts}",fontWeight=FontWeight.Bold,color=p.ink,modifier=Modifier.padding(top=10.dp))
                if(s!=null)Text((if(s.pushAllHours)"Gửi push 24/24" else "Gửi push 09:00–20:00 giờ Slovakia")+
                    (if(s.pushPerCampaignOnly)" · một lần cho mỗi chiến dịch" else " · tối đa một lượt mỗi tài khoản trong 24 giờ"),fontSize=12.sp,color=p.secondary)
                if(!verified)Text("Chưa xác minh mới nhất · chỉ xem",fontSize=12.sp,color=p.secondary)
                if(busy)LinearProgressIndicator(Modifier.fillMaxWidth().padding(top=8.dp))
                TextButton(onClick={reload()},enabled=online&&foreground&&!busy){Text("Tải lại từ máy chủ")}
            }
            problem?.let{Text(it,color=MaterialTheme.colorScheme.error,fontSize=13.sp)}
            notice?.let{Text(it,color=p.accent,fontSize=13.sp)}
            Row(horizontalArrangement=Arrangement.spacedBy(8.dp)){
                FilterChip(selected=tab=="campaigns",onClick={tab="campaigns"},label={Text("Chiến dịch")},modifier=Modifier.weight(1f))
                FilterChip(selected=tab=="compose",onClick={tab="compose";clearPreview()},label={Text("Tạo chiến dịch")},modifier=Modifier.weight(1f))
            }
        }
        if(tab=="compose"){
            item{
                Column(Modifier.clip(RoundedCornerShape(16.dp)).background(p.surface).padding(14.dp),verticalArrangement=Arrangement.spacedBy(10.dp)){
                    Text("1. Nội dung",fontWeight=FontWeight.SemiBold,color=p.ink)
                    Row(horizontalArrangement=Arrangement.spacedBy(5.dp)){listOf("sk" to "Slovak","en" to "English","vi" to "Việt").forEach{(k,v)->
                        FilterChip(selected=language==k,onClick={language=k},label={Text(v)},modifier=Modifier.weight(1f))
                    }}
                    val copy=copies[language]?:R93MarketingPolicy.Copy("","")
                    OutlinedTextField(copy.title,{copies=copies+(language to copy.copy(title=it))},enabled=!busy&&pending==null,label={Text("Tiêu đề · tối đa 80 ký tự")},singleLine=true,modifier=Modifier.fillMaxWidth())
                    OutlinedTextField(copy.body,{copies=copies+(language to copy.copy(body=it))},enabled=!busy&&pending==null,label={Text("Nội dung · tối đa 300 ký tự")},minLines=3,modifier=Modifier.fillMaxWidth())
                    Text("Bắt buộc nội dung tiếng Slovak. Tiếng Anh và tiếng Việt là tùy chọn nhưng phải đủ tiêu đề và nội dung.",fontSize=12.sp,color=p.secondary)
                }
            }
            item{
                Column(Modifier.clip(RoundedCornerShape(16.dp)).background(p.surface).padding(14.dp),verticalArrangement=Arrangement.spacedBy(8.dp)){
                    Text("2. Đối tượng",fontWeight=FontWeight.SemiBold,color=p.ink)
                    audiences.forEach{(k,v)->
                        if(k!="birthday7"||status?.birthdayAudience==true)Row(verticalAlignment=Alignment.CenterVertically){
                            RadioButton(selected=audience==k,onClick={audience=k},enabled=!busy&&pending==null)
                            Text(v,color=p.ink)
                        }
                    }
                    Text("3. Thời gian",fontWeight=FontWeight.SemiBold,color=p.ink)
                    Row(verticalAlignment=Alignment.CenterVertically){
                        Text("Lên lịch phát hành",Modifier.weight(1f),color=p.ink)
                        Switch(checked=scheduled,onCheckedChange={scheduled=it},enabled=!busy&&pending==null)
                    }
                    if(scheduled)OutlinedButton(onClick={pickDateTime(context,sendAt){sendAt=it}},enabled=!busy&&pending==null,modifier=Modifier.fillMaxWidth()){Text(formatMarketingDate(sendAt))}
                    Text("Hết hạn",fontSize=12.sp,color=p.secondary)
                    OutlinedButton(onClick={pickDateTime(context,expiresAt){expiresAt=it}},enabled=!busy&&pending==null,modifier=Modifier.fillMaxWidth()){Text(formatMarketingDate(expiresAt))}
                    Button(onClick={saveDraft()},enabled=canWrite&&candidate!=null&&pending==null,modifier=Modifier.fillMaxWidth()){Text("Lưu bản nháp")}
                    if(pending!=null)Text("Đang đối chiếu bản nháp đã gửi. Tải lại danh sách trước khi thao tác tiếp.",color=p.secondary,fontSize=12.sp)
                }
            }
        }else{
            item {
                Column(verticalArrangement=Arrangement.spacedBy(4.dp)){
                    filters.entries.chunked(2).forEach{group->Row(horizontalArrangement=Arrangement.spacedBy(6.dp)){
                        group.forEach{(k,v)->FilterChip(selected=filter==k,onClick={filter=k},label={Text(v)},modifier=Modifier.weight(1f))}
                        if(group.size==1)Spacer(Modifier.weight(1f))
                    }}
                }
            }
            val shown=campaigns.filter{val state=it.optString("status");filter=="all"||state==filter||(filter=="finished"&&state in setOf("cancelled","expired"))}
            if(shown.isEmpty())item{Text(if(verified)"Không có chiến dịch phù hợp." else "Chưa có danh sách đã xác minh.",color=p.secondary)}
            items(shown,key={it.string("id")}){row->
                val id=row.string("id");val state=row.string("status");val copy=row.copyModel()["sk"]
                Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(17.dp)).background(p.surface).padding(14.dp),verticalArrangement=Arrangement.spacedBy(8.dp)){
                    Text(statusLabel(state),fontSize=12.sp,fontWeight=FontWeight.Bold,color=p.accent)
                    Text(copy?.title?:"Chiến dịch",fontSize=17.sp,fontWeight=FontWeight.SemiBold,color=p.ink)
                    Text(copy?.body.orEmpty(),fontSize=13.sp,color=p.ink)
                    Text(audiences[row.optString("audience")].orEmpty()+" · "+formatMarketingDate(row.optLong("sendAt")),fontSize=12.sp,color=p.secondary)
                    Text("Hết hạn: "+formatMarketingDate(row.optLong("expiresAt")),fontSize=12.sp,color=p.secondary)
                    Text("Người nhận: ${row.int("recipients")} · Đã mở: ${row.int("opened")}",fontSize=13.sp,color=p.ink)
                    if(row.has("pushAccepted"))Text("Push được nhận: ${row.optInt("pushAccepted")} · Chưa rõ: ${row.optInt("pushUnknown")} · Lỗi: ${row.optInt("pushFailed")}",fontSize=12.sp,color=p.secondary)
                    if(state=="draft")Button(onClick={loadPreview(id)},enabled=canWrite,modifier=Modifier.fillMaxWidth()){Text("Xem trước & phát hành")}
                    if(state in setOf("draft","scheduled","active"))OutlinedButton(onClick={cancelId=id},enabled=canWrite,modifier=Modifier.fillMaxWidth()){Text(if(state=="draft")"Hủy bản nháp" else "Dừng chiến dịch")}
                    val v=preview?.takeIf{it.id==id}
                    if(v!=null){
                        HorizontalDivider()
                        Text("Xem trước · ${v.recipientCount} tài khoản",fontWeight=FontWeight.SemiBold,color=p.ink)
                        Text("Lịch phát hành: "+formatMarketingDate(v.sendAt),fontSize=12.sp,color=p.secondary)
                        Text("Còn "+(minOf(60_000L-(clock-previewAt),v.validUntil-clock).coerceAtLeast(0L)/1000)+" giây",fontSize=12.sp,color=p.accent)
                        Row(verticalAlignment=Alignment.CenterVertically){
                            Text("Gửi thông báo push",Modifier.weight(1f),color=p.ink)
                            Switch(checked=sendPush,onCheckedChange={sendPush=it},enabled=canWrite&&v.publicOffer)
                        }
                        val s=status
                        val mode=s?.let{R93MarketingPolicy.mode(it,row.string("audience"),v,sendPush)}
                        Button(onClick={if(mode!=null)confirmation=v to mode},enabled=canWrite&&mode!=null&&s!=null&&R93MarketingPolicy.canPublish(v,s.maxRecipients,previewAt,clock,mode),modifier=Modifier.fillMaxWidth()){
                            Text(if(mode==R93MarketingPolicy.Mode.PUBLIC_ONLY)"Đăng ưu đãi" else "Xác nhận phát hành")
                        }
                    }
                }
            }
        }
    }
    confirmation?.let{value->AlertDialog(onDismissRequest={confirmation=null},title={Text("Xác nhận phát hành?")},
        text={Text(if(value.second.sendsPush)"Gửi tới ${value.first.recipientCount} tài khoản đủ điều kiện theo lịch đã xem trước." else "Đăng ưu đãi công khai, không gửi thông báo push.")},
        dismissButton={TextButton(onClick={confirmation=null}){Text("Hủy")}},
        confirmButton={TextButton(onClick={publish(value)},enabled=canWrite){Text("Phát hành")}})}
    cancelId?.let{id->AlertDialog(onDismissRequest={cancelId=null},title={Text("Dừng chiến dịch?")},text={Text("Thông báo đã gửi không thể thu hồi. Máy chủ sẽ xác nhận trạng thái dừng.")},
        dismissButton={TextButton(onClick={cancelId=null}){Text("Bỏ qua")}},confirmButton={TextButton(onClick={cancel(id)},enabled=canWrite){Text("Xác nhận")}})}
}
