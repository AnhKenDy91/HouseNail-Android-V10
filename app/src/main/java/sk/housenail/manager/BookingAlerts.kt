package sk.housenail.manager

import android.Manifest
import android.app.Activity
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.work.Configuration
import androidx.work.Constraints
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.Worker
import androidx.work.WorkerParameters
import com.google.firebase.FirebaseApp
import com.google.firebase.FirebaseOptions
import com.google.firebase.messaging.FirebaseMessaging
import org.json.JSONArray
import org.json.JSONObject
import java.time.LocalDate
import java.time.ZoneId
import java.util.concurrent.TimeUnit
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicLong

/**
 * HouseNail new-booking alerts. Foreground and WorkManager scans use the existing
 * owner-authenticated website API. First successful scan is a silent baseline.
 * Optional FCM receives server-originated near-real-time alerts once configured.
 * Tokens are never logged, embedded in the APK or sent to non-HouseNail endpoints.
 */
object BookingAlerts {
    // WorkManager auto-initialization can be unavailable on some Android ROMs.
    // Keep notification scheduling optional; never crash login or startup.
    private fun safeWorkManager(context: Context): WorkManager? {
        val ctx = context.applicationContext
        return try {
            WorkManager.getInstance(ctx)
        } catch (initialError: IllegalStateException) {
            try {
                WorkManager.initialize(ctx, Configuration.Builder().build())
                WorkManager.getInstance(ctx)
            } catch (e: Exception) {
                android.util.Log.e("HouseNailAlerts", "WorkManager unavailable: " + e.javaClass.simpleName)
                null
            }
        } catch (e: Exception) {
            android.util.Log.e("HouseNailAlerts", "WorkManager unavailable: " + e.javaClass.simpleName)
            null
        }
    }

    const val PERMISSION_CODE = 4104
    private const val PREF = "housenail_booking_alerts_v1"
    private const val CHANNEL_ID = "housenail_bookings_new_v1"
    private const val WORK_NAME = "housenail_booking_new_scan_v1"
    private const val KEY_ENABLED = "enabled"
    private const val KEY_ACTIVE = "owner_session_active"
    private const val KEY_STAFF = "staff_session"
    private const val KEY_PRIMED = "primed"
    private const val KEY_SEEN = "seen_ids"
    private const val KEY_CHANGE_SEEN = "seen_changes"
    private const val KEY_FCM_TOKEN = "fcm_token"
    private const val KEY_SERVER_TOKEN = "server_fcm_token"
    private const val KEY_REGISTERED_AT = "server_fcm_registered_at_v2"
    private const val KEY_ACTIVE_SCOPE = "active_scope_digest_v3"
    private const val KEY_REGISTERED_SCOPE = "registered_scope_digest_v3"
    private fun currentTicket():HNNativeSession.Ticket?=runCatching{HNNativeSession.current()}.getOrNull()
    private fun digest(ticket:HNNativeSession.Ticket?):String? =
        ticket?.let{HNNativeSession.verifiedScope(it)}?.let(R96NotificationScopePolicy::digest)
    private fun activeScope(context:Context,ticket:HNNativeSession.Ticket?):Boolean =
        R96NotificationScopePolicy.matches(digest(ticket),prefs(context).getString(KEY_ACTIVE_SCOPE,null))
    /** Notification intents carry a digest, never an identity or credential. */
    fun matchesCurrentAlert(context:Context,expected:String?):Boolean {
        val t=currentTicket()?:return false
        return loggedIn(context)&&activeScope(context,t)&&R96NotificationScopePolicy.matches(digest(t),expected)
    }
    private val grantQueue = Executors.newSingleThreadExecutor()
    private val grantGeneration = AtomicLong(0)
    private val scanGeneration=AtomicLong(0)
    private var lastAcceptedScan=0L
    private val scanBusyR102 = java.util.concurrent.atomic.AtomicBoolean(false)
    private data class ScanVersionR102(val generation: Long, val identity: String, val from: LocalDate, val to: LocalDate, val version: R102LiveVersion)
    @Volatile private var scanVersionR102: ScanVersionR102? = null
    private val pendingRegistration = java.util.concurrent.atomic.AtomicBoolean(false)
    private val refreshAfter = TimeUnit.HOURS.toMillis(12)

    private fun clearGrant(context: Context) {
        prefs(context).edit().remove(KEY_SERVER_TOKEN).remove(KEY_REGISTERED_AT).remove(KEY_REGISTERED_SCOPE).apply()
    }

    private fun unregisterToken(context: Context, token: String?, ticket:HNNativeSession.Ticket?) {
        if (token.isNullOrBlank()||ticket==null||!HNNativeSession.isCurrent(ticket)) return
        try {
            ApiClient().callForSession(ticket,"adminFcmUnregister",JSONArray().put(JSONObject().put("token",token)))
        } catch (_: Exception) {
            // Backend also revokes grants on logout. Never block local sign-out.
        }
    }

    private fun prefs(context: Context) = context.applicationContext.getSharedPreferences(PREF, Context.MODE_PRIVATE)

    fun enabled(context: Context) = prefs(context).getBoolean(KEY_ENABLED, true)

    fun loggedIn(context: Context) = prefs(context).getBoolean(KEY_ACTIVE, false)

    fun isFcmConfigured(): Boolean =
        BuildConfig.HN_FCM_APP_ID.isNotBlank() &&
        BuildConfig.HN_FCM_API_KEY.isNotBlank() &&
        BuildConfig.HN_FCM_SENDER_ID.isNotBlank() &&
        BuildConfig.HN_FCM_PROJECT_ID.isNotBlank()

    fun fcmServerRegistered(context: Context): Boolean {
        val p = prefs(context)
        val token = p.getString(KEY_FCM_TOKEN, null)
        val age = System.currentTimeMillis() - p.getLong(KEY_REGISTERED_AT, 0)
        val ticket=currentTicket()
        return loggedIn(context)&&enabled(context)&&!token.isNullOrBlank()&&activeScope(context,ticket)&&
            R96NotificationScopePolicy.matches(digest(ticket),p.getString(KEY_REGISTERED_SCOPE,null))&&
            p.getString(KEY_SERVER_TOKEN,null)==token&&age in 0 until refreshAfter
    }

    fun createChannel(context: Context) {
        if (Build.VERSION.SDK_INT < 26) return
        val channel = NotificationChannel(
            CHANNEL_ID,
            "HouseNail · Lịch hẹn mới",
            NotificationManager.IMPORTANCE_HIGH
        ).apply {
            description = "Thông báo khi khách đặt lịch mới trên housenail.sk"
            enableVibration(true)
            lockscreenVisibility = Notification.VISIBILITY_PRIVATE
        }
        context.getSystemService(NotificationManager::class.java)?.createNotificationChannel(channel)
    }

    fun canNotify(context: Context): Boolean {
        if (Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            return false
        }
        return NotificationManagerCompat.from(context).areNotificationsEnabled()
    }

    fun requestPermissionIfNeeded(activity: Activity) {
        if (Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(activity, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            activity.requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), PERMISSION_CODE)
        }
    }

    fun start(context: Context, staff: Boolean = prefs(context).getBoolean(KEY_STAFF, false)) {
        val ctx = context.applicationContext
        val p = prefs(ctx)
        val scope=digest(currentTicket())?:return
        if (!loggedIn(ctx)||p.getBoolean(KEY_STAFF,false)!=staff||!R96NotificationScopePolicy.matches(scope,p.getString(KEY_ACTIVE_SCOPE,null))) {
            grantGeneration.incrementAndGet()
            clearGrant(ctx)
            R93InboxStore.clear(ctx)
            R93NoticeBaseline.clear(ctx)
            NotificationManagerCompat.from(ctx).cancelAll()
            p.edit().remove(KEY_SEEN).remove(KEY_CHANGE_SEEN).remove(KEY_PRIMED).apply()
        }
        p.edit().putBoolean(KEY_ACTIVE,true).putBoolean(KEY_STAFF,staff).putString(KEY_ACTIVE_SCOPE,scope).apply()
        createChannel(ctx)
        if (!enabled(ctx)) return
        val constraints = Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build()
        val request = PeriodicWorkRequestBuilder<BookingAlertWorker>(15, TimeUnit.MINUTES)
            .setConstraints(constraints)
            .build()
        safeWorkManager(ctx)?.enqueueUniquePeriodicWork(
            WORK_NAME, ExistingPeriodicWorkPolicy.KEEP, request
        )
        initializeFcmAndSync(ctx)
    }

    fun setEnabled(context: Context, value: Boolean) {
        val ctx = context.applicationContext
        val wasEnabled = enabled(ctx)
        val edit = prefs(ctx).edit().putBoolean(KEY_ENABLED, value)
        if (!wasEnabled && value) {
            edit.remove(KEY_SEEN).remove(KEY_CHANGE_SEEN).remove(KEY_PRIMED)
            R93NoticeBaseline.clear(ctx)
        }
        edit.apply()
        if (value && loggedIn(ctx)) {
            start(ctx)
        } else {
            val generation = grantGeneration.incrementAndGet()
            val token = prefs(ctx).getString(KEY_FCM_TOKEN, null)
            val ticket=currentTicket()
            clearGrant(ctx)
            safeWorkManager(ctx)?.cancelUniqueWork(WORK_NAME)
            NotificationManagerCompat.from(ctx).cancelAll()
            if (loggedIn(ctx)) grantQueue.execute {
                if (generation == grantGeneration.get() && loggedIn(ctx) && !enabled(ctx)) {
                    unregisterToken(ctx, token,ticket)
                }
            }
        }
    }

    /** Must be called before revoking the owner cookie, from an IO thread. */
    fun unregisterBeforeLogout(context: Context) {
        val ctx = context.applicationContext
        val token = prefs(ctx).getString(KEY_FCM_TOKEN, null)
        val ticket=currentTicket()
        markLoggedOut(ctx)
        try {
            // Serialize with an in-flight registration. Server logout still revokes the grant
            // if the network is unavailable.
            grantQueue.submit { unregisterToken(ctx, token,ticket) }.get(10, TimeUnit.SECONDS)
        } catch (_: Exception) { }
    }

    @Synchronized
    fun markLoggedOut(context: Context) {
        val ctx = context.applicationContext
        grantGeneration.incrementAndGet()
        prefs(ctx).edit().putBoolean(KEY_ACTIVE, false).remove(KEY_SERVER_TOKEN)
            .remove(KEY_REGISTERED_AT).remove(KEY_REGISTERED_SCOPE).remove(KEY_ACTIVE_SCOPE).remove(KEY_SEEN).remove(KEY_CHANGE_SEEN).remove(KEY_PRIMED).apply()
        safeWorkManager(ctx)?.cancelUniqueWork(WORK_NAME)
        NotificationManagerCompat.from(ctx).cancelAll()
        R93InboxStore.clear(ctx)
        R93NoticeBaseline.clear(ctx)
    }

    /** First run: snapshot silently; subsequent scans alert only on unseen booking IDs. */
    fun checkNow(context: Context) {
        if (!scanBusyR102.compareAndSet(false, true)) return
        try { checkChangedBookingsR102(context) }
        finally { scanBusyR102.set(false) }
    }
    private fun checkChangedBookingsR102(context: Context) {
        val ctx = context.applicationContext
        if (!enabled(ctx) || !loggedIn(ctx)) return
        val today = LocalDate.now(ZoneId.of("Europe/Bratislava"))
        val staff = prefs(ctx).getBoolean(KEY_STAFF, false)
        val from = if (staff) today else today.minusDays(7)
        val to = today.plusDays(if (staff) 30 else 180)
        val generation = grantGeneration.get()
        val scan=scanGeneration.incrementAndGet()
        val api=ApiClient()
        val ticket=HNNativeSession.current()
        val identity=api.verifiedSessionScope()
        if(!HNNativeSession.isCurrent(ticket)||!activeScope(ctx,ticket)||identity.startsWith("staff\n")!=staff)return
        val before = R102LiveVersion.read(api, ticket, identity)
        val candidate = before?.let { ScanVersionR102(generation, identity, from, to, it) }
        if (candidate != null && candidate == scanVersionR102 && prefs(ctx).getBoolean(KEY_PRIMED, false) &&
            generation == grantGeneration.get() && HNNativeSession.isCurrent(ticket) && activeScope(ctx,ticket)) {
            if (!fcmServerRegistered(ctx)) initializeFcmAndSync(ctx)
            return
        }
        scanVersionR102 = null
        val rows=api.callForSession(ticket,"adminList",JSONArray().put(from.toString()).put(to.toString())).getJSONArray("_value")
        val after = if (before == null) null else try { R102LiveVersion.read(api, ticket, identity) }
            catch (_: java.io.IOException) { null }
        if(generation!=grantGeneration.get()||!HNNativeSession.isCurrent(ticket)||api.verifiedSessionScope()!=identity||!activeScope(ctx,ticket))return
        val ids=R93ReportReader.rows(rows).map{row->
            val day=LocalDate.parse(row.getString("date"))
            require(!day.isBefore(from)&&!day.isAfter(to)&&row.opt("localSnapshotOnly")!=true)
            row.getString("id").also{require(it.isNotBlank())}
        }
        require(ids.distinct().size==ids.size)
        reconcile(ctx, rows,ticket,generation,scan)
        if (candidate != null && before == after && generation == grantGeneration.get() &&
            HNNativeSession.isCurrent(ticket) && activeScope(ctx,ticket)) scanVersionR102 = candidate
        if (!fcmServerRegistered(ctx)) initializeFcmAndSync(ctx)
    }

    @Synchronized
    private fun reconcile(context: Context, rows: JSONArray,ticket:HNNativeSession.Ticket,generation:Long,scan:Long) {
        if (!enabled(context)||!loggedIn(context)||generation!=grantGeneration.get()||!HNNativeSession.isCurrent(ticket)||!activeScope(context,ticket)||scan<=lastAcceptedScan)return
        lastAcceptedScan=scan
        val changes=R93NoticeBaseline.observe(context,ticket,rows)
        val bookings=R93ReportReader.rows(rows).associateBy{it.optString("id")}
        var emitted=0
        for(change in changes){
            val booking=bookings[change.id]?:continue
            if(booking.optLong("version",-1)!=change.version)continue
            postVerifiedChange(context,booking,change.event,change.version,generation,ticket,requireFcm=false,notify=emitted<5)
            emitted++
        }
        val p = prefs(context)
        val wasPrimed = p.getBoolean(KEY_PRIMED, false)
        val seen = p.getStringSet(KEY_SEEN, emptySet())?.toMutableSet() ?: mutableSetOf()
        val fresh = mutableListOf<JSONObject>()
        for (i in 0 until rows.length()) {
            val item = rows.optJSONObject(i) ?: continue
            val id = item.optString("id").trim()
            if (id.isBlank()) continue
            if (!seen.contains(id) && wasPrimed && item.optString("status") != "cancelled") {
                fresh.add(item)
            }
            seen.add(id)
        }
        p.edit().putStringSet(KEY_SEEN, seen).putBoolean(KEY_PRIMED, true).apply()
        // Push and polling use the same durable identity. A duplicate already in
        // the local inbox is not posted again even if a scan baseline was rebuilt.
        val recorded=fresh.filter{R93InboxStore.record(context,ticket,it,"new")}
        for (item in recorded.takeLast(5)) {
            if(generation!=grantGeneration.get()||!HNNativeSession.isCurrent(ticket))break
            post(
                context,
                item.optString("id"),
                item.optString("date"),
                item.optString("time"),
                item.optString("name"),
                item.optString("service"),
                false
            )
        }
        if (recorded.size > 5 && generation==grantGeneration.get() && HNNativeSession.isCurrent(ticket)) {
            post(context, "summary_" + System.currentTimeMillis(), "", "",
                (recorded.size - 5).toString() + " lịch mới khác", "", true)
        }
    }

    /** Called by FCM service after an authenticated owner has opted in. */
    @Synchronized
    fun receiveFcmBooking(context: Context, id: String, date: String, time: String, name: String, service: String) {
        if(!enabled(context)||!loggedIn(context)||id.isBlank()||id.length>120)return
        val ctx=context.applicationContext
        val generation=grantGeneration.get()
        val ticket=currentTicket()?:return
        grantQueue.execute {
            try{
                if(generation!=grantGeneration.get()||!HNNativeSession.isCurrent(ticket))return@execute
                ApiClient().verifiedSessionScope()
                if(generation!=grantGeneration.get()||!HNNativeSession.isCurrent(ticket)||!fcmServerRegistered(ctx))return@execute
                if(!id.startsWith("fcm_test_")){
                    // A first silent polling baseline must not swallow a current,
                    // authoritative new-booking push. Never trust FCM display fields.
                    val matched=try{verifiedNewHint(ctx,ticket,generation,id)}catch(_:Exception){false}
                    R97SharedInboxReader.signal()
                    if(!matched)checkNow(ctx)
                    return@execute
                }
                val p=prefs(ctx)
                val seen=p.getStringSet(KEY_SEEN,emptySet())?.toMutableSet()?:mutableSetOf()
                if(seen.add(id)){
                    p.edit().putStringSet(KEY_SEEN,seen).apply()
                    if(generation==grantGeneration.get()&&HNNativeSession.isCurrent(ticket)&&fcmServerRegistered(ctx))
                        post(ctx,id,"","","Thông báo thử","Kiểm tra FCM HouseNail",false)
                }
            }catch(_:Exception){/* Periodic verified polling remains available. */}
        }
    }

    private fun verifiedNewHint(context:Context,ticket:HNNativeSession.Ticket,generation:Long,id:String):Boolean {
        if(generation!=grantGeneration.get()||!HNNativeSession.isCurrent(ticket)||!fcmServerRegistered(context))return false
        val api=ApiClient()
        val page=R97SharedInboxReader.read(api,ticket)?:return false
        val now=System.currentTimeMillis()/1000
        val event=page.items.singleOrNull{
            it.event=="new"&&it.bookingId==id&&!it.read&&R107ParityGuard.recentEvent(it.createdAt,now)
        }?:return false
        val booking=R97SharedInboxReader.booking(api,ticket,event)?:return false
        if(!R107ParityGuard.sameNewBooking(id,event.bookingId,event.date,booking.optString("id"),
                booking.optString("date"),booking.optString("status"),booking.opt("localSnapshotOnly")==true))return false
        synchronized(this){
            if(generation!=grantGeneration.get()||!HNNativeSession.isCurrent(ticket)||!activeScope(context,ticket)||
                !fcmServerRegistered(context))return false
            val recorded=R93InboxStore.record(context,ticket,booking,"new")
            if(recorded){
                val p=prefs(context)
                val seen=p.getStringSet(KEY_SEEN,emptySet())?.toMutableSet()?:mutableSetOf()
                seen.add(id)
                p.edit().putStringSet(KEY_SEEN,seen).apply()
                if(canNotify(context)&&HNNativeSession.isCurrent(ticket)&&generation==grantGeneration.get())
                    post(context,id,booking.optString("date"),booking.optString("time"),
                        booking.optString("name"),booking.optString("service"),false)
            }
        }
        // Already recorded is also handled; don't create another OS alert.
        return true
    }

    /** A member push is only a hint; no member credentials arrive through FCM. */
    fun receiveFcmMember(context:Context,memberId:String){
        if(!R97InboxPolicy.uuid.matches(memberId)||!enabled(context)||!loggedIn(context))return
        val ctx=context.applicationContext
        val generation=grantGeneration.get()
        val ticket=currentTicket()?:return
        grantQueue.execute{
            try{
                if(generation!=grantGeneration.get()||!HNNativeSession.isCurrent(ticket))return@execute
                val api=ApiClient()
                api.verifiedSessionScope()
                if(!fcmServerRegistered(ctx)||generation!=grantGeneration.get()||!HNNativeSession.isCurrent(ticket))return@execute
                val page=R97SharedInboxReader.read(api,ticket)?:return@execute
                R97SharedInboxReader.signal()
                val item=page.items.singleOrNull{it.event=="member_card_created"&&it.memberId==memberId&&!it.read}?:return@execute
                synchronized(this){
                    if(generation!=grantGeneration.get()||!HNNativeSession.isCurrent(ticket)||!fcmServerRegistered(ctx)||!canNotify(ctx))return@synchronized
                    val p=prefs(ctx)
                    val key="member:"+page.scope+":"+item.id
                    val prior=runCatching{JSONArray(p.getString(KEY_CHANGE_SEEN,"[]")?:"[]")}.getOrElse{JSONArray()}
                    if((0 until prior.length()).any{prior.optString(it)==key})return@synchronized
                    val recent=JSONArray()
                    for(i in maxOf(0,prior.length()-99) until prior.length())recent.put(prior.optString(i))
                    recent.put(key)
                    p.edit().putString(KEY_CHANGE_SEEN,recent.toString()).apply()
                    post(ctx,"member_"+item.id,"","","Có thẻ thành viên mới","Mở hộp thư để xác minh chi tiết.",false,"member_card_created")
                }
            }catch(_:Exception){/* Periodic inbox reads can recover the authoritative event. */}
        }
    }

    fun receiveFcmChange(context: Context, id: String, date: String, version: Long, event: String) {
        if (id.isBlank() || id.length > 120 || version < 1L ||
            (event != "move" && event != "cancel") || !enabled(context)||!loggedIn(context)) return
        val day = try {
            LocalDate.parse(date)
        } catch (_: java.time.format.DateTimeParseException) {
            return
        }
        val ctx = context.applicationContext
        val generation=grantGeneration.get()
        val ticket=currentTicket()?:return
        grantQueue.execute {
            if(generation!=grantGeneration.get()||!HNNativeSession.isCurrent(ticket))return@execute
            val api=ApiClient()
            val rows=try{
                val identity=api.verifiedSessionScope()
                check(HNNativeSession.isCurrent(ticket)&&generation==grantGeneration.get()&&fcmServerRegistered(ctx))
                val data=api.callForSession(ticket,"adminList",JSONArray().put(day.toString()).put(day.toString())).getJSONArray("_value")
                check(HNNativeSession.isCurrent(ticket)&&api.verifiedSessionScope()==identity)
                data
            } catch (_: Exception) {
                return@execute
            }
            R97SharedInboxReader.signal()
            val status = if (event == "cancel") "cancelled" else "active"
            for (index in 0 until rows.length()) {
                val booking = rows.optJSONObject(index) ?: continue
                if (booking.optString("id") != id || booking.optString("date") != day.toString() ||
                    booking.optLong("version", -1L) != version || booking.optString("status") != status) continue
                postVerifiedChange(ctx, booking, event, version, generation,ticket)
                break
            }
        }
    }

    @Synchronized
    private fun postVerifiedChange(context: Context, booking: JSONObject, event: String, version: Long, generation: Long,ticket:HNNativeSession.Ticket,requireFcm:Boolean=true,notify:Boolean=true) {
        if (generation != grantGeneration.get() || !HNNativeSession.isCurrent(ticket)||!enabled(context)||!loggedIn(context)||(requireFcm&&!fcmServerRegistered(context))) return
        val recorded=R93InboxStore.record(context,ticket,booking,event)
        val id = booking.optString("id")
        val key = "$event:$id:$version"
        val p = prefs(context)
        val seen = try {
            JSONArray(p.getString(KEY_CHANGE_SEEN, "[]") ?: "[]")
        } catch (_: org.json.JSONException) {
            JSONArray()
        }
        if ((0 until seen.length()).any { seen.optString(it) == key }) return
        val recent = JSONArray()
        for (index in maxOf(0, seen.length() - 99) until seen.length()) {
            recent.put(seen.optString(index))
        }
        recent.put(key)
        p.edit().putString(KEY_CHANGE_SEEN, recent.toString()).apply()
        if(recorded&&notify&&canNotify(context)&&HNNativeSession.isCurrent(ticket)&&generation==grantGeneration.get()){
            post(context, id, booking.optString("date"), booking.optString("time"),
                booking.optString("name"), booking.optString("service"), false, event)
        }
    }

    private fun post(
        context: Context, id: String, date: String, time: String,
        name: String, service: String, summary: Boolean, event: String = "new"
    ) {
        if (!canNotify(context)) return
        val account=digest(currentTicket())?:return
        if(!matchesCurrentAlert(context,account))return
        createChannel(context)
        val title = when {
            summary -> "HouseNail · Nhiều lịch hẹn mới"
            event == "move" -> "HouseNail · Khách đổi lịch"
            event == "cancel" -> "HouseNail · Lịch hẹn đã hủy"
            event == "member_card_created" -> "HouseNail · Thẻ thành viên mới"
            else -> "HouseNail · Lịch hẹn mới"
        }
        val detail = if (summary) name else
            listOf(name.take(48).ifBlank { "Khách hàng" }, service.take(54), if(date.isBlank())"" else formatNoticeDay(date), time)
                .filter { it.isNotBlank() }.joinToString(" · ")
        val intent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP
            putExtra("hn_alert_scope",account)
            if(event=="member_card_created")putExtra("hn_open_manager_inbox",true)
            else{
                putExtra("hn_from_booking_alert",true)
                putExtra("hn_booking_date",date)
                putExtra("hn_booking_id",id)
            }
        }
        val notificationId = "$account:$event:$id".hashCode() and Int.MAX_VALUE
        val pi = PendingIntent.getActivity(
            context, notificationId, intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val builder = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(title)
            .setContentText(detail)
            .setStyle(NotificationCompat.BigTextStyle().bigText(detail))
            .setContentIntent(pi)
            .setAutoCancel(true)
            .setCategory(NotificationCompat.CATEGORY_EVENT)
            .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setDefaults(NotificationCompat.DEFAULT_SOUND or NotificationCompat.DEFAULT_VIBRATE)
            .setOnlyAlertOnce(true)
        try {
            NotificationManagerCompat.from(context).notify(notificationId, builder.build())
        } catch (_: SecurityException) {
            // Notification permission may be revoked after canNotify().
            return
        }
    }

    fun testNotification(context: Context) {
        post(context, "test_" + System.currentTimeMillis(), LocalDate.now().toString(),
            "14:30", "Thông báo thử", "Đặt lịch HouseNail", false)
    }

    private fun initializeFcmAndSync(context: Context) {
        if (!isFcmConfigured() || !enabled(context) || !loggedIn(context) ||
            !canNotify(context) || fcmServerRegistered(context)) return
        try {
            if (FirebaseApp.getApps(context).isEmpty()) {
                val options = FirebaseOptions.Builder()
                    .setApplicationId(BuildConfig.HN_FCM_APP_ID)
                    .setApiKey(BuildConfig.HN_FCM_API_KEY)
                    .setProjectId(BuildConfig.HN_FCM_PROJECT_ID)
                    .setGcmSenderId(BuildConfig.HN_FCM_SENDER_ID)
                    .build()
                FirebaseApp.initializeApp(context, options)
            }
            FirebaseMessaging.getInstance().token.addOnSuccessListener { token ->
                registerToken(context, token)
            }
        } catch (_: Exception) {
            // Polling remains available until Firebase configuration is installed.
        }
    }

    fun registerToken(context: Context, token: String) {
        val ctx = context.applicationContext
        if (token.isBlank()) return
        val p = prefs(ctx)
        val oldToken = p.getString(KEY_FCM_TOKEN, null)
        p.edit().putString(KEY_FCM_TOKEN, token).apply()
        if (!loggedIn(ctx) || !enabled(ctx) || !isFcmConfigured() || !canNotify(ctx)) return
        val ticket=currentTicket()?:return
        val scope=digest(ticket)?:return
        if(!activeScope(ctx,ticket)||fcmServerRegistered(ctx)||!pendingRegistration.compareAndSet(false,true))return
        val generation=grantGeneration.get()
        grantQueue.execute {
            try {
                if(generation!=grantGeneration.get()||!loggedIn(ctx)||!enabled(ctx)||
                    !HNNativeSession.isCurrent(ticket)||!activeScope(ctx,ticket)||p.getString(KEY_FCM_TOKEN,null)!=token)return@execute
                val api=ApiClient()
                val identity=api.verifiedSessionScope()
                check(HNNativeSession.isCurrent(ticket)&&R96NotificationScopePolicy.matches(scope,R96NotificationScopePolicy.digest(identity))&&generation==grantGeneration.get()&&activeScope(ctx,ticket))
                if(!oldToken.isNullOrBlank()&&oldToken!=token)unregisterToken(ctx,oldToken,ticket)
                check(HNNativeSession.isCurrent(ticket)&&generation==grantGeneration.get()&&enabled(ctx))
                val result=api.callForSession(ticket,"adminFcmRegister",JSONArray().put(JSONObject().put("token",token).put("platform","android")))
                if(result.optBoolean("registered")&&generation==grantGeneration.get()&&HNNativeSession.isCurrent(ticket)&&activeScope(ctx,ticket)&&loggedIn(ctx)&&enabled(ctx)&&p.getString(KEY_FCM_TOKEN,null)==token){
                    p.edit().putString(KEY_SERVER_TOKEN,token).putString(KEY_REGISTERED_SCOPE,scope)
                        .putLong(KEY_REGISTERED_AT,System.currentTimeMillis()).apply()
                }
            } catch (_: Exception) {
                // Older Workers may not permit staff FCM yet; polling remains available.
            } finally { pendingRegistration.set(false) }
        }
    }
}

class BookingAlertWorker(context: Context, params: WorkerParameters) : Worker(context, params) {
    override fun doWork(): Result {
        if (!BookingAlerts.enabled(applicationContext) || !BookingAlerts.loggedIn(applicationContext)) {
            return Result.success()
        }
        return try {
            BookingAlerts.checkNow(applicationContext)
            Result.success()
        } catch (_: ApiClient.AuthException) {
            // The user must explicitly reauthenticate; no prompt from background.
            Result.success()
        } catch (_: Exception) {
            Result.retry()
        }
    }
}
