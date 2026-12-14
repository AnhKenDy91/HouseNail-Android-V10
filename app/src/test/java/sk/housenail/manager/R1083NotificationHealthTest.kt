package sk.housenail.manager

import org.junit.Assert.*
import org.junit.Test

class R1083NotificationHealthTest {
    @Test fun missingLegacyProviderIsUnknown(){
        assertEquals("Chưa xác minh", R93HealthPolicy.configurationText(null))
        assertEquals("Chưa xác minh", R93HealthPolicy.configurationText("unknown"))
        assertEquals("Chưa xác minh", R93HealthPolicy.configurationText("delivered"))
    }
    @Test fun explicitConfigurationIsNotDelivery(){
        assertEquals("Đã cấu hình", R93HealthPolicy.configurationText("configured"))
        assertEquals("Chưa cấu hình", R93HealthPolicy.configurationText("not-configured"))
    }
}
