package mares.practica.phone_unidades_911

import android.Manifest
import android.app.*
import android.content.*
import android.content.pm.PackageManager
import android.location.*
import android.media.RingtoneManager
import android.os.*
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import io.socket.client.IO
import io.socket.client.Socket
import org.json.JSONObject
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

object LiveUnit {
    @Volatile var unit: JSONObject? = null
    @Volatile var error = ""
    @Volatile var connected = false
    @Volatile var gps = "GPS sin iniciar"
    @Volatile var updated = 0L
    @Volatile var banner = ""
    @Volatile var listener: (() -> Unit)? = null
    fun notifyUi() { Handler(Looper.getMainLooper()).post { listener?.invoke() } }
    fun publish(context: Context, next: JSONObject) {
        val session = SessionStore(context)
        val previous = unit
        val key = UnitRules.dispatchKey(next)
        if (key.isBlank() || next.optString("estado") != "ASIGNADA" ||
            (previous != null && (UnitRules.dispatchKey(previous) != key || previous.optString("estado") != "ASIGNADA"))) session.acceptDispatch("")
        if (key.isNotBlank() && (previous == null || UnitRules.dispatchKey(previous) != key ||
                (next.optString("estado") == "ASIGNADA" && previous.optString("estado") != "ASIGNADA"))) {
            banner = "NUEVO DESPACHO · ${next.optJSONObject("incidente_detalle")?.optString("folio").orEmpty()}"
        } else if (previous != null && UnitRules.dispatchKey(previous).isNotBlank() && key.isBlank()) banner = "Asignación terminada"
        unit = next; updated = System.currentTimeMillis(); error = ""
        if (UnitRules.pending(next, session.acceptedKey())) DispatchAlert.start(context) else DispatchAlert.stop()
        notifyUi()
    }
    fun reset() { DispatchAlert.stop(); unit = null; error = ""; connected = false; updated = 0; banner = ""; gps = "GPS sin iniciar" }
}

object DispatchAlert {
    private val handler = Handler(Looper.getMainLooper())
    private var ringing = false
    private var ringtone: android.media.Ringtone? = null
    private var app: Context? = null
    private val repeat = object : Runnable {
        override fun run() {
            if (!ringing) return
            val context = app ?: return
            ringtone?.play()
            val vibrator = context.getSystemService(Vibrator::class.java)
            if (Build.VERSION.SDK_INT >= 26) vibrator?.vibrate(VibrationEffect.createWaveform(longArrayOf(0, 400, 200, 400), -1))
            else vibrator?.vibrate(longArrayOf(0, 400, 200, 400), -1)
            handler.postDelayed(this, 5000)
        }
    }
    fun start(context: Context) {
        if (ringing) return
        app = context.applicationContext
        ringing = true
        ringtone = RingtoneManager.getRingtone(app, RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION))
        val manager = context.getSystemService(NotificationManager::class.java)
        if (Build.VERSION.SDK_INT >= 26) manager.createNotificationChannel(NotificationChannel("dispatch", "Despachos de emergencia", NotificationManager.IMPORTANCE_HIGH).apply { enableVibration(true) })
        val pending = PendingIntent.getActivity(context, 1, Intent(context, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        manager.notify(912, NotificationCompat.Builder(context, "dispatch").setSmallIcon(android.R.drawable.ic_dialog_alert)
            .setContentTitle("NUEVO DESPACHO").setContentText("Abre la app para aceptar o rechazar")
            .setContentIntent(pending).setOngoing(true).setVisibility(NotificationCompat.VISIBILITY_PRIVATE).build())
        handler.post(repeat)
    }
    fun stop() {
        ringing = false; handler.removeCallbacks(repeat); ringtone?.stop(); ringtone = null
        app?.getSystemService(Vibrator::class.java)?.cancel()
        app?.getSystemService(NotificationManager::class.java)?.cancel(912)
        app = null
    }
}

class TrackingService : Service(), LocationListener {
    private val worker = Executors.newSingleThreadScheduledExecutor()
    private val refreshing = AtomicBoolean(false)
    private lateinit var session: SessionStore
    private lateinit var locations: LocationManager
    private var socket: Socket? = null
    @Volatile private var lastLocation: Location? = null
    @Volatile private var stopped = false
    private var initialized = false
    override fun onBind(intent: Intent?) = null
    override fun onCreate() {
        super.onCreate()
        session = SessionStore(this)
        locations = getSystemService(LocationManager::class.java)
        val manager = getSystemService(NotificationManager::class.java)
        if (Build.VERSION.SDK_INT >= 26) {
            manager.createNotificationChannel(NotificationChannel("tracking", "Seguimiento de unidad", NotificationManager.IMPORTANCE_LOW))
            manager.createNotificationChannel(NotificationChannel("dispatch", "Despachos de emergencia", NotificationManager.IMPORTANCE_HIGH).apply { enableVibration(true) })
        }
    }
    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (session.token().isBlank() || !hasLocation()) { stopSelf(); return START_NOT_STICKY }
        val pending = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        startForeground(911, NotificationCompat.Builder(this, "tracking").setSmallIcon(android.R.drawable.ic_menu_mylocation)
            .setContentTitle("Unidad ${session.code()} en servicio").setContentText("GPS activo · Abre la app para ver tu despacho")
            .setContentIntent(pending).setOngoing(true).build())
        if (!initialized) {
            initialized = true
            try {
                listOf(LocationManager.GPS_PROVIDER, LocationManager.NETWORK_PROVIDER).filter { locations.isProviderEnabled(it) }.forEach {
                    locations.requestLocationUpdates(it, 10000L, 0f, this)
                }
                LiveUnit.gps = "Esperando ubicación GPS"
            } catch (_: SecurityException) { LiveUnit.gps = "Sin permiso de ubicación" }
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
        LiveUnit.error = if (error is ApiFailure) error.message.orEmpty() else "Sin conexión con el CAD. Reintentando…"
        if (error is ApiFailure && error.status == 401) {
            session.clear()
            Handler(mainLooper).post { LiveUnit.reset(); LiveUnit.notifyUi(); stopSelf() }
        }
        LiveUnit.notifyUi()
    }
    private fun fetchUnit() {
        if (stopped) return
        try {
            val token = session.token()
            val unit = CadApi.myUnit(token)
            Handler(mainLooper).post { if (!stopped && session.token() == token) LiveUnit.publish(this, unit) }
        } catch (error: Exception) { failed(error) }
    }
    private fun uploadLocation() {
        if (stopped) return
        val location = lastLocation ?: return
        if (SystemClock.elapsedRealtimeNanos() - location.elapsedRealtimeNanos > TimeUnit.MINUTES.toNanos(2)) {
            LiveUnit.gps = "GPS desactualizado; buscando señal"; LiveUnit.notifyUi(); return
        }
        if (LiveUnit.unit == null) return
        try {
            CadApi.request("/units/me/location", session.token(), "POST", JSONObject().put("latitud", location.latitude).put("longitud", location.longitude))
            LiveUnit.gps = "GPS enviado · precisión ${location.accuracy.toInt()} m"
            LiveUnit.notifyUi()
        } catch (error: Exception) { LiveUnit.gps = "GPS pendiente de envío"; failed(error) }
    }
    override fun onLocationChanged(location: Location) { lastLocation = location }
    override fun onProviderDisabled(provider: String) { LiveUnit.gps = "Activa la ubicación del teléfono"; LiveUnit.notifyUi() }
    override fun onDestroy() {
        stopped = true
        DispatchAlert.stop()
        socket?.off(); socket?.disconnect(); worker.shutdownNow()
        locations.removeUpdates(this)
        LiveUnit.connected = false
        super.onDestroy()
    }
}
