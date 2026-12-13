package sk.housenail.manager

import com.google.firebase.messaging.FirebaseMessagingService
import com.google.firebase.messaging.RemoteMessage

/** Dispatches FCM booking events. BookingAlerts validates the active account and booking. */
class HouseNailFirebaseService : FirebaseMessagingService() {
    override fun onNewToken(token: String) {
        super.onNewToken(token)
        BookingAlerts.registerToken(applicationContext, token)
    }

    override fun onMessageReceived(message: RemoteMessage) {
        super.onMessageReceived(message)
        val data = message.data
        val event=data["event"]?:return
        if(event=="member_card_created"){
            val memberId=data["memberNotificationId"]?:return
            BookingAlerts.receiveFcmMember(applicationContext,memberId)
            return
        }
        val id=data["bookingId"]?:data["id"]?:return
        when (event) {
            "new" -> BookingAlerts.receiveFcmBooking(
                applicationContext,
                id,
                data["date"].orEmpty(),
                data["time"].orEmpty(),
                data["name"].orEmpty(),
                data["service"].orEmpty()
            )
            "move", "cancel" -> {
                val version = data["bookingVersion"]?.toLongOrNull() ?: return
                val date = data["date"] ?: return
                BookingAlerts.receiveFcmChange(applicationContext, id, date, version, event)
            }
        }
    }
}
