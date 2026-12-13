package sk.housenail.manager

/** Compare only two actual observations of the same stable booking.
 * A missing row is not cancellation; an ordinary version bump is not a move. */
internal object R93BookingNoticeDiff {
    data class Row(val id:String,val version:Long,val date:String,val time:String,val end:String,val status:String)
    data class Change(val id:String,val event:String,val version:Long)
    fun diff(prior:List<Row>,current:List<Row>):List<Change>{
        if(prior.map{it.id}.distinct().size!=prior.size||current.map{it.id}.distinct().size!=current.size)return emptyList()
        val known=prior.associateBy{it.id}
        return current.mapNotNull{row->
            val old=known[row.id]?:return@mapNotNull null
            if(row.version<=old.version||old.version<0||old.status in setOf("cancelled","canceled"))return@mapNotNull null
            val event=when{
                row.status in setOf("cancelled","canceled")->"cancel"
                row.status=="active"&&(row.date!=old.date||row.time!=old.time||row.end!=old.end)->"move"
                else->return@mapNotNull null
            }
            Change(row.id,event,row.version)
        }
    }
}
