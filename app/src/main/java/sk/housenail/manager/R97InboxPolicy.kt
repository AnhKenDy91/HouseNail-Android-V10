package sk.housenail.manager

import java.time.LocalDate

/** R97 shared-inbox validation. Read cursors are bound to an account scope. */
internal object R97InboxPolicy {
    val uuid=Regex("[0-9a-f]{8}(?:-[0-9a-f]{4}){3}-[0-9a-f]{12}")
    val events=setOf("new","move","cancel","update","member_card_created")
    val sources=setOf("customer_ios","customer_android","customer_web","manager_app","manager_web","unknown")
    data class Route(val id:Long,val event:String,val bookingId:String?,val date:String?,val memberId:String?,val createdAt:Long,val read:Boolean,val source:String?)
    fun validRoute(r:Route):Boolean {
        if(r.id<=0||r.event !in events||r.createdAt !in 1..253402300799L||(r.source!=null&&r.source !in sources))return false
        return if(r.event=="member_card_created")r.memberId?.matches(uuid)==true&&r.bookingId==null&&r.date==null
        else r.memberId==null&&!r.bookingId.isNullOrBlank()&&r.bookingId.length<=120&&
            runCatching{LocalDate.parse(r.date).toString()==r.date}.getOrDefault(false)
    }
    fun validPage(scope:String,cursor:Long,unread:Long,items:List<Route>,hasMore:Boolean,next:Long?,before:Long?):Boolean {
        if(!scope.matches(uuid)||cursor<0||unread<0||unread<items.count{!it.read}||items.size>50||
            !items.all{validRoute(it)&&it.id<=cursor&&(before==null||it.id<before)}||
            !items.zipWithNext().all{(a,b)->a.id>b.id})return false
        return if(hasMore)items.size==50&&next==items.last().id else next==null
    }
    fun bookingRanges(day:LocalDate):List<Pair<LocalDate,LocalDate>> =
        listOf(day to day,day.minusDays(30) to day.minusDays(1),day.plusDays(1) to day.plusDays(31),
            day.plusDays(32) to day.plusDays(60))
}
