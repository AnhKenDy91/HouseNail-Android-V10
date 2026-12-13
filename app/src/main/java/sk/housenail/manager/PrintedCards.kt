package sk.housenail.manager

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.OpenableColumns
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.graphics.asImageBitmap
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.pdf.PdfDocument
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import com.google.zxing.qrcode.decoder.ErrorCorrectionLevel
import com.google.zxing.qrcode.encoder.Encoder
import java.io.File
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

private val printedCode = Regex("HNP[A-F0-9]{32}")
private data class PrintLot(val id: String, val count: Int, val issued: Int)

@Composable
internal fun PrintedCards(
    api: ApiClient,
    identify: (String) -> String?,
    onInspect: (String) -> Unit,
    onScan: () -> Unit,
    onPhoto: () -> Unit,
    onLogin: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val preferences = remember { context.getSharedPreferences("printed_batches", Context.MODE_PRIVATE) }
    val ticket=remember{runCatching{HNNativeSession.current()}.getOrNull()}
    val ownerKey=remember(ticket){R107ParityGuard.printOwnerKey(ticket?.let{HNNativeSession.verifiedScope(it)})}
    val pendingPrefs=remember(ownerKey){ownerKey?.let{context.getSharedPreferences("printed_batches_owner_"+it,Context.MODE_PRIVATE)}}
    var quantity by rememberSaveable(ownerKey){mutableStateOf((pendingPrefs?.getInt("pending_count",100)?:100).toString())}
    var legacyReviewed by remember(ownerKey){mutableStateOf(pendingPrefs?.getBoolean("legacy_reviewed",false)==true)}
    val legacyPending=preferences.contains("pending_id")
    var code by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var status by remember { mutableStateOf("") }
    var lots by remember { mutableStateOf<List<PrintLot>>(emptyList()) }
    var next by remember { mutableStateOf<String?>(null) }
    var removing by remember { mutableStateOf<PrintLot?>(null) }
    var lastPdf by remember { mutableStateOf<File?>(null) }
    var workspace by rememberSaveable { mutableStateOf("In thẻ") }
    var createdLot by remember { mutableStateOf<PrintLot?>(null) }
    var size by remember {
        mutableStateOf(R107PrintGeometry.parse(preferences.getString("print_width_mm","85").orEmpty(),
            preferences.getString("print_height_mm","55").orEmpty()) ?: R107PrintGeometry.Size(85.0,55.0))
    }
    var bleed by remember { mutableStateOf(R107PrintGeometry.parseBleed(preferences.getString("print_bleed_mm","3").orEmpty()) ?: 3.0) }
    var bleedText by remember { mutableStateOf("") }
    var templateName by remember { mutableStateOf(preferences.getString("print_template_name","").orEmpty()) }
    var preview by remember { mutableStateOf<R107ProfessionalPrint.Preview?>(null) }
    var previewBleed by remember { mutableStateOf(false) }
    DisposableEffect(preview?.candidate){val candidate=preview?.candidate;onDispose{candidate?.delete()}}
    var editingSize by remember { mutableStateOf(false) }
    var widthText by remember { mutableStateOf("") }
    var heightText by remember { mutableStateOf("") }
    fun openSizeSettings() {
        widthText=size.widthMm.toString()
        heightText=size.heightMm.toString()
        bleedText=bleed.toString()
        editingSize=true
    }
    fun ownerTicket():HNNativeSession.Ticket{
        val t=ticket?:throw ApiClient.AuthException()
        val scope=api.verifiedSessionScope()
        if(!HNNativeSession.isCurrent(t)||ownerKey==null||R107ParityGuard.printOwnerKey(scope)!=ownerKey)
            throw ApiClient.AuthException()
        return t
    }

    suspend fun history(cursor: String? = null) {
        val response = withContext(Dispatchers.IO) { api.callForSession(ownerTicket(),"adminPrintedList", JSONArray().put(cursor ?: JSONObject.NULL)) }
        val rows = response.getJSONArray("items")
        val loaded = List(rows.length()) { i ->
            val item = rows.getJSONObject(i)
            PrintLot(item.getString("batchId"), item.getInt("count"), item.getInt("issued"))
        }
        require(loaded.map{it.id}.distinct().size==loaded.size&&loaded.all{it.count in 1..2000&&it.issued in 0..it.count&&runCatching{UUID.fromString(it.id).toString().equals(it.id,true)}.getOrDefault(false)})
        check(HNNativeSession.isCurrent(ticket))
        lots = if (cursor == null) loaded else (lots + loaded).distinctBy { it.id }
        next = response.optString("next").takeUnless { response.isNull("next") || it.isBlank() }
    }

    fun run(action: suspend () -> Unit) {
        if (busy) return
        busy = true
        status = "Đang xử lý…"
        scope.launch {
            try {
                action()
                status = ""
            } catch (exception: CancellationException) {
                throw exception
            } catch (_: ApiClient.AuthException) {
                onLogin()
            } catch (exception: Exception) {
                status = exception.message ?: "Không thực hiện được thao tác."
            } finally {
                busy = false
            }
        }
    }

    fun settings():R107ProfessionalPrint.Settings{
        val template=R107ProfessionalPrint.template(context)
        check(templateName.isBlank()||template.isFile){"Mẫu PDF đã mất. Chọn lại mẫu hoặc dùng HouseNail mặc định."}
        return R107ProfessionalPrint.Settings(size,bleed,template.takeIf{it.isFile})
    }
    fun shareFiles(files:List<File>){
        require(files.isNotEmpty())
        val uris=ArrayList(files.map{FileProvider.getUriForFile(context,context.packageName+".printed",it)})
        val intent=Intent(if(uris.size==1)Intent.ACTION_SEND else Intent.ACTION_SEND_MULTIPLE).apply{
            type="application/pdf"
            if(uris.size==1)putExtra(Intent.EXTRA_STREAM,uris.first())else putParcelableArrayListExtra(Intent.EXTRA_STREAM,uris)
            clipData=android.content.ClipData.newUri(context.contentResolver,"HouseNail PDF",uris.first()).apply{
                uris.drop(1).forEach{addItem(android.content.ClipData.Item(it))}
            }
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        context.startActivity(Intent.createChooser(intent,if(uris.size==1)"Lưu hoặc chia sẻ PDF A4" else "Chia sẻ 2 PDF cho xưởng"))
    }
    fun closePreview(){preview?.candidate?.delete();preview=null;previewBleed=false}
    fun openPreview(uri:Uri?=null){
        run{
            val chosenSize=size;val chosenBleed=bleed
            val result=withContext(Dispatchers.IO){
                val t=ownerTicket()
                var candidate:File?=null
                try{
                    val selected=if(uri!=null){
                        candidate=R107ProfessionalPrint.stage(context,uri)
                        R107ProfessionalPrint.Settings(chosenSize,chosenBleed,candidate)
                    }else settings()
                    val name=if(uri!=null){
                        context.contentResolver.query(uri,arrayOf(OpenableColumns.DISPLAY_NAME),null,null,null)?.use{cursor->
                            if(cursor.moveToFirst())cursor.getString(0)?.take(100)else null
                        }?:"Mẫu PDF"
                    }else templateName.ifBlank{"HouseNail mặc định"}
                    val rendered=R107ProfessionalPrint.preview(context,name,candidate,selected)
                    check(HNNativeSession.isCurrent(t));rendered
                }catch(e:Exception){candidate?.delete();throw e}
            }
            if(!HNNativeSession.isCurrent(ticket)){result.candidate?.delete();throw ApiClient.AuthException()}
            closePreview();preview=result
        }
    }
    val importer=rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()){uri->
        if(uri!=null)openPreview(uri)
    }
    fun exportLot(lot:PrintLot,press:Boolean=false){
        run{
            val files=withContext(Dispatchers.IO){
                val t=ownerTicket()
                val chosen=settings()
                val batch=api.callForSession(t,"adminPrintedOpen",JSONArray().put(lot.id))
                val rows=batch.getJSONArray("cards")
                require(batch.optString("batchId")==lot.id&&rows.length()==lot.count&&HNNativeSession.isCurrent(t))
                val codes=List(rows.length()){rows.getJSONObject(it).getString("code")}
                val result=if(press)R107ProfessionalPrint.press(context,lot.id,codes,chosen)
                    else listOf(if(chosen.template!=null)R107ProfessionalPrint.a4(context,lot.id,codes,chosen)
                        else writePrintedCardsPdf(context,lot.id,codes,chosen.size))
                if(!HNNativeSession.isCurrent(t)){result.forEach{it.delete()};throw ApiClient.AuthException()}
                result
            }
            if(!HNNativeSession.isCurrent(ticket)){files.forEach{it.delete()};throw ApiClient.AuthException()}
            if(!press)lastPdf=files.first()
            shareFiles(files)
        }
    }

    LaunchedEffect(Unit) { run { history() } }
    LazyColumn(contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        item {
            Text("Thẻ QR in sẵn",fontWeight=FontWeight.SemiBold,fontSize=22.sp)
            Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(6.dp)){
                listOf("In thẻ","Gắn thẻ","Lịch sử").forEach{label->
                    FilterChip(selected=workspace==label,onClick={workspace=label},enabled=!busy,
                        label={Text(label,fontSize=11.sp,maxLines=1)},modifier=Modifier.weight(1f))
                }
            }
        }
        if (status.isNotBlank()) item { Text(status) }
        if (workspace=="In thẻ") {
            val hasPending=pendingPrefs?.contains("pending_id")==true
            if(legacyPending&&!legacyReviewed&&!hasPending)item{
                Card(Modifier.fillMaxWidth()){
                    Column(Modifier.padding(12.dp),verticalArrangement=Arrangement.spacedBy(6.dp)){
                        Text("Có lô cũ chưa xác định tài khoản",fontWeight=FontWeight.SemiBold)
                        Text("Kiểm tra lịch sử trên máy chủ trước khi tạo lô mới để tránh tạo trùng. Lô cũ không tự động được gửi lại.",fontSize=12.sp)
                        TextButton(enabled=!busy,onClick={workspace="Lịch sử";run{history()}}){Text("Kiểm tra lịch sử")}
                        OutlinedButton(enabled=!busy&&pendingPrefs!=null,onClick={
                            if(pendingPrefs?.edit()?.putBoolean("legacy_reviewed",true)?.commit()==true)legacyReviewed=true
                        }){Text("Đã đối chiếu lịch sử")}
                    }
                }
            }
            item {
                OutlinedTextField(quantity, { quantity = it.filter(Char::isDigit).take(4) },
                    label = { Text("Số thẻ (1–2.000)") }, enabled = !busy && pendingPrefs!=null && !hasPending,
                    singleLine = true, modifier = Modifier.fillMaxWidth())
            }
            item {
                Button(enabled = !busy&&pendingPrefs!=null&&(!legacyPending||legacyReviewed||hasPending), onClick = {
                    val journal=pendingPrefs
                    if(journal!=null){
                        val saved = journal.getString("pending_id", null)
                        val count = if (saved != null) journal.getInt("pending_count", 0) else quantity.toIntOrNull()
                        if (count == null || count !in 1..2000) {
                            status = "Nhập số lượng từ 1 đến 2.000."
                        } else run {
                            val id = saved ?: UUID.randomUUID().toString()
                            require(R107ParityGuard.pendingLot(id,count)){"Mã lô chờ không hợp lệ. Kiểm tra lịch sử."}
                            withContext(Dispatchers.IO) {
                                val t=ownerTicket()
                                check(journal.edit().putString("pending_id",id).putInt("pending_count",count).commit()){
                                    "Không lưu được mã lô để thử lại."
                                }
                                val batch=api.callForSession(t,"adminPrintedCreate",JSONArray().put(id).put(count))
                                val rows=batch.getJSONArray("cards");val codes=List(rows.length()){rows.getJSONObject(it).getString("code")}
                                require(batch.optString("batchId")==id&&codes.size==count&&codes.distinct().size==count&&codes.all(printedCode::matches))
                                check(HNNativeSession.isCurrent(t)&&R107ParityGuard.printOwnerKey(HNNativeSession.verifiedScope(t))==ownerKey)
                                check(journal.edit().remove("pending_id").commit()){"Lô đã xác nhận nhưng chưa dọn được nhật ký; tải lại lịch sử."}
                            }
                            if(!HNNativeSession.isCurrent(ticket))throw ApiClient.AuthException()
                            createdLot=PrintLot(id,count,0)
                            lastPdf=null
                            history()
                        }
                    }
                }) { Text(if (hasPending) "Tiếp tục tạo lô" else "Tạo lô QR") }
            }
            item {
                Card(Modifier.fillMaxWidth()){
                    Column(Modifier.padding(14.dp),verticalArrangement=Arrangement.spacedBy(6.dp)){
                        Text(templateName.ifBlank{"HouseNail mặc định"},fontWeight=FontWeight.SemiBold)
                        Text("${size.widthMm} × ${size.heightMm} mm · Tràn lề ${bleed} mm")
                        Text("Kích thước cắt thành phẩm · in 100%, lật cạnh dài",fontSize=12.sp)
                        TextButton(onClick=::openSizeSettings,enabled=!busy){Text("Khổ in và tràn lề")}
                        TextButton(onClick={openPreview()},enabled=!busy){Text("Xem trước mẫu và vị trí QR")}
                        TextButton(onClick={importer.launch(arrayOf("application/pdf"))},enabled=!busy){Text("Đổi mẫu PDF")}
                        if(templateName.isNotBlank())TextButton(enabled=!busy,onClick={
                            run{
                                withContext(Dispatchers.IO){
                                    val t=ownerTicket()
                                    val f=R107ProfessionalPrint.template(context)
                                    check(!f.exists()||f.delete())
                                    check(HNNativeSession.isCurrent(t))
                                }
                                check(HNNativeSession.isCurrent(ticket))
                                templateName="";preferences.edit().remove("print_template_name").apply();lastPdf=null
                            }
                        }){Text("Dùng HouseNail mặc định")}
                    }
                }
            }
            createdLot?.let{lot->item{
                Text("Lô vừa tạo · ${lot.count} thẻ",fontWeight=FontWeight.SemiBold)
                Button(enabled=!busy,onClick={exportLot(lot,true)},modifier=Modifier.fillMaxWidth()){Text("Xuất PDF cho xưởng")}
                Button(enabled=!busy,onClick={exportLot(lot)},modifier=Modifier.fillMaxWidth()){Text("Tạo PDF A4 hai mặt")}
            }}
        }
        if(workspace=="Lịch sử"){
            item {
                TextButton(enabled=!busy,onClick=::openSizeSettings){Text("Khổ in: ${size.widthMm} × ${size.heightMm} mm")}
                TextButton(enabled = !busy, onClick = { run { history() } }) { Text("Tải lại lịch sử lô") }
            }
            items(lots, key = { it.id }) { lot ->
                Text("${lot.count} thẻ · Đã giao ${lot.issued} · ${lot.id.take(8)}")
                Button(enabled = !busy, onClick = { exportLot(lot,true) }) { Text("Xuất PDF cho xưởng") }
                Button(enabled = !busy, onClick = { exportLot(lot) }) { Text("Xuất PDF A4") }
                TextButton(enabled = !busy, onClick = { removing = lot }) { Text("Xóa khỏi lịch sử") }
            }
            next?.let { cursor -> item { TextButton(enabled = !busy, onClick = { run { history(cursor) } }) { Text("Xem thêm") } } }
        }
        if(lastPdf!=null&&workspace!="Gắn thẻ")item{Text("In hai mặt · 100% · Lật cạnh dài")}
        if(workspace=="Gắn thẻ")item {
            Text("Gắn thẻ QR cho khách",fontWeight=FontWeight.SemiBold)
            Text("Xác minh trạng thái thẻ giấy trước khi chọn cách kích hoạt.")
            OutlinedTextField(code,{code=it},enabled=!busy,label={Text("QR thẻ giấy")},singleLine=true,modifier=Modifier.fillMaxWidth())
            Button(onClick={identify(code)?.takeIf(printedCode::matches)?.let(onInspect)},enabled=!busy&&identify(code)?.let(printedCode::matches)==true,modifier=Modifier.fillMaxWidth()){Text("Kiểm tra thẻ giấy")}
            Button(onClick=onScan,enabled=!busy,modifier=Modifier.fillMaxWidth()){Text("Quét QR thẻ giấy")}
            TextButton(onClick=onPhoto,enabled=!busy){Text("Chọn ảnh QR")}
        }
    }
    if(editingSize){
        val parsed=R107PrintGeometry.parse(widthText,heightText)
        val parsedBleed=R107PrintGeometry.parseBleed(bleedText)
        AlertDialog(onDismissRequest={editingSize=false},title={Text("Khổ in và tràn lề")},text={
            Column(verticalArrangement=Arrangement.spacedBy(8.dp)){
                Row(Modifier.horizontalScroll(rememberScrollState()),horizontalArrangement=Arrangement.spacedBy(6.dp)){
                    listOf("85" to "55","85,6" to "54","90" to "55").forEach{(w,h)->
                        FilterChip(selected=parsed==R107PrintGeometry.parse(w,h),onClick={widthText=w;heightText=h},label={Text("$w × $h")})
                    }
                }
                OutlinedTextField(widthText,{widthText=it.take(8)},singleLine=true,label={Text("Rộng (mm)")},
                    keyboardOptions=KeyboardOptions(keyboardType=KeyboardType.Decimal))
                OutlinedTextField(heightText,{heightText=it.take(8)},singleLine=true,label={Text("Cao (mm)")},
                    keyboardOptions=KeyboardOptions(keyboardType=KeyboardType.Decimal))
                OutlinedTextField(bleedText,{bleedText=it.take(8)},singleLine=true,label={Text("Tràn lề (mm)")},
                    keyboardOptions=KeyboardOptions(keyboardType=KeyboardType.Decimal))
                if(parsed==null||parsedBleed==null)Text("Nhập chiều rộng 45–100 mm, chiều cao 30–70 mm, tràn lề 0–5 mm.",color=MaterialTheme.colorScheme.error,fontSize=12.sp)
                Text("Mẫu PDF gồm 2 trang ngang, tối đa 24 MB. Chừa ô trắng bên phải mặt sau cho QR.",fontSize=12.sp)
            }
        },confirmButton={TextButton(enabled=parsed!=null&&parsedBleed!=null&&!busy,onClick={
            parsed?.let{v->
                size=v;bleed=checkNotNull(parsedBleed)
                preferences.edit().putString("print_width_mm",v.widthMm.toString()).putString("print_height_mm",v.heightMm.toString())
                    .putString("print_bleed_mm",bleed.toString()).apply()
                lastPdf=null
                editingSize=false
            }
        }){Text("Lưu")}},dismissButton={TextButton(onClick={editingSize=false}){Text("Hủy")}})
    }
    preview?.let { shown ->
        AlertDialog(onDismissRequest={if(!busy)closePreview()},title={Text(shown.name)},text={
            Column(Modifier.heightIn(max=420.dp).verticalScroll(rememberScrollState()),verticalArrangement=Arrangement.spacedBy(8.dp)){
                Text("${size.widthMm} × ${size.heightMm} mm · Tràn lề ${bleed} mm")
                if(shown.fullFront!=null&&shown.fullBack!=null){
                    Row(horizontalArrangement=Arrangement.spacedBy(8.dp)){
                        FilterChip(selected=!previewBleed,onClick={previewBleed=false},label={Text("Thành phẩm")})
                        FilterChip(selected=previewBleed,onClick={previewBleed=true},label={Text("Tràn lề")})
                    }
                }
                Text("Mặt trước",fontWeight=FontWeight.SemiBold)
                Image((if(previewBleed)shown.fullFront?:shown.front else shown.front).asImageBitmap(),"Mặt trước",Modifier.fillMaxWidth())
                Text("Mặt sau",fontWeight=FontWeight.SemiBold)
                Image((if(previewBleed)shown.fullBack?:shown.back else shown.back).asImageBitmap(),"Mặt sau",Modifier.fillMaxWidth())
                Text("QR minh họa, không phải thẻ khách. Kiểm tra vùng trắng và mép cắt trước khi lưu.",fontSize=12.sp)
            }
        },confirmButton={TextButton(enabled=!busy,onClick={
            val candidate=shown.candidate
            if(candidate==null)closePreview()else run{
                withContext(Dispatchers.IO){
                    val t=ownerTicket();R107ProfessionalPrint.save(context,candidate);check(HNNativeSession.isCurrent(t))
                }
                check(HNNativeSession.isCurrent(ticket))
                templateName=shown.name;preferences.edit().putString("print_template_name",shown.name).apply()
                lastPdf=null;closePreview()
            }
        }){Text(if(shown.candidate==null)"Đóng" else "Lưu mẫu PDF")}},
        dismissButton={if(shown.candidate!=null)TextButton(enabled=!busy,onClick={closePreview()}){Text("Hủy")}})
    }
    removing?.let { lot ->
        AlertDialog(onDismissRequest = { removing = null }, title = { Text("Xóa lô khỏi lịch sử in?") },
            text = { Text("QR đã cấp vẫn quét được.") },
            dismissButton = { TextButton(onClick = { removing = null }) { Text("Hủy") } },
            confirmButton = { TextButton(onClick = {
                removing = null
                run {
                    withContext(Dispatchers.IO) {
                        val t=ownerTicket();val receipt=api.callForSession(t,"adminPrintedArchive",JSONArray().put(lot.id))
                        require(receipt.opt("archived")==true&&HNNativeSession.isCurrent(t))
                        File(context.cacheDir,"printed/HouseNail-QR-"+lot.id+".pdf").delete()
                        File(context.cacheDir,"printed/"+lot.id).deleteRecursively()
                    }
                    if(lastPdf?.name=="HouseNail-QR-"+lot.id+".pdf")lastPdf=null
                    if(createdLot?.id==lot.id)createdLot=null
                    history()
                }
            }) { Text("Xóa khỏi lịch sử") } })
    }
}

private fun writePrintedCardsPdf(context: Context, id: String, codes: List<String>,size:R107PrintGeometry.Size): File {
    require(runCatching { UUID.fromString(id).toString().equals(id,true) }.getOrDefault(false) && codes.size in 1..2000 &&
        codes.toSet().size == codes.size && codes.all(printedCode::matches)) { "Lô QR không hợp lệ." }
    val dir = File(context.cacheDir, "printed").apply { mkdirs() }
    val target = File(dir, "HouseNail-QR-$id.pdf")
    val temporary = File.createTempFile("HouseNail-QR-", ".tmp", dir)
    val front = context.assets.open("hn-loyalty-print-front.jpg").use { BitmapFactory.decodeStream(it) }
        ?: error("Thiếu mẫu mặt trước.")
    val back = context.assets.open("hn-loyalty-print-back.jpg").use { BitmapFactory.decodeStream(it) }
        ?: error("Thiếu mẫu mặt sau.")
    val raster = Paint(Paint.FILTER_BITMAP_FLAG)
    val ink = Paint()
    try {
        val document = PdfDocument()
        try {
            var pageIndex = 1
            for (cards in codes.chunked(8)) {
                for (isBack in listOf(false, true)) {
                    val page = document.startPage(PdfDocument.PageInfo.Builder(595, 842, pageIndex++).create())
                    try {
                        for (slot in 0..7) {
                            val code = cards.getOrNull(R107PrintGeometry.cardIndex(slot,isBack)) ?: continue
                            val frame=R107PrintGeometry.a4Frame(size,slot)
                            drawPrintedCard(page.canvas,if(isBack)back else front,frame,if(isBack)code else null,raster,ink)
                        }
                    } finally {
                        document.finishPage(page)
                    }
                }
            }
            temporary.outputStream().use(document::writeTo)
        } finally { document.close() }
        java.nio.file.Files.move(temporary.toPath(), target.toPath(), java.nio.file.StandardCopyOption.REPLACE_EXISTING)
    } finally {
        temporary.delete()
        front.recycle()
        back.recycle()
    }
    return target
}

private fun drawPrintedCard(canvas: Canvas, art: Bitmap, frame:R107PrintGeometry.Frame,
                            code: String?, raster: Paint, ink: Paint) {
    val trim=RectF(frame.x.toFloat(),frame.y.toFloat(),frame.right.toFloat(),frame.bottom.toFloat())
    val checkpoint=canvas.save()
    try{
        canvas.clipRect(trim)
        val bleedX=trim.width()*3f/85f
        val bleedY=trim.height()*3f/55f
        canvas.drawBitmap(art,null,RectF(trim.left-bleedX,trim.top-bleedY,trim.right+bleedX,trim.bottom+bleedY),raster)
        if(code!=null){
            val matrix=Encoder.encode("https://housenail.sk/loyalty.html?card=$code",ErrorCorrectionLevel.M).matrix
            val qr=R107PrintGeometry.qrFrame(frame)
            val x=qr.x.toFloat();val y=qr.y.toFloat();val side=qr.width.toFloat()
            val module=side/(matrix.width+8)
            ink.color=Color.WHITE
            canvas.drawRect(trim.left+trim.width()*40.7f/85f,trim.top+trim.height()*7.7f/55f,
                trim.left+trim.width()*80f/85f,trim.top+trim.height()*47f/55f,ink)
            canvas.drawRect(x,y,x+side,y+side,ink)
            ink.color=Color.BLACK
            for(row in 0 until matrix.height)for(col in 0 until matrix.width){
                if(matrix.get(col,row).toInt()!=1)continue
                canvas.drawRect(x+(col+4)*module,y+(row+4)*module,x+(col+5)*module,y+(row+5)*module,ink)
            }
        }
    }finally{canvas.restoreToCount(checkpoint)}
}
