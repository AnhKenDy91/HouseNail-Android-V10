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
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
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
    initialCode: String?,
    identify: (String) -> String?,
    normalize: (String) -> String?,
    onSmartLink: (String?) -> Unit,
    onAssigned: (String) -> Unit,
    onLogin: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val preferences = remember { context.getSharedPreferences("printed_batches", Context.MODE_PRIVATE) }
    var quantity by rememberSaveable { mutableStateOf(preferences.getInt("pending_count", 100).toString()) }
    var code by rememberSaveable(initialCode) { mutableStateOf(initialCode.orEmpty()) }
    var phone by rememberSaveable { mutableStateOf("") }
    var name by rememberSaveable { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var status by remember { mutableStateOf("") }
    var lots by remember { mutableStateOf<List<PrintLot>>(emptyList()) }
    var next by remember { mutableStateOf<String?>(null) }
    var removing by remember { mutableStateOf<PrintLot?>(null) }
    var lastPdf by remember { mutableStateOf<File?>(null) }
    var pendingAssignment by remember(initialCode) { mutableStateOf<JSONObject?>(null) }

    suspend fun history(cursor: String? = null) {
        val response = withContext(Dispatchers.IO) { api.call("adminPrintedList", JSONArray().put(cursor ?: JSONObject.NULL)) }
        val rows = response.getJSONArray("items")
        val loaded = List(rows.length()) { i ->
            val item = rows.getJSONObject(i)
            PrintLot(item.getString("batchId"), item.getInt("count"), item.getInt("issued"))
        }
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

    LaunchedEffect(initialCode) { if (initialCode == null) run { history() } }
    LazyColumn(contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        item { Text("Thẻ QR in sẵn") }
        if (status.isNotBlank()) item { Text(status) }
        if (initialCode == null) {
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
                        withContext(Dispatchers.IO) { api.call("adminPrintedCreate", JSONArray().put(id).put(count)) }
                        preferences.edit().remove("pending_id").apply()
                        history()
                    }
                }) { Text(if (preferences.contains("pending_id")) "Tiếp tục tạo lô" else "Tạo lô QR") }
            }
            item { TextButton(enabled = !busy, onClick = { run { history() } }) { Text("Tải lại lịch sử lô") } }
            items(lots, key = { it.id }) { lot ->
                Text("${lot.count} thẻ · Đã giao ${lot.issued} · ${lot.id.take(8)}")
                Button(enabled = !busy, onClick = { run {
                    val pdf = withContext(Dispatchers.IO) {
                        val batch = api.call("adminPrintedOpen", JSONArray().put(lot.id))
                        val rows = batch.getJSONArray("cards")
                        writePrintedCardsPdf(context, lot.id, List(rows.length()) { rows.getJSONObject(it).getString("code") })
                    }
                    lastPdf = pdf
                    share(pdf)
                } }) { Text("Xuất PDF A4") }
                TextButton(enabled = !busy, onClick = { removing = lot }) { Text("Xóa khỏi lịch sử") }
            }
            next?.let { cursor -> item { TextButton(enabled = !busy, onClick = { run { history(cursor) } }) { Text("Xem thêm") } } }
            if (lastPdf != null) item { Text("In hai mặt · 100% · Lật cạnh dài") }
        }
        item {
            Text("Gắn thẻ QR cho khách")
            Button(enabled = !busy, onClick = {
                onSmartLink(identify(code)?.takeIf(printedCode::matches))
            }, modifier = Modifier.fillMaxWidth()) { Text("Ghép thẻ bằng QR từ app khách") }
            Text("Khách chưa có app? Gắn bằng số điện thoại bên dưới.")
        }
        item {
            OutlinedTextField(code, { code = it }, label = { Text("Mã QR hoặc đường dẫn") },
                enabled = !busy && initialCode == null, singleLine = true, modifier = Modifier.fillMaxWidth())
        }
        item {
            OutlinedTextField(phone, { phone = it }, label = { Text("Số điện thoại") },
                enabled = !busy, singleLine = true, modifier = Modifier.fillMaxWidth())
        }
        item {
            OutlinedTextField(name, { name = it }, label = { Text("Họ tên nếu là khách mới") },
                enabled = !busy, singleLine = true, modifier = Modifier.fillMaxWidth())
        }
        item {
            Button(enabled = !busy, onClick = {
                val id = identify(code)?.takeIf(printedCode::matches)
                val number = normalize(phone)
                if (id == null || number == null) status = "Nhập QR thẻ in và số điện thoại hợp lệ."
                else pendingAssignment = JSONObject().put("code", id).put("phone", number).put("name", name.trim())
            }) { Text("Gắn thẻ QR") }
        }
    }
    pendingAssignment?.let { args ->
        AlertDialog(onDismissRequest = { pendingAssignment = null },
            title = { Text("Xác nhận gắn thẻ cho khách") },
            text = { Text("Kiểm tra đúng số điện thoại ${args.optString("phone")} và thông tin khách trước khi gắn. Điểm hiện có được xử lý theo quy định máy chủ.") },
            dismissButton = { TextButton(onClick = { pendingAssignment = null }) { Text("Hủy") } },
            confirmButton = { TextButton(enabled = !busy, onClick = {
                pendingAssignment = null
                run {
                    val result = withContext(Dispatchers.IO) { api.call("adminPrintedBind", JSONArray().put(args)) }
                    val cardId = result.getString("cardId")
                    require(cardId.isNotBlank()) { "Chưa xác nhận được liên kết. Kiểm tra thẻ trước khi thử lại." }
                    onAssigned(cardId)
                }
            }) { Text("Xác nhận gắn") } })
    }
    removing?.let { lot ->
        AlertDialog(onDismissRequest = { removing = null }, title = { Text("Xóa lô khỏi lịch sử in?") },
            text = { Text("QR đã cấp vẫn quét được.") },
            dismissButton = { TextButton(onClick = { removing = null }) { Text("Hủy") } },
            confirmButton = { TextButton(onClick = {
                removing = null
                run {
                    withContext(Dispatchers.IO) { api.call("adminPrintedArchive", JSONArray().put(lot.id)) }
                    lots = lots.filterNot { it.id == lot.id }
                }
            }) { Text("Xóa khỏi lịch sử") } })
    }
}

private fun writePrintedCardsPdf(context: Context, id: String, codes: List<String>): File {
    require(runCatching { UUID.fromString(id) }.isSuccess && codes.size in 1..2000 &&
        codes.toSet().size == codes.size && codes.all(printedCode::matches)) { "Lô QR không hợp lệ." }
    val dir = File(context.cacheDir, "printed").apply { mkdirs() }
    val target = File(dir, "HouseNail-QR-$id.pdf")
    val temporary = File.createTempFile("HouseNail-QR-", ".tmp", dir)
    val front = context.assets.open("hn-loyalty-print-front.jpg").use { BitmapFactory.decodeStream(it) }
        ?: error("Thiếu mẫu mặt trước.")
    val back = context.assets.open("hn-loyalty-print-back.jpg").use { BitmapFactory.decodeStream(it) }
        ?: error("Thiếu mẫu mặt sau.")
    val pt = 72f / 25.4f
    val width = 85 * pt
    val height = 55 * pt
    val gap = 2 * pt
    val bleed = 3 * pt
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
                            val code = cards.getOrNull(if (isBack) slot xor 1 else slot) ?: continue
                            val x = (595f - 2 * width - gap) / 2 + (slot % 2) * (width + gap)
                            val y = 8 * pt + (slot / 2) * (height + gap)
                            drawPrintedCard(page.canvas, if (isBack) back else front, RectF(x, y, x + width, y + height),
                                bleed, pt, if (isBack) code else null, raster, ink)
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
    }
    return target
}

private fun drawPrintedCard(canvas: Canvas, art: Bitmap, trim: RectF, bleed: Float, pt: Float,
                            code: String?, raster: Paint, ink: Paint) {
    val checkpoint = canvas.save()
    canvas.clipRect(trim)
    canvas.drawBitmap(art, null, RectF(trim.left - bleed, trim.top - bleed, trim.right + bleed, trim.bottom + bleed), raster)
    if (code != null) {
        val matrix = Encoder.encode("https://housenail.sk/loyalty.html?card=$code", ErrorCorrectionLevel.M).matrix
        val x = trim.left + 40.7f * pt
        val y = trim.top + 7.7f * pt
        val size = 39.3f * pt
        val module = size / (matrix.width + 8)
        ink.color = Color.WHITE
        canvas.drawRect(x, y, x + size, y + size, ink)
        ink.color = Color.BLACK
        for (row in 0 until matrix.height) for (col in 0 until matrix.width) {
            if (matrix.get(col, row).toInt() != 1) continue
            canvas.drawRect(x + (col + 4) * module, y + (row + 4) * module,
                x + (col + 5) * module, y + (row + 5) * module, ink)
        }
    }
    canvas.restoreToCount(checkpoint)
}
