package sk.housenail.manager

import androidx.compose.foundation.background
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.time.Instant
import java.time.format.DateTimeFormatter

internal object R93SessionPolicy {
    data class Row(val id:String,val current:Boolean,val device:String?,val issuedAt:Long?,val lastSeenAt:Long?,val expiresAt:Long)
    data class Reply(val rows:List<Row>,val truncated:Boolean,val revoked:Int?)
    private fun JSONObject.number(k:String):Long {
        val n=get(k) as? Number?:error("Invalid number")
        val v=n.toLong();require(n.toDouble()==v.toDouble());return v
    }
    fun decode(j:JSONObject):Reply{
        require(j.opt("ok")==true&&j.number("sessionManagementVersion")==1L)
        val a=j.getJSONArray("sessions");require(a.length() in 1..100)
        val rows=List(a.length()){i->
            val row=a.getJSONObject(i)
            Row(row.getString("id"),row.get("current") as Boolean,
                if(row.isNull("deviceType"))null else row.getString("deviceType"),
                if(row.isNull("issuedAt"))null else row.number("issuedAt"),
                if(row.isNull("lastSeenAt"))null else row.number("lastSeenAt"),row.number("expiresAt"))
        }
        require(rows.count{it.current}==1&&rows.map{it.id}.distinct().size==rows.size&&rows.all{
            it.id.matches(Regex("[a-f0-9]{64}"))&&it.expiresAt>0
        })
        val revoked=if(j.isNull("revoked"))null else j.number("revoked").also{require(it in 0L..Int.MAX_VALUE.toLong())}.toInt()
        return Reply(rows,j.get("truncated") as Boolean,revoked)
    }
}
@Composable
private fun R93SecretField(label:String,value:String,onValue:(String)->Unit,enabled:Boolean){
    var visible by remember{mutableStateOf(false)}
    OutlinedTextField(value,onValue,enabled=enabled,singleLine=true,label={Text(label)},modifier=Modifier.fillMaxWidth(),
        keyboardOptions=KeyboardOptions(keyboardType=KeyboardType.Password),
        visualTransformation=if(visible)VisualTransformation.None else PasswordVisualTransformation(),
        trailingIcon={IconButton(onClick={visible=!visible},enabled=enabled){
            Icon(if(visible)Icons.Default.VisibilityOff else Icons.Default.Visibility,if(visible)"Ẩn mật khẩu" else "Hiện mật khẩu")
        }})
}
@Composable
internal fun R93PasswordScreen(api:ApiClient,p:MainActivity.Palette,session:String,lifecycle:Lifecycle,onLogin:()->Unit){
    val scope=rememberCoroutineScope()
    val activity=LocalContext.current as? android.app.Activity
    DisposableEffect(activity){
        val window=activity?.window
        val flag=android.view.WindowManager.LayoutParams.FLAG_SECURE
        val alreadySecure=window?.attributes?.flags?.let{it and flag!=0}==true
        window?.addFlags(flag)
        onDispose{if(!alreadySecure)window?.clearFlags(flag)}
    }
    val credential=remember(session){runCatching{HNNativeSession.current()}.getOrNull()}
    var old by remember(session){mutableStateOf("")}
    var next by remember(session){mutableStateOf("")}
    var confirm by remember(session){mutableStateOf("")}
    var remaining by remember(session){mutableIntStateOf(ApiClient.passwordRetryRemaining())}
    var busy by remember(session){mutableStateOf(false)}
    var message by remember(session){mutableStateOf<String?>(null)}
    var foreground by remember(session){mutableStateOf(lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED))}
    var reauthenticate by remember(session){mutableStateOf(false)}
    var changed by remember(session){mutableStateOf(false)}
    DisposableEffect(lifecycle,session){
        val observer=LifecycleEventObserver{_,event->when(event){
            Lifecycle.Event.ON_RESUME->foreground=true
            Lifecycle.Event.ON_PAUSE,Lifecycle.Event.ON_STOP->{foreground=false;old="";next="";confirm=""}
            else->Unit
        }}
        lifecycle.addObserver(observer);onDispose{lifecycle.removeObserver(observer)}
    }
    LaunchedEffect(session){while(true){remaining=ApiClient.passwordRetryRemaining();delay(1000)}}
    val length=next.codePointCount(0,next.length)
    val valid=old.isNotEmpty()&&length in 12..128&&next==confirm&&next!=old
    LazyColumn(contentPadding=PaddingValues(18.dp),verticalArrangement=Arrangement.spacedBy(14.dp)){
        item{
            Icon(Icons.Default.Security,null,tint=p.accent,modifier=Modifier.size(36.dp))
            Text("Bảo mật tài khoản",fontSize=25.sp,fontWeight=FontWeight.SemiBold,color=p.ink)
            Text("Xác nhận mật khẩu hiện tại. Máy chủ thu hồi phiên cũ khi đổi thành công. Không dùng OTP của khách để đổi mật khẩu quản lý.",fontSize=13.sp,color=p.secondary)
        }
        item{R93SecretField("Mật khẩu hiện tại",old,{old=it},!busy&&!reauthenticate)}
        item{R93SecretField("Mật khẩu mới",next,{next=it},!busy&&!reauthenticate)
            Text("Từ 12 đến 128 ký tự, khác mật khẩu hiện tại.",fontSize=12.sp,color=p.secondary)}
        item{R93SecretField("Nhập lại mật khẩu mới",confirm,{confirm=it},!busy&&!reauthenticate)
            if(confirm.isNotEmpty()&&confirm!=next)Text("Mật khẩu nhập lại chưa khớp.",color=MaterialTheme.colorScheme.error,fontSize=12.sp)}
        item{
            if(remaining>0)Text("Thử lại sau "+String.format(java.util.Locale.ROOT,"%02d:%02d",remaining/60,remaining%60),color=p.secondary)
            if(busy)LinearProgressIndicator(Modifier.fillMaxWidth())
            Button(onClick={
                val ticket=credential?:return@Button
                val current=old;val candidate=next
                old="";next="";confirm="";busy=true;message=null
                scope.launch{
                    try{
                        withContext(Dispatchers.IO){api.changeOwnPassword(ticket,current,candidate)}
                        changed=true;reauthenticate=true
                    }catch(e:CancellationException){throw e}
                    catch(e:ApiClient.AuthException){onLogin()}
                    catch(e:ApiClient.PasswordUncertainException){reauthenticate=true}
                    catch(e:ApiClient.RateLimitException){remaining=ApiClient.passwordRetryRemaining();message="Tạm khóa đổi mật khẩu. Thử lại sau thời gian chờ."}
                    catch(e:ApiClient.WrongPasswordException){message="Mật khẩu hiện tại không đúng."}
                    catch(_:Exception){message="Chưa thực hiện được yêu cầu. Kiểm tra kết nối và thử lại."}
                    finally{busy=false}
                }
            },enabled=valid&&!busy&&!reauthenticate&&foreground&&remaining==0&&credential?.let(HNNativeSession::isCurrent)==true,
                modifier=Modifier.fillMaxWidth()){Text("Lưu mật khẩu mới")}
            message?.let{Text(it,color=MaterialTheme.colorScheme.error,fontSize=13.sp)}
        }
    }
    if(reauthenticate)AlertDialog(onDismissRequest={},title={Text(if(changed)"Đã đổi mật khẩu" else "Cần xác nhận lại")},
        text={Text(if(changed)"Vui lòng đăng nhập bằng mật khẩu mới." else "Chưa xác nhận được kết quả. Hãy đăng nhập lại để kiểm tra, không gửi lại yêu cầu tự động.")},
        confirmButton={TextButton(onClick=onLogin){Text("Đăng nhập lại")}})
}
private val sessionStamp=DateTimeFormatter.ofPattern("dd/MM/yyyy · HH:mm").withZone(R93ParityPolicy.salonZone)
private fun sessionDate(t:Long)=runCatching{sessionStamp.format(Instant.ofEpochMilli(t))}.getOrDefault("Chưa xác định")
@Composable
internal fun R93SessionsScreen(api:ApiClient,p:MainActivity.Palette,session:String,lifecycle:Lifecycle,onLogin:()->Unit){
    val scope=rememberCoroutineScope()
    val credential=remember(session){runCatching{HNNativeSession.current()}.getOrNull()}
    var reply by remember(session){mutableStateOf<R93SessionPolicy.Reply?>(null)}
    var busy by remember(session){mutableStateOf(false)}
    var verified by remember(session){mutableStateOf(false)}
    var error by remember(session){mutableStateOf<String?>(null)}
    var notice by remember(session){mutableStateOf<String?>(null)}
    var confirmation by remember(session){mutableStateOf<String?>(null)}
    var foreground by remember(session){mutableStateOf(lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED))}
    fun request(action:String,target:String?=null){
        val t=credential?:return
        if(busy||!foreground||!HNNativeSession.isCurrent(t))return
        if(action!="listSessions"&&(!verified||(action=="revokeSession"&&reply?.rows?.none{it.id==target&&!it.current}!=false)))return
        busy=true;verified=false;error=null;notice=null;confirmation=null
        scope.launch{
            try{
                val result=withContext(Dispatchers.IO){
                    val identity=api.verifiedSessionScope();check(HNNativeSession.isCurrent(t))
                    val fields=JSONObject();target?.let{fields.put("sessionId",it)}
                    val r=R93SessionPolicy.decode(api.sessionManagement(t,action,fields))
                    require(action=="listSessions"||r.revoked!=null)
                    require(action!="revokeSession"||r.rows.none{it.id==target})
                    require(action!="revokeOtherSessions"||r.rows.all{it.current})
                    check(HNNativeSession.isCurrent(t)&&api.verifiedSessionScope()==identity)
                    r
                }
                check(HNNativeSession.isCurrent(t))
                reply=result;verified=foreground
                if(action!="listSessions")notice="Đã xác nhận thu hồi ${result.revoked} phiên."
            }catch(e:CancellationException){throw e}
            catch(e:ApiClient.AuthException){onLogin()}
            catch(_:Exception){reply=null;error="Chưa xác nhận được thao tác. Tải lại danh sách trước khi thử lại."}
            finally{busy=false}
        }
    }
    DisposableEffect(lifecycle,session){
        val observer=LifecycleEventObserver{_,event->when(event){
            Lifecycle.Event.ON_RESUME->foreground=true
            Lifecycle.Event.ON_PAUSE,Lifecycle.Event.ON_STOP->{foreground=false;verified=false;confirmation=null}
            else->Unit
        }}
        lifecycle.addObserver(observer);onDispose{lifecycle.removeObserver(observer)}
    }
    LaunchedEffect(session,foreground){if(foreground&&!busy)request("listSessions")}
    LazyColumn(contentPadding=PaddingValues(16.dp),verticalArrangement=Arrangement.spacedBy(12.dp)){
        item{
            Text("Bảo mật phiên đăng nhập",fontSize=23.sp,fontWeight=FontWeight.SemiBold,color=p.ink)
            Text("Xem và thu hồi quyền truy cập từ xa. Một thiết bị có thể có nhiều phiên đăng nhập.",color=p.secondary,fontSize=13.sp)
            if(busy)LinearProgressIndicator(Modifier.fillMaxWidth())
            error?.let{Text(it,color=MaterialTheme.colorScheme.error,fontSize=13.sp)}
            notice?.let{Text(it,color=p.accent,fontSize=13.sp)}
            TextButton(onClick={request("listSessions")},enabled=!busy&&foreground){Text("Tải lại")}
        }
        items(reply?.rows.orEmpty(),key={it.id}){r->
            Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(15.dp)).background(p.surface).padding(14.dp),verticalArrangement=Arrangement.spacedBy(6.dp)){
                Text(if(r.current)"Phiên hiện tại" else "Phiên khác",fontWeight=FontWeight.Bold,color=p.ink)
                Text(when(r.device){"ios"->"iOS";"android"->"Android";"web"->"Trình duyệt web";else->"Chưa xác định thiết bị"},color=p.secondary)
                r.issuedAt?.let{Text("Đăng nhập: "+sessionDate(it),fontSize=12.sp,color=p.secondary)}
                r.lastSeenAt?.let{Text("Hoạt động: "+sessionDate(it),fontSize=12.sp,color=p.secondary)}
                Text("Hết hạn: "+sessionDate(r.expiresAt),fontSize=12.sp,color=p.secondary)
                if(!r.current)TextButton(onClick={confirmation=r.id},enabled=verified&&!busy&&foreground){Text("Đăng xuất phiên này",color=MaterialTheme.colorScheme.error)}
            }
        }
        if(reply?.truncated==true)item{Text("Chỉ hiển thị tối đa 100 phiên.",fontSize=12.sp,color=p.secondary)}
        if(reply?.let{it.truncated||it.rows.any{r->!r.current}}==true)item{
            OutlinedButton(onClick={confirmation="all"},enabled=verified&&!busy&&foreground,modifier=Modifier.fillMaxWidth()){Text("Đăng xuất tất cả phiên khác",color=MaterialTheme.colorScheme.error)}
        }
    }
    confirmation?.let{target->AlertDialog(onDismissRequest={confirmation=null},title={Text("Thu hồi quyền truy cập?")},
        text={Text("Phiên hiện tại sẽ được giữ lại.")},dismissButton={TextButton(onClick={confirmation=null}){Text("Hủy")}},
        confirmButton={TextButton(onClick={if(target=="all")request("revokeOtherSessions")else request("revokeSession",target)},enabled=verified&&!busy&&foreground){Text("Thu hồi")}})}
}
