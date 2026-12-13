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
    private const val MAX_STAFF_ROWS=100
    fun ownerSnapshot(range:R93ParityPolicy.Range,rows:List<JSONObject>,visits:List<JSONObject>,report:JSONObject):JSONObject {
        val result=snapshot(range,rows).put("visits",visits.size)
            .put("bookingVisits",visits.count{it.optString("source")=="booking"})
            .put("direct",visits.count{it.optString("source")!="booking"})
        val visitRows=JSONArray()
        visits.sortedWith(compareBy<JSONObject>{it.optString("date")}.thenBy{it.optString("time")})
            .take(MAX_VISIBLE_ROWS).forEach{v->
                val row=JSONObject().put("name",v.optString("name").take(160))
                    .put("date",v.optString("date")).put("time",v.optString("time").take(20))
                    .put("service",v.optString("service").take(160))
                    .put("sourceLabel",when(v.optString("source")){
                        "booking"->"Qua đặt lịch"
                        "recovered"->"Đến trực tiếp · lượt cũ đã đối chiếu"
                        else->"Đến trực tiếp"
                    })
                R107OfflineMember.nonnegative(v,"points")?.let{row.put("points",it)}
                visitRows.put(row)
            }
        result.put("visitRows",visitRows)
        report.optJSONObject("accounting")?.let{a->
            val safe=JSONObject()
            listOf("bookedPeople","confirmedActualPeople","unknownActualAppointments").forEach{k->
                R107OfflineMember.nonnegative(a,k)?.let{safe.put(k,it)}
            }
            result.put("accountingDisplay",safe)
        }
        report.optJSONObject("staffAssignments")?.let{a->
            val safe=JSONObject()
            listOf("uniqueAssigned","unassigned","shared").forEach{k->R107OfflineMember.nonnegative(a,k)?.let{safe.put(k,it)}}
            val staff=a.getJSONArray("rows");val shown=JSONArray()
            for(i in 0 until minOf(staff.length(),MAX_STAFF_ROWS)){
                val s=staff.getJSONObject(i)
                val entry=JSONObject().put("name",s.optString("name").take(160))
                (s.opt("disabled") as? Boolean)?.let{entry.put("disabled",it)}
                listOf("assigned","completed","remaining","noShow","cancelled","review").forEach{k->
                    R107OfflineMember.nonnegative(s,k)?.let{entry.put(k,it)}
                }
                shown.put(entry)
            }
            safe.put("rows",shown).put("totalStaff",staff.length())
            result.put("assignmentDisplay",safe)
        }
        return result
    }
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
