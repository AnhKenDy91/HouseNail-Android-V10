package sk.housenail.manager

import android.os.SystemClock
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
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

/** Manage one member's paper credential independently of the electronic loyalty card. */
internal object R93PaperManagementReader {
    fun decode(j:JSONObject,id:String,issued:String):R93PaperPolicy.LinkState {
        val raw=j.get("retiredCount") as? Number?:error("Invalid retired count")
        val n=raw.toInt()
        require(n>=0&&n.toDouble()==raw.toDouble()&&j.getString("cardId")==id&&j.getString("createdAt")==issued)
        val active=if(j.isNull("active"))null else j.getJSONObject("active").getString("code")
        require(active==null||Manager128Policy.paperCode(active)==active)
        return R93PaperPolicy.LinkState(id,issued,j.get("locked") as? Boolean?:error("Invalid card status"),active,n)
    }
    fun read(api:ApiClient,t:HNNativeSession.Ticket,id:String,issued:String)=
        decode(api.callForSession(t,"adminPrintedStatus",JSONArray().put(id).put(issued)),id,issued)
}

@Composable
internal fun R93PaperManagement(
    api:ApiClient,p:MainActivity.Palette,session:String,lifecycle:Lifecycle,
    id:String,issued:String,name:String,staff:Boolean,scanned:String?,
    identify:(String)->String?,onScan:()->Unit,onPhoto:()->Unit,onConsumeScan:()->Unit,
    onChanged:()->Unit,onClose:()->Unit,onLogin:()->Unit
){
    val scope=rememberCoroutineScope()
    val ticket=remember(session,id,issued){runCatching{HNNativeSession.current()}.getOrNull()}
    var active by remember(session,id,issued){mutableStateOf(lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED))}
    var state by remember(session,id,issued){mutableStateOf<R93PaperPolicy.LinkState?>(null)}
    var checkedAt by remember(session,id,issued){mutableLongStateOf(-1L)}
    var clock by remember(session,id,issued){mutableLongStateOf(SystemClock.elapsedRealtime())}
    var code by remember(session,id,issued){mutableStateOf("")}
    var reason by remember(session,id,issued){mutableStateOf("")}
    var busy by remember(session,id,issued){mutableStateOf(false)}
    var confirm by remember(session,id,issued){mutableStateOf<Boolean?>(null)}
    var message by remember(session,id,issued){mutableStateOf<String?>(null)}
    val enabled=active&&!busy&&ticket?.let(HNNativeSession::isCurrent)==true
    val fresh=enabled&&checkedAt>=0&&(clock-checkedAt in 0L..120_000L)
    val paper=identify(code)?.let(Manager128Policy::paperCode)
    suspend fun verified(t:HNNativeSession.Ticket):String=withContext(Dispatchers.IO){
        check(HNNativeSession.isCurrent(t))
        val s=api.verifiedSessionScope()
        check(HNNativeSession.isCurrent(t)&&s.startsWith(if(staff) "staff\n" else "owner\n"));s
    }
    fun install(value:R93PaperPolicy.LinkState){
        state=value;checkedAt=SystemClock.elapsedRealtime();clock=checkedAt
    }
    fun load(){
        val t=ticket?:return
        if(!active||busy||!HNNativeSession.isCurrent(t))return
        busy=true;state=null;checkedAt=-1;confirm=null;message=null
        scope.launch{
            try{
                val identity=verified(t)
                val value=withContext(Dispatchers.IO){
                    val v=R93PaperManagementReader.read(api,t,id,issued)
                    check(HNNativeSession.isCurrent(t)&&api.verifiedSessionScope()==identity);v
                }
                if(active&&HNNativeSession.isCurrent(t))install(value)
            }catch(e:CancellationException){throw e}
            catch(e:ApiClient.AuthException){onLogin()}
            catch(_:Exception){message="Chưa xác minh được trạng thái thẻ giấy."}
            finally{busy=false}
        }
    }
    fun change(revoke:Boolean){
        val t=ticket?:return
        val before=state?:return
        val why=reason.trim()
        val qr=if(revoke)before.active else paper
        if(!fresh||qr==null||(!revoke&&!R93PaperPolicy.canAttach(before,qr))||
            (revoke&&!R93PaperPolicy.canRevoke(before,!staff,why)))return
        busy=true;state=null;checkedAt=-1;confirm=null;message=null
        scope.launch{
            try{
                val identity=verified(t)
                val result=withContext(Dispatchers.IO){
                    val current=R93PaperManagementReader.read(api,t,id,issued)
                    require(current==before){"Trạng thái thẻ đã thay đổi."}
                    if(!revoke)require(R93PaperPolicy.unused(R93PaperReads.inspect(api,t,qr),qr)){"Thẻ giấy không còn chưa sử dụng."}
                    check(HNNativeSession.isCurrent(t)&&api.verifiedSessionScope()==identity)
                    val args=JSONArray().put(id).put(issued).put(qr)
                    if(revoke)args.put(why)
                    try {
                        val receipt=R93PaperManagementReader.decode(api.callForSession(t,if(revoke)"adminPrintedRevoke" else "adminPrintedAttach",args),id,issued)
                        require(R93PaperPolicy.transition(before,receipt,qr,revoke))
                        val next=R93PaperManagementReader.read(api,t,id,issued)
                        require(R93PaperPolicy.transition(before,next,qr,revoke)&&HNNativeSession.isCurrent(t)&&api.verifiedSessionScope()==identity)
                        next
                    }catch(original:Exception){
                        if(original is CancellationException||original is ApiClient.AuthException)throw original
                        check(HNNativeSession.isCurrent(t)&&api.verifiedSessionScope()==identity)
                        val observed=R93PaperManagementReader.read(api,t,id,issued)
                        val stock=R93PaperReads.inspect(api,t,qr)
                        val exact=if(revoke)stock.state=="retired" else stock.state=="active"&&stock.cardId==id&&stock.createdAt==issued
                        if(!exact||!R93PaperPolicy.transition(before,observed,qr,revoke))throw original
                        check(HNNativeSession.isCurrent(t)&&api.verifiedSessionScope()==identity)
                        observed
                    }
                }
                if(HNNativeSession.isCurrent(t)){
                    if(active){install(result);message=if(revoke)"Đã khóa riêng QR giấy." else "Đã liên kết thẻ giấy."}
                    code="";reason="";onChanged()
                }
            }catch(e:CancellationException){throw e}
            catch(e:ApiClient.AuthException){onLogin()}
            catch(_:Exception){
                message="Chưa xác nhận được thao tác. Tải lại trạng thái trước khi thực hiện tiếp."
                code="";reason=""
            }finally{busy=false}
        }
    }
    DisposableEffect(lifecycle,session,id,issued){
        val observer=LifecycleEventObserver{_,event->when(event){
            Lifecycle.Event.ON_RESUME->active=true
            Lifecycle.Event.ON_PAUSE,Lifecycle.Event.ON_STOP->{active=false;state=null;checkedAt=-1;confirm=null;reason=""}
            else->Unit
        }}
        lifecycle.addObserver(observer);onDispose{lifecycle.removeObserver(observer)}
    }
    LaunchedEffect(session,id,issued,active){if(active&&!busy)load()}
    LaunchedEffect(session,id,issued){while(true){clock=SystemClock.elapsedRealtime();delay(1000)}}
    LaunchedEffect(scanned){if(scanned!=null){code=scanned;onConsumeScan()}}
    AlertDialog(
        onDismissRequest={if(!busy)onClose()},
        title={Text("Quản lý thẻ giấy")},
        text={
            Column(Modifier.heightIn(max=480.dp).verticalScroll(rememberScrollState()),verticalArrangement=Arrangement.spacedBy(10.dp)){
                Text(name.ifBlank{"Khách hàng"},fontWeight=FontWeight.Bold,color=p.ink)
                Text("QR điện tử, điểm và ưu đãi giữ nguyên.",color=p.secondary,fontSize=12.sp)
                if(busy)LinearProgressIndicator(Modifier.fillMaxWidth())
                message?.let{Text(it,color=p.secondary,fontSize=13.sp)}
                val s=state
                if(s==null)Text("Chưa có trạng thái đã xác minh.",color=p.secondary)
                else{
                    Text("Đã khóa "+s.retiredCount+" thẻ giấy",color=p.secondary,fontSize=12.sp)
                    if(s.active!=null){
                        Text("Đang liên kết · …"+s.active.takeLast(8),fontWeight=FontWeight.SemiBold,color=p.accent)
                        if(!staff){
                            OutlinedTextField(reason,{if(it.length<=500)reason=it},enabled=fresh,label={Text("Lý do khóa QR giấy")},maxLines=3,modifier=Modifier.fillMaxWidth())
                            OutlinedButton(onClick={confirm=true},enabled=fresh&&R93PaperPolicy.canRevoke(s,true,reason),modifier=Modifier.fillMaxWidth()){
                                Text("Khóa riêng thẻ giấy",color=MaterialTheme.colorScheme.error)
                            }
                        }else Text("Chỉ chủ tiệm được khóa QR giấy.",fontSize=12.sp,color=p.secondary)
                    }else if(!s.locked){
                        Text("Chưa có thẻ giấy hoạt động.",color=p.ink)
                        OutlinedTextField(code,{code=it},enabled=fresh,singleLine=true,label={Text("QR thẻ giấy mới")},modifier=Modifier.fillMaxWidth())
                        Row(horizontalArrangement=Arrangement.spacedBy(6.dp)){
                            OutlinedButton(onClick=onScan,enabled=fresh,modifier=Modifier.weight(1f)){Text("Quét QR")}
                            OutlinedButton(onClick=onPhoto,enabled=fresh,modifier=Modifier.weight(1f)){Text("Chọn ảnh")}
                        }
                        Button(onClick={confirm=false},enabled=fresh&&paper!=null&&R93PaperPolicy.canAttach(s,paper),modifier=Modifier.fillMaxWidth()){Text("Liên kết thẻ giấy")}
                    }else Text("Thẻ thành viên đang khóa. Không thể cấp thẻ giấy.",color=p.secondary)
                    if(!fresh&&!busy)Text("Kết quả đã hết hạn. Tải lại trước khi thao tác.",fontSize=12.sp,color=p.secondary)
                }
                TextButton(onClick={load()},enabled=enabled){Text("Tải lại trạng thái")}
            }
        },
        confirmButton={TextButton(onClick=onClose,enabled=!busy){Text("Đóng")}}
    )
    confirm?.let{revoke->AlertDialog(onDismissRequest={confirm=null},
        title={Text(if(revoke)"Khóa vĩnh viễn QR giấy này?" else "Liên kết thẻ giấy?")},
        text={Text(if(revoke)"QR giấy sẽ ngừng hoạt động. QR điện tử và điểm của khách vẫn được giữ nguyên." else "Gắn thẻ chưa sử dụng với đúng hồ sơ khách này. Không thay đổi điểm.")},
        dismissButton={TextButton(onClick={confirm=null}){Text("Hủy")}},
        confirmButton={TextButton(onClick={change(revoke)},enabled=fresh){Text("Xác nhận",color=if(revoke)MaterialTheme.colorScheme.error else p.accent)}})}
}
