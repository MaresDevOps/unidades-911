package mares.practica.phone_unidades_911

import android.Manifest
import android.app.KeyguardManager
import android.app.NotificationManager
import android.content.Intent
import android.content.pm.PackageManager
import android.location.LocationManager
import android.net.Uri
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.provider.Settings
import android.text.InputType
import android.view.View
import android.widget.*
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.core.location.LocationManagerCompat
import androidx.core.net.toUri
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import org.json.JSONObject
import org.osmdroid.config.Configuration
import org.osmdroid.tileprovider.tilesource.TileSourceFactory
import org.osmdroid.util.GeoPoint
import org.osmdroid.views.MapView
import org.osmdroid.views.overlay.Marker
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.Executors

private data class PhoneNotice(val key: String, val text: String, val label: String = "", val action: (() -> Unit)? = null)

class MainActivity : AppCompatActivity() {
    private lateinit var session: SessionStore
    private lateinit var root: LinearLayout
    private lateinit var content: LinearLayout
    private lateinit var connection: TextView
    private val worker = Executors.newSingleThreadExecutor()
    private val handler = Handler(Looper.getMainLooper())
    private var map: MapView? = null
    private var marker: Marker? = null
    private var scroll: ScrollView? = null
    private var statusLine: TextView? = null
    private var syncLine: TextView? = null
    private var mapCaption: TextView? = null
    private var tab = "Inicio"
    private var busy = false
    private var loginVisible = false
    private var rendered = ""
    private var renderedTab = ""
    private val ink by lazy { getColor(R.color.cad_ink) }
    private val muted by lazy { getColor(R.color.cad_muted) }
    private val navy by lazy { getColor(R.color.cad_navy) }
    private val panel by lazy { getColor(R.color.cad_panel) }
    private val teal by lazy { getColor(R.color.cad_teal) }
    private val liveListener: () -> Unit = {
        if (session.token().isBlank()) {
            if (!loginVisible) login(getString(R.string.session_expired_login))
        } else if (!loginVisible) renderDashboard()
    }
    private val permissions = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { result ->
        if (result.containsKey(Manifest.permission.ACCESS_FINE_LOCATION) && result[Manifest.permission.ACCESS_FINE_LOCATION] != true &&
            !shouldShowRequestPermissionRationale(Manifest.permission.ACCESS_FINE_LOCATION)) blockedDialog { appDetails() }
        else if (Build.VERSION.SDK_INT >= 33 && result[Manifest.permission.POST_NOTIFICATIONS] == false &&
            !shouldShowRequestPermissionRationale(Manifest.permission.POST_NOTIFICATIONS)) blockedDialog { notificationSettings() }
        startTracking(); renderDashboard(true)
    }
    private val ticker = object : Runnable {
        override fun run() {
            if (!loginVisible && session.token().isNotBlank() && !hasLocation() && !busy) refresh()
            handler.postDelayed(this, 15000)
        }
    }
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        session = SessionStore(this)
        Configuration.getInstance().userAgentValue = "$packageName/${BuildConfig.VERSION_NAME}"
        tab = savedInstanceState?.getString("tab") ?: "Inicio"
        if (session.token().isBlank()) login() else { renderDashboard(true); requestTracking() }
    }
    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        if (!loginVisible && session.token().isNotBlank()) { renderDashboard(true); refresh() }
    }
    override fun onStart() {
        super.onStart()
        LiveUnit.listener = liveListener
        handler.post(ticker)
        if (!loginVisible && session.token().isNotBlank()) {
            if (hasLocation()) startTracking()
            renderDashboard(); refresh()
        }
        map?.onResume()
    }
    override fun onStop() {
        if (LiveUnit.listener === liveListener) LiveUnit.listener = null
        handler.removeCallbacks(ticker); map?.onPause()
        if (!hasLocation()) DispatchAlert.stop()
        super.onStop()
    }
    override fun onDestroy() { map?.onDetach(); worker.shutdownNow(); super.onDestroy() }
    override fun onSaveInstanceState(outState: Bundle) { outState.putString("tab", tab); super.onSaveInstanceState(outState) }
    private fun dp(value: Int) = (value * resources.displayMetrics.density).toInt()
    private fun background(color: Int, radius: Float = 18f) = GradientDrawable().apply { setColor(color); cornerRadius = dp(radius.toInt()).toFloat() }
    private fun column(parent: LinearLayout, color: Int? = null): LinearLayout = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        if (color != null) { background = background(color); setPadding(dp(18), dp(18), dp(18), dp(18)) }
        parent.addView(this, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(14) })
    }
    private fun text(parent: LinearLayout, value: String, size: Float = 16f, color: Int = ink, bold: Boolean = false): TextView = TextView(this).apply {
        text = value; textSize = size; setTextColor(color)
        if (bold) setTypeface(null, Typeface.BOLD)
        setPadding(0, dp(4), 0, dp(6)); parent.addView(this)
    }
    private fun button(parent: LinearLayout, title: String, accent: Boolean = false, action: () -> Unit): Button = Button(this).apply {
        text = title; isAllCaps = false; textSize = 16f; minHeight = dp(56)
        setTextColor(if (accent) navy else ink); backgroundTintList = android.content.res.ColorStateList.valueOf(if (accent) teal else getColor(R.color.cad_button))
        parent.addView(this, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(6) }); setOnClickListener { action() }
    }
    private fun input(parent: LinearLayout, hintText: String, secret: Boolean = false): EditText = EditText(this).apply {
        hint = hintText; setTextColor(ink); setHintTextColor(muted); textSize = 17f
        setPadding(dp(12), dp(14), dp(12), dp(14)); minHeight = dp(56)
        inputType = if (secret) InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD else InputType.TYPE_CLASS_TEXT
        parent.addView(this, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(12) })
    }
    private fun shell(title: String) {
        map?.onPause(); map?.onDetach(); map = null; marker = null
        statusLine = null; syncLine = null; mapCaption = null
        root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setBackgroundColor(navy); setPadding(dp(20), dp(12), dp(20), dp(12)) }
        setContentView(root)
        ViewCompat.setOnApplyWindowInsetsListener(root) { view, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            view.setPadding(dp(20) + bars.left, dp(12) + bars.top, dp(20) + bars.right, dp(12) + bars.bottom); insets
        }
        ViewCompat.requestApplyInsets(root)
        val brand = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = android.view.Gravity.CENTER_VERTICAL }
        root.addView(brand, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(8) })
        brand.addView(ImageView(this).apply {
            setImageResource(R.drawable.ic_launcher_foreground)
            background = background(panel, 16f)
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        }, LinearLayout.LayoutParams(dp(64), dp(64)).apply { marginEnd = dp(12) })
        val wordmark = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        brand.addView(wordmark, LinearLayout.LayoutParams(-1, -2))
        text(wordmark, getString(R.string.brand_title), 18f, teal, true)
        text(wordmark, getString(R.string.brand_subtitle), 10f, muted, true)
        text(root, title, 29f, ink, true)
        connection = text(root, getString(R.string.header_default), 12f, muted)
        scroll = ScrollView(this).apply { isFillViewport = true }
        root.addView(scroll, LinearLayout.LayoutParams(-1, 0, 1f))
        content = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        scroll?.addView(content)
    }
    private fun login(message: String = "") {
        loginVisible = true; busy = false; rendered = ""; renderedTab = ""
        showOverLockScreen(false)
        shell(getString(R.string.login_title))
        val card = column(content, panel)
        text(card, getString(R.string.login_access), 22f, ink, true)
        text(card, getString(R.string.login_hint), 14f, muted)
        val username = input(card, getString(R.string.login_user)).apply { setText(session.username()) }
        val password = input(card, getString(R.string.login_pass), true)
        val error = text(card, message, 14f, getColor(R.color.cad_error))
        lateinit var submit: Button
        submit = button(card, getString(R.string.login_submit), true) {
            val user = username.text.toString().trim()
            val pass = password.text.toString()
            if (user.isBlank() || pass.isBlank()) { error.text = getString(R.string.login_empty); return@button }
            submit.isEnabled = false; error.text = getString(R.string.login_connecting)
            worker.execute {
                try {
                    val response = JSONObject(CadApi.request("/auth/login", method = "POST", body = JSONObject().put("username", user).put("password", pass)))
                    val token = response.getString("token")
                    require(token.isNotBlank()) { getString(R.string.login_no_token) }
                    val account = response.getJSONObject("user")
                    require(!account.isNull("unidad_id") && account.optString("unidad_id").isNotBlank()) { getString(R.string.login_no_unit) }
                    val unit = CadApi.myUnit(token)
                    if (!isDestroyed) {
                        session.save(token, unit.optString("codigo"), user)
                        handler.post {
                            if (!isDestroyed) {
                                SessionNotice.cancel(this)
                                LiveUnit.reset(); LiveUnit.publish(this, unit)
                                password.text.clear(); loginVisible = false; renderDashboard(true); requestTracking()
                            }
                        }
                    }
                } catch (failure: Exception) {
                    handler.post { submit.isEnabled = true; error.text = if (failure is ApiFailure && failure.status == 401) getString(R.string.login_bad_credentials) else describe(failure) }
                }
            }
        }
        text(content, getString(R.string.login_footer), 13f, muted)
    }
    private fun hasLocation() = ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED
    private fun hasFineLocation() = ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
    private fun requestTracking() {
        val needed = mutableListOf<String>()
        if (!hasLocation()) { needed += Manifest.permission.ACCESS_FINE_LOCATION; needed += Manifest.permission.ACCESS_COARSE_LOCATION }
        if (Build.VERSION.SDK_INT >= 33 && ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) needed += Manifest.permission.POST_NOTIFICATIONS
        if (needed.isEmpty()) startTracking() else permissions.launch(needed.toTypedArray())
    }
    private fun requestLocation() {
        val ask = { permissions.launch(arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION)) }
        if (shouldShowRequestPermissionRationale(Manifest.permission.ACCESS_FINE_LOCATION)) {
            AlertDialog.Builder(this).setTitle(getString(R.string.permiso_titulo)).setMessage(getString(R.string.permiso_rationale))
                .setNegativeButton(getString(R.string.ahora_no), null).setPositiveButton(getString(R.string.continuar)) { _, _ -> ask() }.show()
        } else ask()
    }
    private fun blockedDialog(open: () -> Unit) {
        AlertDialog.Builder(this).setTitle(getString(R.string.permiso_bloqueado_titulo)).setMessage(getString(R.string.permiso_bloqueado))
            .setNegativeButton(getString(R.string.ahora_no), null).setPositiveButton(getString(R.string.abrir_ajustes)) { _, _ -> open() }.show()
    }
    private fun appDetails() {
        try { startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, "package:$packageName".toUri())) } catch (_: android.content.ActivityNotFoundException) {}
    }
    private fun settings(action: String) {
        try { startActivity(Intent(action)) } catch (_: android.content.ActivityNotFoundException) { appDetails() }
    }
    private fun notificationSettings() {
        if (Build.VERSION.SDK_INT >= 26) try {
            startActivity(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, packageName)); return
        } catch (_: android.content.ActivityNotFoundException) {}
        appDetails()
    }
    private fun askNotifications() {
        if (Build.VERSION.SDK_INT >= 33 && ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED)
            permissions.launch(arrayOf(Manifest.permission.POST_NOTIFICATIONS)) else notificationSettings()
    }
    private fun startTracking() {
        if (hasLocation() && session.token().isNotBlank()) ContextCompat.startForegroundService(this, Intent(this, TrackingService::class.java))
        else { LiveUnit.gps = getString(R.string.gps_sin_permiso_pantalla); refresh() }
    }
    private fun pendingDispatch() = LiveUnit.unit?.let { UnitRules.pending(it, session.acceptedKey()) } == true
    private fun locked() = pendingDispatch() && Build.VERSION.SDK_INT >= 27 && getSystemService(KeyguardManager::class.java).isKeyguardLocked
    private fun showOverLockScreen(pending: Boolean) {
        if (Build.VERSION.SDK_INT >= 27) { setShowWhenLocked(pending); setTurnScreenOn(pending) }
    }
    private fun notices(): List<PhoneNotice> {
        val items = mutableListOf<PhoneNotice>()
        if (!hasLocation()) items += PhoneNotice("permiso", getString(R.string.notice_permiso), getString(R.string.notice_permiso_btn)) { requestLocation() }
        else if (!hasFineLocation()) items += PhoneNotice("aproximada", getString(R.string.notice_aproximada), getString(R.string.notice_aproximada_btn)) { requestLocation() }
        if (hasLocation() && !LocationManagerCompat.isLocationEnabled(getSystemService(LocationManager::class.java)))
            items += PhoneNotice("apagada", getString(R.string.notice_apagada), getString(R.string.notice_apagada_btn)) { settings(Settings.ACTION_LOCATION_SOURCE_SETTINGS) }
        if (!NotificationManagerCompat.from(this).areNotificationsEnabled())
            items += PhoneNotice("notificaciones", getString(R.string.notice_notificaciones), getString(R.string.notice_notificaciones_btn)) { askNotifications() }
        if (Build.VERSION.SDK_INT >= 34 && !getSystemService(NotificationManager::class.java).canUseFullScreenIntent())
            items += PhoneNotice("pantalla", getString(R.string.notice_pantalla), getString(R.string.notice_pantalla_btn)) {
                try { startActivity(Intent(Settings.ACTION_MANAGE_APP_USE_FULL_SCREEN_INTENT, "package:$packageName".toUri())) } catch (_: android.content.ActivityNotFoundException) { appDetails() }
            }
        if (!getSystemService(PowerManager::class.java).isIgnoringBatteryOptimizations(packageName))
            items += PhoneNotice("bateria", getString(R.string.notice_bateria), getString(R.string.notice_bateria_btn)) { settings(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS) }
        val expiry = session.expiryMillis()
        if (SessionRules.expiresSoon(expiry, System.currentTimeMillis()))
            items += PhoneNotice("sesion", getString(R.string.notice_sesion, SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date(expiry ?: 0L))))
        return items
    }
    private fun renderDashboard(force: Boolean = false) {
        if (loginVisible || isFinishing || isDestroyed) return
        val unit = LiveUnit.unit
        val signature = "${UnitRules.renderKey(unit)}|${LiveUnit.error}|${LiveUnit.banner}|$tab|$busy|${locked()}|${session.acceptedKey()}|${notices().joinToString(",") { it.key }}"
        if (!force && signature == rendered) { updateLive(); return }
        rendered = signature
        showOverLockScreen(pendingDispatch())
        val scrollY = if (tab == renderedTab) scroll?.scrollY ?: 0 else 0
        renderedTab = tab
        shell(unit?.optString("codigo")?.ifBlank { session.code() } ?: session.code())
        if (locked()) { lockedDispatch(unit!!); updateLive(); return }
        val items = notices()
        if (items.isNotEmpty()) {
            val card = column(content, panel)
            text(card, getString(R.string.avisos_title), 12f, muted, true)
            items.forEach { notice ->
                text(card, notice.text, 14f)
                notice.action?.let { action -> button(card, notice.label) { action() } }
            }
        }
        if (LiveUnit.error.isNotBlank()) text(content, getString(R.string.error_stale, LiveUnit.error), 14f, getColor(R.color.cad_error))
        if (LiveUnit.banner.isNotBlank()) {
            val banner = column(content, getColor(R.color.cad_warning_bg))
            text(banner, LiveUnit.banner, 18f, getColor(R.color.cad_warning), true)
            if (unit == null || !UnitRules.pending(unit, session.acceptedKey())) button(banner, getString(R.string.banner_ok)) { LiveUnit.banner = ""; renderDashboard(true) }
        }
        val status = column(content, panel)
        text(status, getString(R.string.estado_operativo), 12f, muted, true)
        text(status, label(unit?.optString("estado") ?: getString(R.string.estado_conectando)), 24f, teal, true)
        statusLine = text(status, "", 13f, muted)
        syncLine = text(status, "", 12f, muted)
        if (unit != null) {
            dispatchResponse(unit)
            when (tab) { "Inicio" -> home(unit); "Incidente" -> incident(unit); else -> history(unit) }
        } else text(content, getString(R.string.buscando_unidad), 18f)
        val nav = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        root.addView(nav)
        listOf("Inicio" to R.string.tab_inicio, "Incidente" to R.string.tab_incidente, "Historial" to R.string.tab_historial).forEach { (name, label) ->
            val item = TextView(this).apply {
                text = getString(label); textSize = 14f; gravity = android.view.Gravity.CENTER; minHeight = dp(52)
                setTextColor(if (tab == name) teal else muted); setTypeface(null, if (tab == name) Typeface.BOLD else Typeface.NORMAL)
                setOnClickListener { tab = name; renderDashboard(true) }
            }
            nav.addView(item, LinearLayout.LayoutParams(0, -2, 1f))
        }
        button(content, getString(R.string.actualizar)) { refresh() }.isEnabled = !busy
        button(content, getString(R.string.cerrar_turno)) {
            AlertDialog.Builder(this).setTitle(getString(R.string.cerrar_turno_titulo)).setMessage(getString(R.string.cerrar_turno_msg))
                .setNegativeButton(getString(R.string.cancelar), null).setPositiveButton(getString(R.string.cerrar_sesion)) { _, _ ->
                    stopService(Intent(this, TrackingService::class.java)); SessionNotice.cancel(this); session.clear(); LiveUnit.reset(); login()
                }.show()
        }
        scroll?.post { scroll?.scrollTo(0, scrollY) }
        updateLive()
    }
    private fun updateLive() {
        connection.text = getString(R.string.connection_status, getString(if (LiveUnit.connected) R.string.conn_live else R.string.conn_fallback), session.username())
        statusLine?.text = getString(R.string.status_line, LiveUnit.unit?.optString("tipo")?.let(::label).orEmpty(), LiveUnit.gps.ifBlank { getString(R.string.gps_sin_iniciar) })
        syncLine?.text = if (LiveUnit.updated > 0) getString(R.string.ultima_sync, SimpleDateFormat("HH:mm:ss", Locale.getDefault()).format(Date(LiveUnit.updated))) else ""
        val coordinates = LiveUnit.unit?.let(UnitRules::coordinates)
        if (coordinates != null && marker != null) {
            val (lat, lon) = coordinates
            marker?.position = GeoPoint(lat, lon)
            map?.controller?.setCenter(GeoPoint(lat, lon))
            map?.invalidate()
            mapCaption?.text = getString(R.string.map_caption, "$lat", "$lon")
        }
    }
    private fun lockedDispatch(unit: JSONObject) {
        val detail = unit.optJSONObject("incidente_detalle")
        val card = column(content, getColor(R.color.cad_warning_bg))
        text(card, getString(R.string.despacho_pendiente), 18f, getColor(R.color.cad_warning), true)
        text(card, getString(R.string.folio_prioridad, detail?.optString("folio").orEmpty(), detail?.optString("prioridad").orEmpty()), 20f, ink, true)
        text(card, label(detail?.optString("tipo_incidente").orEmpty()))
        text(card, getString(R.string.despacho_locked_hint), 14f, muted)
        button(card, getString(R.string.despacho_locked_btn), true) {
            val keyguard = getSystemService(KeyguardManager::class.java)
            if (Build.VERSION.SDK_INT >= 27 && keyguard.isKeyguardLocked) {
                keyguard.requestDismissKeyguard(this, object : KeyguardManager.KeyguardDismissCallback() {
                    override fun onDismissSucceeded() { renderDashboard(true) }
                    override fun onDismissError() { renderDashboard(true) }
                    override fun onDismissCancelled() { renderDashboard(true) }
                })
            } else renderDashboard(true)
        }
    }
    private fun dispatchResponse(unit: JSONObject) {
        if (!UnitRules.pending(unit, session.acceptedKey())) return
        val detail = unit.optJSONObject("incidente_detalle") ?: return
        val card = column(content, getColor(R.color.cad_warning_bg))
        text(card, getString(R.string.despacho_pendiente), 18f, getColor(R.color.cad_warning), true)
        text(card, getString(R.string.folio_prioridad, detail.optString("folio"), detail.optString("prioridad")), 20f, ink, true)
        text(card, getString(R.string.despacho_detalle, label(detail.optString("tipo_incidente")), detail.optString("direccion"), detail.optString("municipio")))
        text(card, getString(R.string.despacho_ciudadano, detail.optString("ciudadano"), detail.optString("telefono")), 14f, muted)
        button(card, getString(R.string.aceptar_despacho), true) { respond(unit, true) }.isEnabled = !busy && LiveUnit.error.isBlank()
        button(card, getString(R.string.rechazar_despacho)) {
            AlertDialog.Builder(this).setTitle(getString(R.string.rechazar_titulo)).setMessage(getString(R.string.rechazar_msg))
                .setNegativeButton(getString(R.string.cancelar), null).setPositiveButton(getString(R.string.rechazar)) { _, _ -> respond(unit, false) }.show()
        }.isEnabled = !busy && LiveUnit.error.isBlank()
    }
    private fun respond(unit: JSONObject, accept: Boolean) {
        val key = UnitRules.dispatchKey(unit)
        if (key != LiveUnit.unit?.let(UnitRules::dispatchKey)) { refresh(); return }
        mutate("/units/me/respond", "POST", JSONObject().put("accept", accept), response = true, persist = { session.acceptDispatch(key) }) { success ->
            if (success) {
                DispatchAlert.stop()
                LiveUnit.banner = getString(if (accept) R.string.despacho_aceptado else R.string.despacho_rechazado)
                renderDashboard(true)
            }
        }
    }
    private fun stateButtons(unit: JSONObject) {
        if (IncidentRules.isTerminal(unit.optJSONObject("incidente_detalle")?.optString("estado").orEmpty())) {
            text(content, getString(R.string.incidente_finalizado), 15f, muted)
            return
        }
        val pending = UnitRules.pending(unit, session.acceptedKey())
        if (pending) { text(content, getString(R.string.responde_despacho), 14f, muted); return }
        text(content, getString(R.string.actualizar_estado), 18f, ink, true)
        UnitRules.states(unit.optJSONObject("incidente_detalle") != null, pending).forEach { state ->
            button(content, label(state), state == "EN_CAMINO" || state == "DISPONIBLE") {
                AlertDialog.Builder(this).setTitle(getString(R.string.cambiar_estado_titulo, label(state))).setMessage(getString(R.string.cambiar_estado_msg))
                    .setNegativeButton(getString(R.string.cancelar), null).setPositiveButton(getString(R.string.confirmar)) { _, _ -> mutate("/units/me/status", "POST", JSONObject().put("status", state)) }.show()
            }.isEnabled = !busy && state != unit.optString("estado") && LiveUnit.error.isBlank()
        }
        if (unit.optJSONObject("incidente_detalle") != null && incidentId(unit) != null) {
            text(content, getString(R.string.cierre_atencion), 18f, ink, true)
            text(content, getString(R.string.cierre_msg), 13f, muted)
            button(content, getString(R.string.finalizar_incidente)) { completeIncident(unit) }.isEnabled = !busy && canComplete(unit) && LiveUnit.error.isBlank()
        }
    }
    private fun home(unit: JSONObject) {
        val detail = unit.optJSONObject("incidente_detalle")
        val card = column(content, panel)
        text(card, getString(if (detail == null) R.string.sin_despacho else R.string.despacho_asignado), 20f, ink, true)
        text(card, detail?.optString("folio") ?: getString(R.string.en_espera), 16f, muted)
        if (detail != null) button(card, getString(R.string.ver_incidente), true) { tab = "Incidente"; renderDashboard(true) }
        stateButtons(unit)
        val coordinates = UnitRules.coordinates(unit)
        text(content, getString(R.string.ubicacion_cad), 18f, ink, true)
        if (coordinates != null) {
            val (lat, lon) = coordinates
            map = MapView(this).apply {
                setTileSource(TileSourceFactory.MAPNIK); setMultiTouchControls(true)
                controller.setZoom(16.0); controller.setCenter(GeoPoint(lat, lon))
                marker = Marker(this).apply { position = GeoPoint(lat, lon); title = session.code(); setAnchor(Marker.ANCHOR_CENTER, Marker.ANCHOR_BOTTOM) }
                overlays.add(marker)
            }
            content.addView(map, LinearLayout.LayoutParams(-1, dp(230))); map?.onResume()
            mapCaption = text(content, getString(R.string.map_caption, "$lat", "$lon"), 11f, muted)
        } else text(content, getString(R.string.sin_coordenadas), 14f, muted)
    }
    private fun incident(unit: JSONObject) {
        val detail = unit.optJSONObject("incidente_detalle")
        if (detail == null) { text(content, getString(R.string.sin_incidente), 22f, ink, true); return }
        val card = column(content, panel)
        text(card, detail.optString("folio"), 22f, ink, true)
        text(card, getString(R.string.prioridad_fmt, label(detail.optString("prioridad"))), 15f, getColor(R.color.cad_priority), true)
        listOf("tipo_incidente" to R.string.label_tipo, "descripcion" to R.string.label_descripcion, "direccion" to R.string.label_direccion,
            "municipio" to R.string.label_municipio, "ciudadano" to R.string.label_ciudadano, "telefono" to R.string.label_telefono,
            "estado" to R.string.label_estado_incidente).forEach { (field, title) ->
            text(card, getString(title), 11f, muted, true); text(card, detail.optString(field).takeUnless { it == "null" || it.isBlank() } ?: getString(R.string.no_informado))
        }
        val phone = detail.optString("telefono").filter { it.isDigit() || it == '+' }
        if (phone.isNotBlank()) button(content, getString(R.string.llamar_ciudadano)) { open(Uri.fromParts("tel", phone, null), Intent.ACTION_DIAL) }
        val address = listOf(detail.optString("direccion"), detail.optString("municipio")).filter { it.isNotBlank() && it != "null" }.joinToString(", ")
        if (address.isNotBlank()) button(content, getString(R.string.como_llegar), true) { open("geo:0,0?q=${Uri.encode(address)}".toUri()) }
        val id = incidentId(unit)
        if (id != null) button(content, getString(R.string.agregar_nota)) { fieldNote(id) }.isEnabled = !busy
        stateButtons(unit)
        text(content, getString(R.string.consola_libera), 13f, muted)
    }
    private fun incidentId(unit: JSONObject) = unit.optString("incidente_id").takeUnless { it.isBlank() || it == "null" }
    private fun fieldNote(id: String) {
        val form = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(20), dp(8), dp(20), dp(8)) }
        val field = EditText(this).apply { hint = getString(R.string.nota_hint); minLines = 3; maxLines = 8; inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE }
        form.addView(field)
        val errorText = text(form, "", 14f, getColor(R.color.cad_error))
        val dialog = AlertDialog.Builder(this).setTitle(getString(R.string.nota_titulo)).setView(form)
            .setNegativeButton(getString(R.string.cancelar), null).setPositiveButton(getString(R.string.enviar), null).create()
        dialog.setOnShowListener {
            val send = dialog.getButton(AlertDialog.BUTTON_POSITIVE)
            send.setOnClickListener {
                if (busy) return@setOnClickListener
                val note = field.text.toString().trim()
                if (note.isBlank()) { field.error = getString(R.string.nota_vacia); return@setOnClickListener }
                if (LiveUnit.unit?.let(::incidentId) != id) {
                    errorText.text = getString(R.string.nota_asignacion_cambio)
                    return@setOnClickListener
                }
                send.isEnabled = false; errorText.text = getString(R.string.enviando)
                dialog.setCancelable(false); dialog.getButton(AlertDialog.BUTTON_NEGATIVE).isEnabled = false
                mutate("/incidents/$id/notes", "POST", JSONObject(IncidentRules.notePayload(note)),
                    successMessage = getString(R.string.nota_guardada), onError = { error ->
                        if (error is ApiFailure && error.status == 401) dialog.dismiss()
                        else errorText.text = if (error is ApiFailure) describe(error) else getString(R.string.nota_error)
                    }) { success ->
                    if (success) dialog.dismiss() else {
                        send.isEnabled = true; dialog.setCancelable(true)
                        dialog.getButton(AlertDialog.BUTTON_NEGATIVE).isEnabled = true
                    }
                }
            }
        }
        dialog.show()
    }
    private fun canComplete(unit: JSONObject) = IncidentRules.canComplete(
        unit.optJSONObject("incidente_detalle") != null && incidentId(unit) != null,
        unit.optString("estado"), unit.optJSONObject("incidente_detalle")?.optString("estado").orEmpty(),
        UnitRules.pending(unit, session.acceptedKey())
    )
    private fun completeIncident(unit: JSONObject) {
        val id = incidentId(unit) ?: return
        AlertDialog.Builder(this).setTitle(getString(R.string.finalizar_titulo))
            .setMessage(getString(R.string.finalizar_msg, unit.optJSONObject("incidente_detalle")?.optString("folio").orEmpty()))
            .setNegativeButton(getString(R.string.cancelar), null).setPositiveButton(getString(R.string.finalizar_incidente)) { _, _ ->
                val current = LiveUnit.unit
                if (current == null || incidentId(current) != id || !canComplete(current)) {
                    Toast.makeText(this, getString(R.string.incidente_cambio), Toast.LENGTH_LONG).show()
                    refresh()
                } else mutate("/incidents/$id/status", "PATCH", JSONObject(IncidentRules.completionPayload()), successMessage = getString(R.string.incidente_resuelto))
            }.show()
    }
    private fun history(unit: JSONObject) {
        text(content, getString(R.string.historial_titulo), 22f, ink, true)
        val entries = unit.optJSONArray("historial_asignaciones")
        if (entries == null || entries.length() == 0) text(content, getString(R.string.historial_vacio), 15f, muted)
        else for (i in entries.length() - 1 downTo 0) {
            val entry = entries.optJSONObject(i) ?: continue
            val card = column(content, panel)
            text(card, entry.optString("folio"), 18f, ink, true)
            text(card, entry.optString("fecha"), 13f, muted)
            text(card, label(entry.optString("resultado")), 15f, teal)
        }
    }
    private fun label(value: String) = value.replace('_', ' ').lowercase().replaceFirstChar { it.uppercase() }
    private fun open(uri: Uri, action: String = Intent.ACTION_VIEW) {
        try { startActivity(Intent(action, uri)) } catch (_: android.content.ActivityNotFoundException) { Toast.makeText(this, getString(R.string.sin_app), Toast.LENGTH_LONG).show() }
    }
    private fun refresh() {
        if (busy || session.token().isBlank()) return
        val token = session.token()
        worker.execute {
            try {
                val unit = CadApi.myUnit(token)
                handler.post { if (!isDestroyed && session.token() == token) { LiveUnit.publish(this, unit); renderDashboard() } }
            } catch (failure: Exception) { handler.post { if (session.token() == token) failure(failure) } }
        }
    }
    private fun mutate(path: String, method: String, body: JSONObject, response: Boolean = false,
        persist: (() -> Unit)? = null, successMessage: String = getString(R.string.enviado_consola),
        onError: ((Exception) -> Unit)? = null, done: (Boolean) -> Unit = {}) {
        if (busy || session.token().isBlank()) return
        busy = true
        val token = session.token()
        val dispatchKey = LiveUnit.unit?.let(UnitRules::dispatchKey).orEmpty()
        renderDashboard(true)
        worker.execute {
            try {
                val result = CadApi.request(path, token, method, body)
                if (response) require(JSONObject(result).optBoolean("success")) { getString(R.string.respuesta_no_confirmada) }
                persist?.invoke()
                val refreshed = runCatching { CadApi.myUnit(token) }
                handler.post {
                    if (!isDestroyed && session.token() == token) {
                        busy = false
                        done(true)
                        Toast.makeText(this, successMessage, Toast.LENGTH_LONG).show()
                        refreshed.onSuccess { LiveUnit.publish(this, it); renderDashboard(true) }.onFailure {
                            if (it is ApiFailure && it.status == 401) failure(it)
                            else {
                                LiveUnit.error = getString(R.string.operacion_guardada)
                                renderDashboard(true)
                            }
                        }
                    }
                }
            } catch (error: Exception) {
                val fresh = if (response && error is ApiFailure && error.status == 409) runCatching { CadApi.myUnit(token) }.getOrNull() else null
                if (fresh != null && UnitRules.alreadyAnswered(fresh, dispatchKey, (error as? ApiFailure)?.serverMessage)) session.acceptDispatch(dispatchKey)
                handler.post {
                    if (!isDestroyed && session.token() == token) {
                        busy = false
                        if (fresh != null) LiveUnit.publish(this, fresh)
                        done(false)
                        if (onError == null || error is ApiFailure && error.status == 401) failure(error)
                        onError?.invoke(error)
                        renderDashboard()
                        if (fresh != null) { LiveUnit.error = ""; renderDashboard(true) }
                    }
                }
            }
        }
    }
    private fun failure(error: Exception) {
        if (error is ApiFailure && error.status == 401) {
            stopService(Intent(this, TrackingService::class.java)); session.clear(); LiveUnit.reset(); login(getString(R.string.session_expired_login))
        } else {
            LiveUnit.error = describe(error)
            Toast.makeText(this, LiveUnit.error, Toast.LENGTH_LONG).show(); renderDashboard()
        }
    }
}
