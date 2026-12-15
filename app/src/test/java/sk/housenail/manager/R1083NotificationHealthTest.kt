package sk.housenail.manager

import org.junit.Assert.*
import org.junit.Test

class R1083NotificationHealthTest {
    private val validPerformance=mapOf("indexCount" to 11,"indexExpected" to 11)
    private val validMetrics=mapOf("windowMinutes" to 15,"requests" to 42,
        "serverErrors" to 0,"slowRequests" to 1,"overflow" to 0)
    private val validQueue=mapOf("pending" to 3,"due" to 0,"failed" to 1,"uncertain" to 0)
    private val validReceipts=mapOf("staleSending" to 0,"uncertainReceipts" to 2,"failedReceipts" to 3)

    private fun validate(
        performance:Map<String,Any?> = validPerformance,
        metrics:Map<String,Any?> = validMetrics,
        cache:Map<String,Any?> = emptyMap(),
        queue:Map<String,Any?>? = validQueue,
        receipts:Map<String,Any?>? = validReceipts
    ){
        R93HealthPolicy.validateHealthCounters(performance::get,metrics::get,cache::get,
            queue?.let{it::get},receipts?.let{it::get})
    }

    @Test fun legacyMissingOptionalObjectsRemainUnknown(){
        validate(queue=null,receipts=null)
        validate(cache=mapOf("entries" to null,"unexpired" to null),
            receipts=validReceipts+("expiredLeases" to null))
    }

    @Test fun presentReceiptObjectRequiresIndependentCounts(){
        validate()
        for(key in validReceipts.keys){
            assertThrows(RuntimeException::class.java){validate(receipts=validReceipts-key)}
            assertThrows(RuntimeException::class.java){validate(receipts=validReceipts+(key to null))}
            assertThrows(RuntimeException::class.java){validate(receipts=validReceipts+(key to "0"))}
            assertThrows(RuntimeException::class.java){validate(receipts=validReceipts+(key to -1))}
            assertThrows(RuntimeException::class.java){validate(receipts=validReceipts+(key to 1.5))}
        }
    }

    @Test fun hiddenMetricsCannotBypassHealthValidation(){
        assertThrows(RuntimeException::class.java){validate(metrics=validMetrics-"overflow")}
        assertThrows(RuntimeException::class.java){validate(metrics=validMetrics+("overflow" to -1))}
        assertThrows(RuntimeException::class.java){validate(metrics=validMetrics+("p50UpperMs" to -1))}
        assertThrows(RuntimeException::class.java){validate(cache=mapOf("entries" to -1))}
        assertThrows(RuntimeException::class.java){validate(queue=validQueue+("oldestDueAgeSeconds" to -1))}
        assertThrows(RuntimeException::class.java){validate(receipts=validReceipts+("expiredLeases" to -1))}
        validate(metrics=validMetrics+("p50UpperMs" to 100),cache=mapOf("entries" to 0),
            queue=validQueue+("oldestDueAgeSeconds" to 0),receipts=validReceipts+("expiredLeases" to 0))
    }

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
