package sk.housenail.manager

import java.time.LocalDate
import java.time.format.DateTimeFormatter

/** Shared staff-report presentation rules from iOS V130 / R96. */
internal object R96StaffReportPolicy {
    val filters = listOf("Còn lại","Hoàn thành","Tất cả","Đang chờ","Chờ làm","Đã đến (tổng)","Đang làm","Không đến","Đã hủy","Cần kiểm tra")
    val summaryFilters=listOf("Còn lại","Hoàn thành","Đã đến (tổng)","Tất cả","Không đến","Đã hủy")
    fun summaryTitle(filter:String)=when(filter){"Còn lại"->"Còn phải phục vụ";"Tất cả"->"Tổng lịch";else->filter}
    data class Progress(val completed:Int,val active:Int,val remaining:Int){
        val fraction:Double? get()=if(active==0)null else completed.toDouble()/active
    }
    fun progress(categories:List<String>?):Progress?=categories?.let{rows->
        Progress(rows.count{matches(it,"Hoàn thành")},rows.count{!matches(it,"Đã hủy")},rows.count{matches(it,"Còn lại")})
    }
    fun shift(period:String,range:R93ParityPolicy.Range,step:Int):LocalDate=R93ParityPolicy.shift(period,range.from,step.toLong())
    fun dateLabel(range:R93ParityPolicy.Range):String {
        val format=DateTimeFormatter.ofPattern("dd/MM/yyyy")
        val from=range.from.format(format)
        return if(range.from==range.to)from else from+" – "+range.to.format(format)
    }
    fun matches(category:String, filter:String):Boolean = when(filter) {
        "Còn lại" -> category in setOf("Đang chờ","Đã đến","Đang làm")
        "Tất cả" -> true
        "Chờ làm" -> category=="Đã đến"
        "Đã đến (tổng)" -> category in setOf("Đã đến","Đang làm","Hoàn thành")
        else -> category==filter
    }
    data class Bucket(val range:R93ParityPolicy.Range,val label:String,val status:String?=null) {
        fun matches(date:String,category:String):Boolean =
            range.contains(date) && (status==null || R96StaffReportPolicy.matches(category,status))
    }
    fun buckets(period:String,range:R93ParityPolicy.Range):List<Bucket> {
        require(period in listOf("Ngày","Tuần","Tháng"))
        if(period=="Ngày") return listOf("Hoàn thành","Còn lại","Không đến","Đã hủy","Cần kiểm tra").map { Bucket(range,it,it) }
        val step=if(period=="Tuần") 1L else 7L
        val result=mutableListOf<Bucket>()
        var start=range.from
        while(start<=range.to) {
            val end=minOf(start.plusDays(step-1),range.to)
            val label=if(period=="Tuần") start.format(DateTimeFormatter.ofPattern("dd/MM"))
                else "${start.dayOfMonth}–${end.dayOfMonth}"
            result.add(Bucket(R93ParityPolicy.Range(start,end),label))
            start=end.plusDays(1)
        }
        return result
    }
    fun current(online:Boolean, checkedEpoch:Long,currentEpoch:Long,checkedAt:Long,now:Long,hasError:Boolean):Boolean =
        online && !hasError && checkedEpoch==currentEpoch && checkedAt>=0 && now>=checkedAt && now-checkedAt<=90_000L
}
