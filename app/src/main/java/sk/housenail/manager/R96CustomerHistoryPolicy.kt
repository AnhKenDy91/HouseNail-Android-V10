package sk.housenail.manager

import java.time.LocalDate

/** Display history is bounded and never carries edit authority. */
internal object R96CustomerHistoryPolicy {
    const val maxPages=20
    const val maxRows=1000
    fun key(phone:String?):String?=R93ParityPolicy.phoneKey(phone)
    fun validPage(expected:Int,actual:Int,expectedPhone:String,actualPhone:String?,hasMore:Boolean?):Boolean =
        expected in 1..maxPages && expected==actual && key(expectedPhone)!=null &&
            key(expectedPhone)==key(actualPhone) && hasMore!=null
    fun validRows(ids:List<String>,dates:List<String>):Boolean =
        ids.size==dates.size && ids.size<=maxRows && ids.none{it.isBlank()||it=="null"} &&
            ids.toSet().size==ids.size && dates.all{runCatching{LocalDate.parse(it).toString()==it}.getOrDefault(false)}
    fun slot(phone:String):String?=key(phone)?.let{"history:"+it}
}
