package sk.housenail.manager

import org.junit.Assert.assertEquals
import org.junit.Test

class R107MaintenanceTest {
    @Test fun maintenanceLabelsRequireValidEvidence() {
        val date = "2026-12-13T12:00:00.000Z"
        assertEquals("Có lần chạy gần đây", R93HealthPolicy.maintenanceText("recent",date))
        assertEquals("Cần kiểm tra lịch chạy", R93HealthPolicy.maintenanceText("stale",date))
        assertEquals("Chưa xác minh", R93HealthPolicy.maintenanceText("recent",null))
        assertEquals("Chưa xác minh", R93HealthPolicy.maintenanceText("recent","bad"))
        assertEquals("Chưa xác minh", R93HealthPolicy.maintenanceText("healthy",date))
    }
}
