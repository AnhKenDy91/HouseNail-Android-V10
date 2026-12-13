package sk.housenail.manager

import android.os.SystemClock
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
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

private typealias Stock=R93PaperPolicy.Stock
private typealias Guest=R93PaperPolicy.Guest
private typealias Digital=R93PaperPolicy.Digital
private fun JSONObject.paperString(key:String)=get(key) as? String?:error("Phản hồi thẻ không hợp lệ.")
private fun JSONObject.paperOptional(key:String)=if(isNull(key))null else paperString(key)
private fun JSONObject.paperFlag(key:String)=get(key) as? Boolean?:error("Phản hồi thẻ không hợp lệ.")
private fun JSONObject.paperInt(key:String):Int{
    val n=get(key) as? Number?:error("Phản hồi thẻ không hợp lệ.")
    return n.toInt().also{require(it.toDouble()==n.toDouble())}
}
internal object R93PaperReads {
    // At most one reconciliation attempt, only authoritative reads. Do not
    // retry the write or accept a different card/issuance after an error.
    fun reconcile(api:ApiClient,ticket:HNNativeSession.Ticket,paper:String,
                  expectedID:String,expectedIssuance:String?,newGuestName:String?,
                  scope:String):R93PaperPolicy.IssuedPaper? {
        check(HNNativeSession.isCurrent(ticket)&&api.verifiedSessionScope()==scope)
        val observed=inspect(api,ticket,paper)
        if(observed.state!="active"||observed.cardId!=expectedID||
            !R93PaperPolicy.validIdentity(observed.createdAt)||
            (expectedIssuance!=null&&observed.createdAt!=expectedIssuance))return null
        val issued=checkNotNull(observed.createdAt)
        val linked=api.callForSession(ticket,"adminPrintedStatus",JSONArray().put(expectedID).put(issued))
        val active=linked.optJSONObject("active")
        val verified=R105PaperRecoveryPolicy.matches(paper,expectedID,expectedIssuance,newGuestName,
            observed.code,observed.state,observed.cardId,observed.createdAt,active?.paperString("code"),
            linked.paperString("cardId"),linked.paperString("createdAt"),linked.paperFlag("locked"),
            active?.paperOptional("linkedAt"),linked.paperOptional("name"))
        check(HNNativeSession.isCurrent(ticket)&&api.verifiedSessionScope()==scope)
        return if(verified)R93PaperPolicy.IssuedPaper(paper,expectedID,issued) else null
    }

    fun inspect(api:ApiClient,ticket:HNNativeSession.Ticket,paper:String):Stock{
        require(Manager128Policy.paperCode(paper)==paper)
        val r=api.callForSession(ticket,"adminPrintedInspect",JSONArray().put(paper))
        require(r.paperInt("version")==1&&r.paperString("code")==paper)
        val state=r.paperString("state")
        val cardId=r.paperOptional("cardId");val createdAt=r.paperOptional("createdAt")
        if(state=="active")require(R93PaperPolicy.validIdentity(cardId)&&R93PaperPolicy.validIdentity(createdAt))
        return Stock(paper,state,cardId,createdAt)
    }
    fun guest(api:ApiClient,ticket:HNNativeSession.Ticket,paper:String,phone:String,normalize:(String)->String?):Guest{
        val r=api.callForSession(ticket,"adminPrintedGuestPreview",JSONArray().put(JSONObject().put("code",paper).put("phone",phone)))
        require(r.paperInt("version")==1&&r.paperString("code")==paper&&normalize(r.paperString("phone"))==phone)
        val state=r.paperString("state")
        val message=when(state){
            "account"->"Khách đã có tài khoản. Hãy quét QR điện tử hoặc mã ghép."
            "hasPaper"->"Khách đã có thẻ giấy hoạt động. Không cấp trùng."
            "conflict"->"Có hồ sơ trùng số. Chủ tiệm cần kiểm tra."
            "new","existing"->null
            else->"Thẻ hoặc hồ sơ không còn đủ điều kiện. Quét lại."
        }
        if(message!=null)error(message)
        val g=Guest(paper,phone,state,r.paperFlag("phoneVerified"),r.paperFlag("appRegistrationSupported"),
            r.paperOptional("cardId"),r.paperOptional("createdAt"),r.paperOptional("name"),
            if(r.isNull("cycleVisits"))null else r.paperInt("cycleVisits"),
            if(r.isNull("totalVisits"))null else r.paperInt("totalVisits"))
        if(g.phoneVerified)error("Số điện thoại đã xác minh. Hãy liên kết thẻ điện tử.")
        require(R93PaperPolicy.guestAllowed(g,paper,phone)){"Hồ sơ chưa đủ thông tin xác minh."}
        return g
    }
    fun digital(api:ApiClient,ticket:HNNativeSession.Ticket,identifier:String,identify:(String)->String?):Digital{
        require(identifier.matches(Regex("HN[A-F0-9]{32}")))
        val rows=api.callForSession(ticket,"adminLoyaltyFind",JSONArray().put(identifier)).getJSONArray("_value")
        require(rows.length()==1){"Không xác định được chính xác thẻ điện tử."}
        val m=rows.getJSONObject(0)
        val id=m.paperString("cardId");val issued=m.paperString("createdAt")
        require(R93PaperPolicy.validIdentity(id)&&R93PaperPolicy.validIdentity(issued)&&
            (identify(id)==identifier||identify(m.optString("digitalQr"))==identifier))
        require(m.optString("lockStatus")!="locked"&&m.opt("locked")!=true){"Thẻ khách đang bị khóa."}
        val state=api.callForSession(ticket,"adminPrintedStatus",JSONArray().put(id).put(issued))
        require(state.paperString("cardId")==id&&state.paperString("createdAt")==issued&&state.paperInt("retiredCount")>=0&&!state.paperFlag("locked"))
        if(!state.isNull("active"))error("Khách đã có thẻ giấy đang hoạt động. Không thay thế bằng QR tĩnh.")
        val cycle=m.paperInt("cycleVisits");val total=m.paperInt("totalVisits")
        require(cycle in 0..5&&total>=cycle)
        return Digital(id,issued,m.paperString("name"),cycle,total)
    }
}

@Composable
internal fun R93PaperAssignment(api:ApiClient,p:MainActivity.Palette,paper:String,digitalCode:String?,session:String,lifecycle:Lifecycle,
    identify:(String)->String?,normalize:(String)->String?,scanDigital:()->Unit,photoDigital:()->Unit,
    clearDigital:()->Unit,onSmartLink:()->Unit,onAssigned:(R93PaperPolicy.IssuedPaper)->Unit,onLogin:()->Unit){
    val scope=rememberCoroutineScope()
    val credential=remember(session,paper){runCatching{HNNativeSession.current()}.getOrNull()}
    var foreground by remember(session,paper){mutableStateOf(lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED))}
    var stock by remember(session,paper){mutableStateOf<Stock?>(null)}
    var stockAt by remember(session,paper){mutableStateOf(0L)}
    var guest by remember(session,paper){mutableStateOf<Guest?>(null)}
    var digital by remember(session,paper,digitalCode){mutableStateOf<Digital?>(null)}
    var phone by remember(session,paper){mutableStateOf("")}
    var name by remember(session,paper){mutableStateOf("")}
    var mode by remember(session,paper){mutableStateOf("digital")}
    var checkedAt by remember(session,paper){mutableStateOf(0L)}
    var clock by remember(session,paper){mutableStateOf(SystemClock.elapsedRealtime())}
    var busy by remember(session,paper){mutableStateOf(false)}
    var message by remember(session,paper){mutableStateOf<String?>(null)}
    var confirmation by remember(session,paper){mutableStateOf<String?>(null)}
    var refresh by remember(session,paper){mutableIntStateOf(0)}
    fun current(t:HNNativeSession.Ticket)=HNNativeSession.isCurrent(t)
    fun invalidate(){stock=null;stockAt=0L;guest=null;digital=null;checkedAt=0;confirmation=null}
    fun fail(e:Exception){invalidate();if(e is ApiClient.AuthException)onLogin()else message=e.message?:"Không xác minh được thẻ."}
    val stockFresh=foreground&&stockAt>0&&clock-stockAt in 0L..120_000L&&R93PaperPolicy.unused(stock,paper)
    val previewFresh=stockFresh&&checkedAt>0&&clock-checkedAt in 0L..120_000L
    val enabled=foreground&&!busy&&credential?.let(HNNativeSession::isCurrent)==true
    suspend fun verified(t:HNNativeSession.Ticket):String=withContext(Dispatchers.IO){
        check(current(t));val identity=api.verifiedSessionScope();check(current(t));identity
    }
    DisposableEffect(lifecycle,session,paper){
        val observer=LifecycleEventObserver{_,event->when(event){
            Lifecycle.Event.ON_RESUME->foreground=true
            Lifecycle.Event.ON_PAUSE,Lifecycle.Event.ON_STOP->{foreground=false;invalidate()}
            else->Unit
        }}
        lifecycle.addObserver(observer);onDispose{lifecycle.removeObserver(observer)}
    }
    LaunchedEffect(session,paper){while(true){clock=SystemClock.elapsedRealtime();delay(1000)}}
    LaunchedEffect(session,paper,foreground,refresh,digitalCode){
        if(!foreground||busy)return@LaunchedEffect
        val t=credential?:return@LaunchedEffect
        busy=true;invalidate()
        try{
            val identity=verified(t)
            val started=SystemClock.elapsedRealtime()
            val found=withContext(Dispatchers.IO){R93PaperReads.inspect(api,t,paper)}
            check(current(t)&&foreground)
            stock=found;stockAt=started;clock=SystemClock.elapsedRealtime()
            val issued=R93PaperPolicy.issued(found,paper)
            if(issued!=null&&clock-started in 0L..120_000L){
                withContext(Dispatchers.IO){check(current(t)&&api.verifiedSessionScope()==identity&&current(t))}
                if(foreground&&current(t)){onAssigned(issued);return@LaunchedEffect}
            }
            if(R93PaperPolicy.unused(found,paper)&&digitalCode!=null){
                mode="digital"
                val at=SystemClock.elapsedRealtime()
                val preview=withContext(Dispatchers.IO){
                    val v=R93PaperReads.digital(api,t,digitalCode,identify)
                    check(current(t)&&api.verifiedSessionScope()==identity)
                    v
                }
                check(foreground&&current(t))
                digital=preview;checkedAt=at;clock=SystemClock.elapsedRealtime()
            }
        }catch(e:CancellationException){throw e}
        catch(e:Exception){fail(e)}
        finally{busy=false}
    }
    fun checkGuest(){
        val t=credential?:return
        val n=normalize(phone)?:return
        if(!enabled||!stockFresh)return
        busy=true;guest=null;digital=null;checkedAt=0;message=null;name=""
        scope.launch{
            try{
                val identity=verified(t);val at=SystemClock.elapsedRealtime()
                val g=withContext(Dispatchers.IO){
                    check(R93PaperPolicy.unused(R93PaperReads.inspect(api,t,paper),paper))
                    val v=R93PaperReads.guest(api,t,paper,n,normalize)
                    check(current(t)&&api.verifiedSessionScope()==identity);v
                }
                check(foreground&&current(t)&&normalize(phone)==n)
                guest=g;checkedAt=at;clock=SystemClock.elapsedRealtime()
                if(g.state=="existing")name=g.name.orEmpty()
            }catch(e:CancellationException){throw e}
            catch(e:Exception){fail(e)}
            finally{busy=false}
        }
    }
    fun commit(which:String){
        val t=credential?:return
        val g=guest;val d=digital;val n=normalize(phone);val label=name.trim()
        if(!enabled||!previewFresh||which!=mode)return
        if(which=="guest"&&(g==null||n==null||!R93PaperPolicy.guestAllowed(g,paper,n)||
            (g.state=="new"&&!R93PaperPolicy.validName(label))||(g.state=="existing"&&label!=g.name)))return
        if(which=="digital"&&(d==null||digitalCode==null))return
        confirmation=null;busy=true;message=null;invalidate()
        scope.launch{
            try{
                val identity=verified(t)
                val assigned=withContext(Dispatchers.IO){
                    val wantedID=if(which=="guest")checkNotNull(g).let{it.cardId?:it.phone} else checkNotNull(d).cardId
                    val wantedIssuance=if(which=="guest")checkNotNull(g).createdAt else checkNotNull(d).createdAt
                    val newGuestName=if(which=="guest"&&g?.state=="new")label else null
                    try{
                    check(R93PaperPolicy.unused(R93PaperReads.inspect(api,t,paper),paper)){"Thẻ không còn chưa sử dụng."}
                    val expectedId:String
                    val expectedCreated:String
                    if(which=="guest"){
                        val old=checkNotNull(g)
                        val fresh=R93PaperReads.guest(api,t,paper,old.phone,normalize)
                        check(fresh==old){"Hồ sơ đã thay đổi. Xác minh lại."}
                        check(current(t)&&api.verifiedSessionScope()==identity)
                        val payload=JSONObject().put("mode","guest").put("code",paper).put("phone",old.phone).put("name",label)
                            .put("confirmed",true).put("expectedCardId",old.cardId?:JSONObject.NULL)
                            .put("expectedCreatedAt",old.createdAt?:JSONObject.NULL)
                        val receipt=api.callForSession(t,"adminPrintedBind",JSONArray().put(payload))
                        expectedId=receipt.paperString("cardId");expectedCreated=receipt.paperString("createdAt")
                        require(R93PaperPolicy.guestReceipt(old,expectedId,expectedCreated,receipt.optJSONObject("active")?.paperString("code"),
                            receipt.paperFlag("locked"),receipt.paperFlag("phoneVerified"),receipt.paperString("activation"),receipt.paperInt("version")))
                    }else{
                        val old=checkNotNull(d)
                        val fresh=R93PaperReads.digital(api,t,checkNotNull(digitalCode),identify)
                        check(fresh==old){"Hồ sơ đã thay đổi. Quét lại."}
                        check(current(t)&&api.verifiedSessionScope()==identity)
                        val receipt=api.callForSession(t,"adminPrintedAttach",JSONArray().put(old.cardId).put(old.createdAt).put(paper))
                        expectedId=old.cardId;expectedCreated=old.createdAt
                        require(R93PaperPolicy.attachReceipt(old,paper,receipt.paperString("cardId"),receipt.paperString("createdAt"),
                            receipt.optJSONObject("active")?.paperString("code"),receipt.paperFlag("locked")))
                    }
                    val result=R93PaperReads.inspect(api,t,paper)
                    check(result.state=="active"&&result.cardId==expectedId&&result.createdAt==expectedCreated&&
                        current(t)&&api.verifiedSessionScope()==identity)
                    R93PaperPolicy.IssuedPaper(paper,expectedId,expectedCreated)
                    }catch(original:Exception){
                        if(original is CancellationException||original is ApiClient.AuthException)throw original
                        R93PaperReads.reconcile(api,t,paper,wantedID,wantedIssuance,newGuestName,identity)
                            ?:throw original
                    }
                }
                if(current(t)&&foreground){onAssigned(assigned)}
                else message="Đã nhận phản hồi. Quét lại QR để mở hồ sơ."
            }catch(e:CancellationException){throw e}
            catch(e:ApiClient.AuthException){onLogin()}
            catch(_:Exception){message="Chưa xác nhận được thao tác. Kiểm tra lại trạng thái thẻ trước khi thử tiếp."}
            finally{busy=false;clearDigital()}
        }
    }
    LazyColumn(contentPadding=PaddingValues(16.dp),verticalArrangement=Arrangement.spacedBy(12.dp)){
        item {
            Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(p.surface).padding(16.dp),verticalArrangement=Arrangement.spacedBy(8.dp)){
                Icon(Icons.Default.CreditCard,null,tint=p.accent,modifier=Modifier.size(34.dp))
                Text("Kích hoạt thẻ giấy",fontSize=24.sp,fontWeight=FontWeight.SemiBold,color=p.ink)
                Text(when(stock?.state){"unused"->"Thẻ chưa sử dụng";"active"->"Thẻ đã kích hoạt";"locked"->"Thẻ đang khóa";"retired"->"Thẻ đã thu hồi";null->"Chưa xác minh thẻ";else->"QR không thuộc lô thẻ HouseNail"},fontWeight=FontWeight.Bold,color=p.accent)
                Text("Mã thẻ: …"+paper.takeLast(8),fontSize=12.sp,color=p.secondary)
                if(busy)LinearProgressIndicator(Modifier.fillMaxWidth())
                message?.let{Text(it,color=p.secondary,fontSize=13.sp)}
                TextButton(onClick={clearDigital();refresh++},enabled=enabled){Text("Kiểm tra lại thẻ")}
                val issued=R93PaperPolicy.issued(stock,paper)
                if(issued!=null)Button(onClick={onAssigned(issued)},enabled=enabled&&clock-stockAt in 0L..120_000L,modifier=Modifier.fillMaxWidth()){Text("Mở hồ sơ tích điểm")}
                if(stock?.state=="unused"&&!stockFresh)Text("Kết quả kiểm tra đã hết hạn. Hãy kiểm tra lại.",fontSize=12.sp,color=p.secondary)
            }
        }
        if(stockFresh)item {
            Row(horizontalArrangement=Arrangement.spacedBy(6.dp)){
                FilterChip(selected=mode=="digital",onClick={mode="digital";guest=null;checkedAt=0;digital=null;clearDigital()},enabled=enabled,label={Text("Có tài khoản")},modifier=Modifier.weight(1f))
                FilterChip(selected=mode=="guest",onClick={mode="guest";digital=null;guest=null;checkedAt=0;clearDigital()},enabled=enabled,label={Text("Chưa có tài khoản")},modifier=Modifier.weight(1f))
            }
        }
        if(stockFresh&&mode=="digital")item{
            Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(p.surface).padding(14.dp),verticalArrangement=Arrangement.spacedBy(8.dp)){
                Text("Liên kết thẻ điện tử",fontWeight=FontWeight.Bold,color=p.ink)
                Text("Quét QR điện tử của khách. Không thay thế thẻ giấy đang hoạt động.",fontSize=12.sp,color=p.secondary)
                Row(horizontalArrangement=Arrangement.spacedBy(8.dp)){
                    Button(onClick=scanDigital,enabled=enabled,modifier=Modifier.weight(1f)){Text("Quét QR")}
                    OutlinedButton(onClick=photoDigital,enabled=enabled,modifier=Modifier.weight(1f)){Text("Chọn ảnh")}
                }
                OutlinedButton(onClick=onSmartLink,enabled=enabled,modifier=Modifier.fillMaxWidth()){Text("Dùng mã ghép một lần")}
                digital?.let{d->
                    Text(d.name,fontWeight=FontWeight.SemiBold,color=p.ink)
                    Text("Điểm: ${d.cycle}/6 · Tổng lượt: ${d.total}",color=p.secondary,fontSize=13.sp)
                    Button(onClick={confirmation="digital"},enabled=enabled&&previewFresh,modifier=Modifier.fillMaxWidth()){Text("Xác nhận ghép thẻ")}
                }
            }
        }
        if(stockFresh&&mode=="guest")item{
            Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(p.surface).padding(14.dp),verticalArrangement=Arrangement.spacedBy(8.dp)){
                Text("Thẻ giấy không cần tài khoản",fontWeight=FontWeight.Bold,color=p.ink)
                Text("Xác minh số điện thoại trước khi cấp thẻ. Không tạo tài khoản đăng nhập.",color=p.secondary,fontSize=12.sp)
                OutlinedTextField(phone,{phone=it;guest=null;checkedAt=0;name=""},enabled=enabled,label={Text("Số điện thoại")},singleLine=true,modifier=Modifier.fillMaxWidth())
                Button(onClick={checkGuest()},enabled=enabled&&normalize(phone)!=null,modifier=Modifier.fillMaxWidth()){Text("Kiểm tra số điện thoại")}
                guest?.let{g->
                    if(g.state=="new")OutlinedTextField(name,{name=it},enabled=enabled,label={Text("Tên khách mới")},singleLine=true,modifier=Modifier.fillMaxWidth())
                    else{
                        Text(g.name.orEmpty(),fontWeight=FontWeight.SemiBold,color=p.ink)
                        Text("Điểm cũ: ${g.cycle}/6 · Tổng lượt: ${g.total}",color=p.secondary,fontSize=13.sp)
                    }
                    Text(if(g.registrationSupported)"Khách có thể đăng ký tài khoản sau bằng số điện thoại này theo quy trình xác minh của máy chủ." else "Chưa xác nhận được hỗ trợ đăng ký tài khoản sau.",fontSize=12.sp,color=p.secondary)
                    Button(onClick={confirmation="guest"},enabled=enabled&&previewFresh&&(if(g.state=="new")R93PaperPolicy.validName(name)else !g.name.isNullOrBlank()),modifier=Modifier.fillMaxWidth()){Text("Kích hoạt thẻ giấy")}
                }
            }
        }
    }
    confirmation?.let{which->AlertDialog(onDismissRequest={confirmation=null},
        title={Text(if(which=="guest")"Xác nhận kích hoạt thẻ giấy?" else "Xác nhận ghép thẻ điện tử?")},
        text={Text(if(which=="guest")"Khách: "+name.trim()+" · "+phone.trim()+". Không tạo tài khoản đăng nhập." else "Ghép thẻ cho "+digital?.name.orEmpty()+". Giữ nguyên điểm hiện có.")},
        dismissButton={TextButton(onClick={confirmation=null}){Text("Hủy")}},
        confirmButton={TextButton(onClick={commit(which)},enabled=enabled&&previewFresh){Text("Xác nhận")}})}
}
