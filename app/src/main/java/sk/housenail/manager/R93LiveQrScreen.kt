package sk.housenail.manager

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.Settings
import android.os.SystemClock
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import com.google.zxing.BarcodeFormat
import com.google.zxing.ResultPoint
import com.journeyapps.barcodescanner.BarcodeCallback
import com.journeyapps.barcodescanner.BarcodeResult
import com.journeyapps.barcodescanner.BarcodeView
import com.journeyapps.barcodescanner.CameraPreview
import com.journeyapps.barcodescanner.DefaultDecoderFactory
import com.journeyapps.barcodescanner.Size

/** Embedded QR tab. The camera reads only; it cannot change bookings or loyalty. */
@Composable
internal fun R93LiveQrScreen(
    lifecycle: Lifecycle,
    session: String,
    photoPending: Boolean,
    accept: (String) -> Boolean,
    phone: (String) -> String?,
    onPhoto: () -> Unit,
    onLink: () -> Unit
) {
    val context=LocalContext.current
    val accent=Color(0xFFBAF5D6)
    var permission by remember(session){mutableStateOf(ContextCompat.checkSelfPermission(context,Manifest.permission.CAMERA)==PackageManager.PERMISSION_GRANTED)}
    var requested by remember(session){mutableStateOf(false)}
    var manual by remember(session){mutableStateOf(false)}
    var input by remember(session){mutableStateOf("")}
    var accepted by remember(session){mutableStateOf(false)}
    var cameraReady by remember(session){mutableStateOf(false)}
    var cameraFailed by remember(session){mutableStateOf(false)}
    var torch by remember(session){mutableStateOf(false)}
    var camera by remember(session){mutableStateOf<BarcodeView?>(null)}
    var message by remember(session){mutableStateOf("Đưa mã QR thẻ thành viên vào khung")}
    val latestAccept by rememberUpdatedState(accept)
    val hasCamera=context.packageManager.hasSystemFeature(PackageManager.FEATURE_CAMERA_ANY)
    val hasFlash=context.packageManager.hasSystemFeature(PackageManager.FEATURE_CAMERA_FLASH)
    val launcher=rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()){granted->
        permission=granted;requested=true;cameraFailed=false
        if(!granted)message="Camera chưa được cấp quyền. Có thể chọn ảnh hoặc nhập số điện thoại."
    }
    LaunchedEffect(session){
        if(hasCamera&&!permission&&!requested){requested=true;launcher.launch(Manifest.permission.CAMERA)}
    }
    DisposableEffect(lifecycle,context) {
        val observer=LifecycleEventObserver{_,event->
            if(event==Lifecycle.Event.ON_RESUME) {
                permission=ContextCompat.checkSelfPermission(context,Manifest.permission.CAMERA)==PackageManager.PERMISSION_GRANTED
            }
        }
        lifecycle.addObserver(observer)
        onDispose{lifecycle.removeObserver(observer)}
    }
    fun stopCamera(){
        camera?.let{v->runCatching{v.setTorch(false)};runCatching{v.pause()}}
        torch=false;cameraReady=false
    }
    fun submit(value:String):Boolean{
        if(accepted)return true
        // Mark accepted before navigating to avoid repeated camera callbacks.
        accepted=true
        if(latestAccept(value)){stopCamera();return true}
        accepted=false;message="Mã QR không hợp lệ. Vui lòng quét thẻ HouseNail."
        return false
    }
    BoxWithConstraints(Modifier.fillMaxSize().background(Color.Black)) {
        val size=minOf(280.dp,(maxWidth-56.dp).coerceAtLeast(80.dp),(maxHeight*0.43f).coerceAtLeast(80.dp))
        if(permission&&hasCamera&&!manual&&!accepted&&!cameraFailed&&!photoPending){
            val side=(size.value*context.resources.displayMetrics.density).toInt().coerceAtLeast(100)
            val view=remember(session,side){
                BarcodeView(context).apply{
                    setUseTextureView(true)
                    setFramingRectSize(Size(side,side))
                    decoderFactory=DefaultDecoderFactory(listOf(BarcodeFormat.QR_CODE))
                }
            }
            key(view) { AndroidView(factory={view},modifier=Modifier.fillMaxSize()) }
            val latestSubmit by rememberUpdatedState<(String)->Boolean>({submit(it)})
            DisposableEffect(view,lifecycle){
                camera=view
                var alive=true
                var lastValue=""
                var lastAt=0L
                val listener=object:CameraPreview.StateListener{
                    override fun previewSized(){}
                    override fun previewStarted(){if(alive){cameraReady=true;message="Đưa mã QR thẻ thành viên vào khung"}}
                    override fun previewStopped(){if(alive){cameraReady=false;torch=false}}
                    override fun cameraError(error:Exception){if(alive){cameraReady=false;cameraFailed=true;torch=false;message="Không mở được camera. Hãy thử lại hoặc chọn ảnh."}}
                    override fun cameraClosed(){}
                }
                view.addStateListener(listener)
                view.decodeContinuous(object:BarcodeCallback{
                    override fun barcodeResult(result:BarcodeResult?){
                        if(!alive||!lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)||accepted)return
                        val value=result?.text?.trim().orEmpty()
                        val now=SystemClock.elapsedRealtime()
                        if(value.isEmpty()||(value==lastValue&&now-lastAt<1800L))return
                        lastValue=value;lastAt=now;latestSubmit(value)
                    }
                    override fun possibleResultPoints(resultPoints:MutableList<ResultPoint>?){}
                })
                fun resume(){if(alive&&ContextCompat.checkSelfPermission(context,Manifest.permission.CAMERA)==PackageManager.PERMISSION_GRANTED){runCatching{view.resume()}.onFailure{cameraFailed=true;message="Không mở được camera."}}}
                fun pause(){runCatching{view.setTorch(false)};runCatching{view.pause()};torch=false;cameraReady=false}
                val observer=LifecycleEventObserver{_,event->when(event){
                    Lifecycle.Event.ON_RESUME->resume()
                    Lifecycle.Event.ON_PAUSE,Lifecycle.Event.ON_STOP->pause()
                    else->Unit
                }}
                lifecycle.addObserver(observer)
                if(lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)&&!view.isPreviewActive)resume()
                onDispose{
                    alive=false;lifecycle.removeObserver(observer);view.stopDecoding();pause()
                    if(camera===view)camera=null
                }
            }
        }
        Box(Modifier.fillMaxSize().background(Brush.verticalGradient(listOf(Color.Black.copy(alpha=.78f),Color.Transparent,Color.Black.copy(alpha=.86f)))))
        Column(Modifier.fillMaxSize().padding(16.dp),horizontalAlignment=Alignment.CenterHorizontally){
            Icon(Icons.Default.QrCodeScanner,null,tint=accent,modifier=Modifier.size(30.dp))
            Text("HOUSE NAIL",fontSize=20.sp,fontFamily=FontFamily.Serif,fontWeight=FontWeight.SemiBold,letterSpacing=3.sp,color=Color.White)
            Text("QUÉT THẺ THÀNH VIÊN",fontSize=11.sp,fontWeight=FontWeight.SemiBold,letterSpacing=1.5.sp,color=accent)
            Spacer(Modifier.weight(1f))
            if(!manual){
                Box(Modifier.size(size).border(2.dp,accent,RoundedCornerShape(22.dp)),contentAlignment=Alignment.Center){
                    if(cameraReady)Box(Modifier.fillMaxWidth(.83f).height(1.dp).background(accent))
                    else Icon(Icons.Default.QrCodeScanner,null,tint=accent.copy(alpha=.5f),modifier=Modifier.size(54.dp))
                }
                Text(if(photoPending)"Đang đọc mã QR từ ảnh…" else if(!hasCamera)"Thiết bị không có camera" else if(cameraReady||cameraFailed||!permission)message else "Đang mở camera…",
                    color=Color.White,textAlign=TextAlign.Center,fontSize=13.sp,modifier=Modifier.padding(top=12.dp).clip(RoundedCornerShape(14.dp)).background(Color.Black.copy(alpha=.72f)).padding(12.dp))
            }else{
                Text("Tìm thẻ theo số điện thoại",color=Color.White,fontWeight=FontWeight.SemiBold)
                Spacer(Modifier.height(8.dp))
                OutlinedTextField(value=input,onValueChange={input=it},singleLine=true,
                    label={Text("Số điện thoại khách hàng",color=accent)},keyboardOptions=KeyboardOptions(keyboardType=KeyboardType.Phone),
                    modifier=Modifier.fillMaxWidth(),colors=OutlinedTextFieldDefaults.colors(focusedTextColor=Color.White,unfocusedTextColor=Color.White,focusedBorderColor=accent,unfocusedBorderColor=accent))
                Button(onClick={phone(input)?.let{submit(it)}},enabled=phone(input)!=null,modifier=Modifier.fillMaxWidth().padding(top=8.dp),
                    colors=ButtonDefaults.buttonColors(containerColor=accent,contentColor=Color.Black)){Text("Mở thẻ khách")}
            }
            Spacer(Modifier.weight(1f))
            Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(8.dp)){
                R93QrControl(if(torch)"Tắt đèn" else "Bật đèn",Icons.Default.FlashlightOn,accent,Modifier.weight(1f),cameraReady&&hasFlash&&!manual){
                    camera?.let{v->val next=!torch;runCatching{v.setTorch(next)}.onSuccess{torch=next}.onFailure{message="Không điều khiển được đèn flash."}}
                }
                R93QrControl("Thư viện ảnh",Icons.Default.PhotoLibrary,accent,Modifier.weight(1f),!accepted&&!photoPending){stopCamera();onPhoto()}
                R93QrControl(if(manual)"Quay lại quét" else "Nhập SĐT",Icons.Default.Keyboard,accent,Modifier.weight(1f),!accepted&&!photoPending){stopCamera();manual=!manual;message="Đưa mã QR thẻ thành viên vào khung"}
            }
            if(!permission&&hasCamera){
                TextButton(onClick={
                    if(!requested){requested=true;launcher.launch(Manifest.permission.CAMERA)}
                    else context.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,Uri.parse("package:"+context.packageName)))
                }){Text("Cấp quyền camera trong Cài đặt",color=accent)}
            }else if(cameraFailed){
                TextButton(onClick={cameraFailed=false;message="Đang mở camera…"}){Text("Thử lại camera",color=accent)}
            }
            TextButton(onClick={stopCamera();onLink()},enabled=!photoPending&&!accepted){Text("Ghép thẻ giấy thông minh",color=accent)}
            Text("Quét QR để mở thẻ · Tích điểm sau khi xác nhận",fontSize=12.sp,color=Color.White,textAlign=TextAlign.Center)
        }
    }
}

@Composable
private fun R93QrControl(label:String,icon:androidx.compose.ui.graphics.vector.ImageVector,accent:Color,modifier:Modifier,enabled:Boolean,onClick:()->Unit){
    OutlinedButton(onClick=onClick,enabled=enabled,modifier=modifier.heightIn(min=65.dp),shape=RoundedCornerShape(15.dp),
        border=androidx.compose.foundation.BorderStroke(1.dp,accent.copy(alpha=if(enabled).7f else .25f)),
        colors=ButtonDefaults.outlinedButtonColors(contentColor=accent),contentPadding=PaddingValues(5.dp)){
        Column(horizontalAlignment=Alignment.CenterHorizontally){
            Icon(icon,null,modifier=Modifier.size(23.dp))
            Text(label,fontSize=11.sp,textAlign=TextAlign.Center,color=if(enabled)Color.White else Color.Gray)
        }
    }
}
