package sk.housenail.manager

import org.json.JSONArray
import org.json.JSONObject

/**
 * Bounded, read-only projection of an already verified report.
 * Keep the existing account-scoped encryption and grant; no contact number,
 * booking identifier, QR credential, internal note or mutation proof.
 */
internal object R107OfflineReport {
    private const val MAX_VISIBLE_ROWS=120
    fun snapshot(range:R93ParityPolicy.Range,rows:List<JSONObject>):JSONObject {
        require(rows.all{range.contains(it.getString("date"))&&it.opt("localSnapshotOnly")!=true})
        val categories=rows.map{R93ReportReader.category(it)}
        fun count(filter:String)=categories.count{R96StaffReportPolicy.matches(it,filter)}
        val visible=JSONArray()
        rows.take(MAX_VISIBLE_ROWS).forEachIndexed{index,row->
            visible.put(JSONObject().put("date",row.getString("date"))
                .put("time",row.optString("time")).put("endTime",row.optString("endTime"))
                .put("name",row.optString("name").take(160))
                .put("service",row.optString("service").take(160))
                .put("category",categories[index]).put("localSnapshotOnly",true))
        }
        return JSONObject().put("from",range.from.toString()).put("to",range.to.toString())
            .put("bookings",rows.size).put("completed",count("Hoàn thành"))
            .put("remaining",count("Còn lại")).put("attended",count("Đã đến (tổng)"))
            .put("pending",count("Đang chờ")).put("cancelled",count("Đã hủy"))
            .put("noShows",count("Không đến")).put("review",count("Cần kiểm tra"))
            .put("rows",visible).put("savedRows",visible.length())
    }
}
