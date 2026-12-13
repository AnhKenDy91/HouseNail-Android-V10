package sk.housenail.manager

import org.junit.Assert.assertEquals
import org.junit.Test

class R106HealthPolicyTest {
    @Test fun configurationIsNotDeliveryProof() {
        assertEquals("Đã cấu hình", R93HealthPolicy.configurationText("configured"))
        assertEquals("Chưa cấu hình", R93HealthPolicy.configurationText("not-configured"))
        assertEquals("Chưa xác minh", R93HealthPolicy.configurationText("healthy"))
        assertEquals("Chưa xác minh", R93HealthPolicy.configurationText(null))
    }
    @Test fun databaseOnlyReportsConfirmedRead() {
        assertEquals("Đã đọc dữ liệu", R93HealthPolicy.databaseText("read-confirmed"))
        assertEquals("Chưa xác minh", R93HealthPolicy.databaseText("configured"))
        assertEquals("Chưa xác minh", R93HealthPolicy.databaseText(null))
    }
}
