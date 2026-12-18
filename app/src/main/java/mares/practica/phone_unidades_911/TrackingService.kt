package mares.practica.phone_unidades_911

import android.Manifest
import android.annotation.SuppressLint
import android.app.*
import android.content.*
import android.content.pm.PackageManager
import android.location.*
import android.media.AudioAttributes
import android.media.RingtoneManager
import android.os.*
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import androidx.core.location.LocationListenerCompat
import androidx.core.location.LocationManagerCompat
import io.socket.client.IO
import io.socket.client.Socket
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

fun Context.describe(error: Exception): String = when {
    error is ApiFailure && error.status == 401 -> getString(R.string.session_expired)
    error is ApiFailure && error.serverMessage != null -> error.serverMessage
    error is ApiFailure -> getString(R.string.error_server, error.status)
    error is IllegalArgumentException || error is IllegalStateException -> error.message ?: getString(R.string.error_no_cad)
    error is org.json.JSONException -> getString(R.string.error_invalid_response)
    else -> getString(R.string.error_no_cad)
}

object LiveUnit {
    @Volatile var unit: JSONObject? = null
    @Volatile var error = ""
    @Volatile var connected = false
    @Volatile var gps = ""
    @Volatile var updated = 0L
    @Volatile var banner = ""
    @Volatile var listener: (() -> Unit)? = null
    fun notifyUi() { Handler(Looper.getMainLooper()).post { listener?.invoke() } }
    fun publish(context: Context, next: JSONObject) {
        val session = SessionStore(context)
        val previous = unit
        if (!UnitRules.keepsAcceptance(previous, next)) session.acceptDispatch("")
        when (UnitRules.bannerFor(previous, next, session.acceptedKey())) {
            DispatchBanner.NEW -> banner = context.getString(R.string.banner_nuevo, next.optJSONObject("incidente_detalle")?.optString("folio").orEmpty())
            DispatchBanner.ENDED -> banner = context.getString(R.string.banner_terminada)
            null -> {}
        }
        unit = next; updated = System.currentTimeMillis(); error = ""
        if (UnitRules.pending(next, session.acceptedKey())) DispatchAlert.start(context) else DispatchAlert.stop()
        notifyUi()
    }
    fun reset() { DispatchAlert.stop(); unit = null; error = ""; connected = false; updated = 0; banner = ""; gps = "" }
}

object DispatchAlert {
    private val handler = Handler(Looper.getMainLooper())
    private var ringing = false
    private var ringtone: android.media.Ringtone? = null
    private var vibrator: Vibrator? = null
    private var notifications: NotificationManager? = null
    private val alarmAudio = AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ALARM).setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION).build()
    private val repeat = object : Runnable {
        override fun run() {
            if (!ringing) return
            ringtone?.play()
            alarm()
            handler.postDelayed(this, 5000)
        }
    }
    @Suppress("DEPRECATION")
    private fun alarm() {
        val pattern = longArrayOf(0, 400, 200, 400)
        when {
            Build.VERSION.SDK_INT >= 33 -> vibrator?.vibrate(VibrationEffect.createWaveform(pattern, -1), VibrationAttributes.createForUsage(VibrationAttributes.USAGE_ALARM))
            Build.VERSION.SDK_INT >= 26 -> vibrator?.vibrate(VibrationEffect.createWaveform(pattern, -1), alarmAudio)
            else -> vibrator?.vibrate(pattern, -1)
        }
    }
    fun start(context: Context) {
        if (ringing) return
        ringing = true
        val app = context.applicationContext
        vibrator = app.getSystemService(Vibrator::class.java)
        notifications = app.getSystemService(NotificationManager::class.java)
        ringtone = RingtoneManager.getRingtone(app, RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION))
        ringtone?.audioAttributes = alarmAudio
        if (Build.VERSION.SDK_INT >= 26) notifications?.createNotificationChannel(NotificationChannel("dispatch", app.getString(R.string.channel_dispatch), NotificationManager.IMPORTANCE_HIGH).apply { enableVibration(true) })
        val pending = PendingIntent.getActivity(app, 1, Intent(app, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        notifications?.notify(912, NotificationCompat.Builder(app, "dispatch").setSmallIcon(R.drawable.ic_stat_unidad)
            .setContentTitle(app.getString(R.string.notif_despacho_titulo)).setContentText(app.getString(R.string.notif_despacho_texto))
            .setContentIntent(pending).setOngoing(true).setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
            .setCategory(NotificationCompat.CATEGORY_ALARM).setPriority(NotificationCompat.PRIORITY_MAX)
            .setFullScreenIntent(pending, true).build())
        handler.post(repeat)
    }
    fun stop() {
        ringing = false; handler.removeCallbacks(repeat); ringtone?.stop(); ringtone = null
        vibrator?.cancel(); vibrator = null
        notifications?.cancel(912); notifications = null
    }
}

object SessionNotice {
    private const val CHANNEL = "session"
    private const val ID = 913
    fun show(context: Context, title: String, text: String) {
        val manager = context.getSystemService(NotificationManager::class.java)
        if (Build.VERSION.SDK_INT >= 26) manager.createNotificationChannel(NotificationChannel(CHANNEL, context.getString(R.string.channel_session), NotificationManager.IMPORTANCE_HIGH))
        val pending = PendingIntent.getActivity(context, 2, Intent(context, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        manager.notify(ID, NotificationCompat.Builder(context, CHANNEL).setSmallIcon(R.drawable.ic_stat_unidad)
            .setContentTitle(title).setContentText(text).setContentIntent(pending).setAutoCancel(true).build())
    }
    fun cancel(context: Context) { context.getSystemService(NotificationManager::class.java).cancel(ID) }
}

class TrackingService : Service(), LocationListenerCompat {
    private val worker = Executors.newSingleThreadScheduledExecutor()
    private val refreshing = AtomicBoolean(false)
    private val uploading = AtomicBoolean(false)
    private lateinit var session: SessionStore
    private lateinit var locations: LocationManager
    private lateinit var wakeLock: PowerManager.WakeLock
    private var socket: Socket? = null
    @Volatile private var lastLocation: Location? = null
    @Volatile private var lastUploadAttempt = 0L
    @Volatile private var stopped = false
    private var initialized = false
    private var sessionNoticeShown = false
    override fun onBind(intent: Intent?) = null
    override fun onCreate() {
        super.onCreate()
        session = SessionStore(this)
        locations = getSystemService(LocationManager::class.java)
        wakeLock = getSystemService(PowerManager::class.java).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "unidades911:cad").apply { setReferenceCounted(false) }
        val manager = getSystemService(NotificationManager::class.java)
        if (Build.VERSION.SDK_INT >= 26) {
            manager.createNotificationChannel(NotificationChannel("tracking", getString(R.string.channel_tracking), NotificationManager.IMPORTANCE_LOW))
            manager.createNotificationChannel(NotificationChannel("dispatch", getString(R.string.channel_dispatch), NotificationManager.IMPORTANCE_HIGH).apply { enableVibration(true) })
        }
    }
    @SuppressLint("MissingPermission")
    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (session.token().isBlank() || !hasLocation()) { stopSelf(); return START_NOT_STICKY }
        val pending = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        startForeground(911, NotificationCompat.Builder(this, "tracking").setSmallIcon(R.drawable.ic_stat_unidad)
            .setContentTitle(getString(R.string.notif_tracking_titulo, session.code())).setContentText(getString(R.string.notif_tracking_texto))
            .setContentIntent(pending).setOngoing(true).build())
        if (!initialized) {
            initialized = true
            var registered = false
            listOf(LocationManager.GPS_PROVIDER, LocationManager.NETWORK_PROVIDER).filter { it in locations.allProviders }.forEach {
                try {
                    locations.requestLocationUpdates(it, 10000L, 0f, this)
                    registered = true
                } catch (_: SecurityException) {} catch (_: IllegalArgumentException) {}
            }
            LiveUnit.gps = when {
                !registered -> getString(R.string.gps_sin_permiso)
                !LocationManagerCompat.isLocationEnabled(locations) -> getString(R.string.gps_activa)
                else -> getString(R.string.gps_esperando)
            }
            socket = IO.socket(CadApi.ORIGIN, IO.Options().apply { auth = mapOf("token" to session.token()); reconnection = true }).apply {
                on(Socket.EVENT_CONNECT) { LiveUnit.connected = true; refresh(); LiveUnit.notifyUi() }
                on(Socket.EVENT_DISCONNECT) { LiveUnit.connected = false; LiveUnit.notifyUi() }
                on(Socket.EVENT_CONNECT_ERROR) { LiveUnit.connected = false; LiveUnit.notifyUi() }
                on("units:changed") { refresh() }
                on("incidents:changed") { refresh() }
                connect()
            }
            worker.scheduleWithFixedDelay({ fetchUnit() }, 0, 15, TimeUnit.SECONDS)
            worker.scheduleWithFixedDelay({ uploadLocation() }, 5, 20, TimeUnit.SECONDS)
        }
        return START_NOT_STICKY
    }
    private fun hasLocation() = ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED
    private fun refresh() {
        if (!stopped && refreshing.compareAndSet(false, true)) worker.execute { try { fetchUnit() } finally { refreshing.set(false) } }
    }
    private fun failed(error: Exception) {
        if (stopped) return
        LiveUnit.error = describe(error)
        if (error is ApiFailure && error.status == 401) {
            SessionNotice.show(this, getString(R.string.notif_sesion_titulo), getString(R.string.notif_sesion_texto))
            session.clear()
            Handler(mainLooper).post { LiveUnit.reset(); LiveUnit.notifyUi(); stopSelf() }
        }
        LiveUnit.notifyUi()
    }
    private fun <T> withWakeLock(block: () -> T): T {
        wakeLock.acquire(30_000L)
        return try { block() } finally { if (wakeLock.isHeld) wakeLock.release() }
    }
    private fun fetchUnit() = withWakeLock {
        if (stopped) return@withWakeLock
        try {
            val token = session.token()
            val unit = CadApi.myUnit(token)
            if (!sessionNoticeShown) {
                val expiry = session.expiryMillis()
                if (SessionRules.expiresSoon(expiry, System.currentTimeMillis())) {
                    sessionNoticeShown = true
                    SessionNotice.show(this, getString(R.string.notif_expira_titulo),
                        getString(R.string.notif_expira_texto, SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date(expiry ?: 0L))))
                }
            }
            Handler(mainLooper).post { if (!stopped && session.token() == token) LiveUnit.publish(this, unit) }
        } catch (error: Exception) { failed(error) }
    }
    private fun uploadLocation() {
        if (!uploading.compareAndSet(false, true)) return
        try {
            withWakeLock {
                if (stopped) return@withWakeLock
                val location = lastLocation ?: return@withWakeLock
                if (SystemClock.elapsedRealtimeNanos() - location.elapsedRealtimeNanos > TimeUnit.MINUTES.toNanos(2)) {
                    LiveUnit.gps = getString(R.string.gps_desactualizado); LiveUnit.notifyUi(); return@withWakeLock
                }
                if (LiveUnit.unit == null) return@withWakeLock
                try {
                    lastUploadAttempt = SystemClock.elapsedRealtime()
                    CadApi.request("/units/me/location", session.token(), "POST", JSONObject().put("latitud", location.latitude).put("longitud", location.longitude))
                    LiveUnit.gps = getString(R.string.gps_enviado, location.accuracy.toInt())
                    LiveUnit.notifyUi()
                } catch (error: Exception) { LiveUnit.gps = getString(R.string.gps_pendiente); failed(error) }
            }
        } finally {
            uploading.set(false)
        }
    }
    override fun onLocationChanged(location: Location) {
        lastLocation = location
        if (!stopped && SystemClock.elapsedRealtime() - lastUploadAttempt >= 20_000L) worker.execute { uploadLocation() }
    }
    override fun onProviderEnabled(provider: String) {
        val location = lastLocation
        if (location == null || SystemClock.elapsedRealtimeNanos() - location.elapsedRealtimeNanos > TimeUnit.MINUTES.toNanos(2)) {
            LiveUnit.gps = getString(R.string.gps_esperando); LiveUnit.notifyUi()
        }
    }
    override fun onProviderDisabled(provider: String) {
        if (!LocationManagerCompat.isLocationEnabled(locations)) { LiveUnit.gps = getString(R.string.gps_activa); LiveUnit.notifyUi() }
    }
    override fun onDestroy() {
        stopped = true
        DispatchAlert.stop()
        socket?.off(); socket?.disconnect(); worker.shutdownNow()
        locations.removeUpdates(this)
        if (wakeLock.isHeld) wakeLock.release()
        LiveUnit.connected = false
        super.onDestroy()
    }
}
