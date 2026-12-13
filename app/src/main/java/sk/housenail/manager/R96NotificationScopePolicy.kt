package sk.housenail.manager

import java.security.MessageDigest
import java.util.Locale

/** Role and account are both required. Legacy unscoped registrations are never trusted. */
internal object R96NotificationScopePolicy {
    fun digest(scope:String):String? {
        val parts=scope.split('\n',limit=2)
        if(parts.size!=2||parts[0] !in setOf("owner","staff")||parts[1].isBlank())return null
        return MessageDigest.getInstance("SHA-256").digest(("hn.manager.alerts.v3\n"+scope).toByteArray(Charsets.UTF_8))
            .joinToString(""){String.format(Locale.ROOT,"%02x",it.toInt() and 255)}
    }
    fun matches(expected:String?,actual:String?):Boolean =
        expected!=null&&expected.matches(Regex("[0-9a-f]{64}"))&&expected==actual
}
