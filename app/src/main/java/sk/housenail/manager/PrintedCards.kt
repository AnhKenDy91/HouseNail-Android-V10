package sk.housenail.manager

import android.content.Context
import android.content.Intent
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
    var quantity by rememberSaveable { mutableStateOf(preferences.getInt("pending_count", 100).toString()) }
    var code by remember { mutableStateOf("") }
    val ticket=remember{runCatching{HNNativeSession.current()}.getOrNull()}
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
    var editingSize by remember { mutableStateOf(false) }
    var widthText by remember { mutableStateOf("") }
    var heightText by remember { mutableStateOf("") }
    fun openSizeSettings() {
        widthText=size.widthMm.toString()
        heightText=size.heightMm.toString()
        editingSize=true
    }
    fun ownerTicket():HNNativeSession.Ticket{
        val t=ticket?:throw ApiClient.AuthException()
        check(HNNativeSession.isCurrent(t)&&api.verifiedSessionScope().startsWith("owner\n")&&HNNativeSession.isCurrent(t))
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

    fun share(pdf: File) {
        val uri = FileProvider.getUriForFile(context, context.packageName + ".printed", pdf)
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = "application/pdf"
            putExtra(Intent.EXTRA_STREAM, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        context.startActivity(Intent.createChooser(intent, "Lưu hoặc chia sẻ PDF A4"))
    }

    fun exportLot(lot:PrintLot) {
        val chosenSize=size
        run {
            val pdf=withContext(Dispatchers.IO){
                val t=ownerTicket()
                val batch=api.callForSession(t,"adminPrintedOpen",JSONArray().put(lot.id))
                val rows=batch.getJSONArray("cards")
                require(batch.optString("batchId")==lot.id&&rows.length()==lot.count&&HNNativeSession.isCurrent(t))
                writePrintedCardsPdf(context,lot.id,List(rows.length()){rows.getJSONObject(it).getString("code")},chosenSize)
            }
            check(HNNativeSession.isCurrent(ticket))
            lastPdf=pdf
            share(pdf)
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
            item {
                OutlinedTextField(quantity, { quantity = it.filter(Char::isDigit).take(4) },
                    label = { Text("Số thẻ (1–2.000)") }, enabled = !busy && !preferences.contains("pending_id"),
                    singleLine = true, modifier = Modifier.fillMaxWidth())
            }
            item {
                Button(enabled = !busy, onClick = {
                    val saved = preferences.getString("pending_id", null)
                    val count = if (saved != null) preferences.getInt("pending_count", 100) else quantity.toIntOrNull()
                    if (count == null || count !in 1..2000) {
                        status = "Nhập số lượng từ 1 đến 2.000."
                    } else run {
                        val id = saved ?: UUID.randomUUID().toString()
                        check(preferences.edit().putString("pending_id", id).putInt("pending_count", count).commit()) {
                            "Không lưu được mã lô để thử lại."
                        }
                        withContext(Dispatchers.IO) {
                            val t=ownerTicket();val batch=api.callForSession(t,"adminPrintedCreate",JSONArray().put(id).put(count))
                            val rows=batch.getJSONArray("cards");val codes=List(rows.length()){rows.getJSONObject(it).getString("code")}
                            require(batch.optString("batchId")==id&&codes.size==count&&codes.distinct().size==count&&codes.all(printedCode::matches))
                            check(HNNativeSession.isCurrent(t))
                        }
                        preferences.edit().remove("pending_id").apply()
                        createdLot=PrintLot(id,count,0)
                        lastPdf=null
                        history()
                    }
                }) { Text(if (preferences.contains("pending_id")) "Tiếp tục tạo lô" else "Tạo lô QR") }
            }
            item {
                Card(Modifier.fillMaxWidth()){
                    Column(Modifier.padding(14.dp),verticalArrangement=Arrangement.spacedBy(6.dp)){
                        Text("HouseNail mặc định",fontWeight=FontWeight.SemiBold)
                        Text("${size.widthMm} × ${size.heightMm} mm · A4 hai mặt")
                        Text("Kích thước cắt thành phẩm · in 100%, lật cạnh dài",fontSize=12.sp)
                        TextButton(onClick=::openSizeSettings,enabled=!busy){Text("Khổ in A4")}
                    }
                }
            }
            createdLot?.let{lot->item{
                Text("Lô vừa tạo · ${lot.count} thẻ",fontWeight=FontWeight.SemiBold)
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
        AlertDialog(onDismissRequest={editingSize=false},title={Text("Khổ in A4")},text={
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
                if(parsed==null)Text("Nhập chiều rộng 45–100 mm và chiều cao 30–70 mm.",color=MaterialTheme.colorScheme.error,fontSize=12.sp)
                Text("A4 dùng mẫu HouseNail mặc định, cắt theo kích thước đã chọn. Chưa hỗ trợ mẫu PDF riêng hoặc xuất tràn lề cho nhà in.",fontSize=12.sp)
            }
        },confirmButton={TextButton(enabled=parsed!=null&&!busy,onClick={
            parsed?.let{v->
                size=v
                preferences.edit().putString("print_width_mm",v.widthMm.toString()).putString("print_height_mm",v.heightMm.toString()).apply()
                lastPdf=null
                editingSize=false
            }
        }){Text("Lưu")}},dismissButton={TextButton(onClick={editingSize=false}){Text("Hủy")}})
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
