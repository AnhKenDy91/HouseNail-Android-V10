package sk.housenail.manager

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.json.JSONObject
import java.time.Instant
import java.time.format.DateTimeFormatter

internal object R93UndoReader {
    private fun JSONObject.number(k:String):Int{
        val value=get(k) as? Number?:error("Phản hồi không hợp lệ.")
        return value.toInt().also{require(it.toDouble()==value.toDouble())}
    }
    fun balance(j:JSONObject)=R93LoyaltyUndoPolicy.Balance(j.getString("cardId"),j.getString("createdAt"),j.number("totalVisits"),
        j.number("cycleVisits"),j.number("rewardsRedeemed"),j.optString("lockStatus")=="locked"||j.opt("locked")==true)
    fun preview(j:JSONObject)=R93LoyaltyUndoPolicy.Preview(j.getString("token"),j.getString("at"),j.getString("source"),j.number("maxCount"),
        j.number("totalVisits"),j.number("cycleVisits"),j.number("rewardsRedeemed"),if(j.isNull("rewardCorrection"))false else j.get("rewardCorrection") as Boolean)
    fun receipt(j:JSONObject)=R93LoyaltyUndoPolicy.Receipt(j.getString("cardId"),j.getString("createdAt"),j.number("totalVisits"),j.number("cycleVisits"),j.number("rewardsRedeemed"),j.number("removed"))
}
private val undoStamp=DateTimeFormatter.ofPattern("dd/MM/yyyy · HH:mm").withZone(R93ParityPolicy.salonZone)
@Composable
internal fun R93UndoDialog(p:MainActivity.Palette,b:R93LoyaltyUndoPolicy.Balance,preview:R93LoyaltyUndoPolicy.Preview,
    name:String,staff:Boolean,onClose:()->Unit,onConfirm:(Int,String,Boolean)->Unit){
    var amount by remember(preview){mutableIntStateOf(1)}
    var reason by remember(preview){mutableStateOf("Tích nhầm lượt")}
    var noDiscount by remember(preview){mutableStateOf(false)}
    var confirming by remember(preview){mutableStateOf(false)}
    val valid=R93LoyaltyUndoPolicy.canUndo(b,preview,staff,amount,reason,noDiscount)
    AlertDialog(onDismissRequest=onClose,title={Text(if(preview.correction)"Sửa lượt thứ 6 ghi nhầm" else "Hoàn tác lượt tích điểm")},
        text={Column(Modifier.heightIn(max=450.dp).verticalScroll(rememberScrollState()),verticalArrangement=Arrangement.spacedBy(9.dp)){
            Text(name.ifBlank{"Khách hàng"})
            Text("Lượt gần nhất: "+runCatching{undoStamp.format(Instant.parse(preview.at))}.getOrDefault("Chưa xác định thời gian"),color=p.secondary,fontSize=12.sp)
            Text(if(preview.source=="booking")"Nguồn: Lịch hẹn" else "Nguồn: Tích điểm tại tiệm",color=p.secondary,fontSize=12.sp)
            if(!preview.correction)Row(verticalAlignment=Alignment.CenterVertically){
                Text("Số lượt: $amount",Modifier.weight(1f))
                IconButton(onClick={amount--},enabled=amount>1&&!confirming){Icon(Icons.Default.RemoveCircleOutline,"Giảm số lượt")}
                IconButton(onClick={amount++},enabled=amount<preview.maxCount&&!confirming){Icon(Icons.Default.AddCircleOutline,"Tăng số lượt")}
            }
            Text("Tổng lượt: ${b.total} → ${b.total-amount}",color=p.ink)
            Text("Chu kỳ: ${b.cycle}/6 → ${if(preview.correction)5 else b.cycle-amount}/6",color=p.ink)
            Text("Ưu đãi đã dùng: ${b.rewards} → ${b.rewards-(if(preview.correction)1 else 0)}",color=p.ink)
            OutlinedTextField(reason,{if(it.length<=500)reason=it},enabled=!confirming,label={Text("Lý do (bắt buộc)")},modifier=Modifier.fillMaxWidth(),maxLines=3)
            if(preview.correction){
                Row(verticalAlignment=Alignment.CenterVertically){
                    Checkbox(checked=noDiscount,onCheckedChange={noDiscount=it},enabled=!confirming)
                    Text("Tôi xác nhận chưa thực sự giảm 10 € cho khách",fontSize=13.sp)
                }
                Text("Nếu đã giảm tiền cho khách, không dùng thao tác này.",color=MaterialTheme.colorScheme.error,fontSize=12.sp)
            }else Text("Giữ nguyên ưu đãi đã dùng và trạng thái lịch hẹn.",color=p.secondary,fontSize=12.sp)
            if(confirming)Text("Xác nhận hoàn tác $amount lượt? Thao tác được lưu vào lịch sử.",color=MaterialTheme.colorScheme.error)
        }},
        dismissButton={TextButton(onClick={if(confirming)confirming=false else onClose()}){Text(if(confirming)"Quay lại" else "Hủy")}},
        confirmButton={TextButton(onClick={if(confirming){if(valid)onConfirm(amount,reason.trim(),noDiscount)}else confirming=true},enabled=valid){
            Text(if(confirming)"Hoàn tác" else "Xác nhận",color=if(valid)MaterialTheme.colorScheme.error else p.secondary)}})
}
