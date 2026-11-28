package mares.practica.phone_unidades_911

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.InputType
import android.view.View
import android.widget.*
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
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

class MainActivity : AppCompatActivity() {
    private lateinit var session: SessionStore
    private lateinit var root: LinearLayout
    private lateinit var content: LinearLayout
    private lateinit var connection: TextView
    private val worker = Executors.newSingleThreadExecutor()
    private val handler = Handler(Looper.getMainLooper())
    private var map: MapView? = null
    private var tab = "Inicio"
    private var busy = false
    private var loginVisible = false
    private var rendered = ""
    private val ink = Color.rgb(230, 238, 248)
    private val muted = Color.rgb(157, 176, 199)
    private val navy = Color.rgb(10, 18, 31)
    private val panel = Color.rgb(20, 33, 51)
    private val teal = Color.rgb(44, 209, 177)
    private val permissions = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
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
        Configuration.getInstance().userAgentValue = "$packageName/1.0"
        tab = savedInstanceState?.getString("tab") ?: "Inicio"
        if (session.token().isBlank()) login() else { renderDashboard(true); requestTracking() }
    }
    override fun onStart() {
        super.onStart()
        LiveUnit.listener = {
            if (session.token().isBlank()) {
                if (!loginVisible) login("Tu sesión venció. Inicia sesión nuevamente.")
            } else if (!loginVisible) renderDashboard()
        }
        handler.post(ticker)
        if (!loginVisible && session.token().isNotBlank()) { renderDashboard(); refresh() }
        map?.onResume()
    }
    override fun onStop() {
        LiveUnit.listener = null; handler.removeCallbacks(ticker); map?.onPause()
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
        setTextColor(if (accent) navy else ink); backgroundTintList = android.content.res.ColorStateList.valueOf(if (accent) teal else Color.rgb(35, 53, 76))
        parent.addView(this, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(6) }); setOnClickListener { action() }
    }
    private fun input(parent: LinearLayout, hintText: String, secret: Boolean = false): EditText = EditText(this).apply {
        hint = hintText; setTextColor(ink); setHintTextColor(muted); textSize = 17f
        setPadding(dp(12), dp(14), dp(12), dp(14)); minHeight = dp(56)
        inputType = if (secret) InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD else InputType.TYPE_CLASS_TEXT
        parent.addView(this, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(12) })
    }
    private fun shell(title: String) {
        map?.onPause(); map?.onDetach(); map = null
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
        text(wordmark, "911 UNIDADES", 18f, teal, true)
        text(wordmark, "OPERACIÓN EN CAMPO", 10f, muted, true)
        text(root, title, 29f, ink, true)
        connection = text(root, "Centro de atención y despacho", 12f, muted)
        val scroll = ScrollView(this).apply { isFillViewport = true }
        root.addView(scroll, LinearLayout.LayoutParams(-1, 0, 1f))
        content = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        scroll.addView(content)
    }
    private fun login(message: String = "") {
        loginVisible = true; busy = false; rendered = ""
        shell("Tu unidad.\nSiempre conectada.")
        val card = column(content, panel)
        text(card, "Acceso operativo", 22f, ink, true)
        text(card, "Usa tu cuenta individual. La consola vincula automáticamente tu unidad.", 14f, muted)
        val username = input(card, "Usuario").apply { setText(session.username()) }
        val password = input(card, "Contraseña", true)
        val error = text(card, message, 14f, Color.rgb(255, 166, 150))
        lateinit var submit: Button
        submit = button(card, "Iniciar turno", true) {
            val user = username.text.toString().trim()
            val pass = password.text.toString()
            if (user.isBlank() || pass.isBlank()) { error.text = "Escribe usuario y contraseña."; return@button }
            submit.isEnabled = false; error.text = "Conectando de forma segura…"
            worker.execute {
                try {
                    val response = JSONObject(CadApi.request("/auth/login", method = "POST", body = JSONObject().put("username", user).put("password", pass)))
                    val token = response.getString("token")
                    require(token.isNotBlank()) { "El servidor no devolvió un token válido." }
                    val account = response.getJSONObject("user")
                    require(!account.isNull("unidad_id") && account.optString("unidad_id").isNotBlank()) {
                        "Esta cuenta no tiene unidad asignada. Un administrador debe vincularla desde la consola."
                    }
                    val unit = CadApi.myUnit(token)
                    if (!isDestroyed) {
                        session.save(token, unit.optString("codigo"), user)
                        handler.post {
                            if (!isDestroyed) {
                                LiveUnit.reset(); LiveUnit.publish(this, unit)
                                password.text.clear(); loginVisible = false; renderDashboard(true); requestTracking()
                            }
                        }
                    }
                } catch (failure: Exception) {
                    handler.post { submit.isEnabled = true; error.text = if (failure is ApiFailure && failure.status == 401) "Usuario o contraseña incorrectos." else failure.message ?: "No fue posible conectar." }
                }
            }
        }
        text(content, "Conexión cifrada · Sin telefonía ni SIP\nEl despacho y la liberación se controlan desde la consola.", 13f, muted)
    }
    private fun hasLocation() = ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED
    private fun requestTracking() {
        val needed = mutableListOf<String>()
        if (!hasLocation()) { needed += Manifest.permission.ACCESS_FINE_LOCATION; needed += Manifest.permission.ACCESS_COARSE_LOCATION }
        if (Build.VERSION.SDK_INT >= 33 && ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) needed += Manifest.permission.POST_NOTIFICATIONS
        if (needed.isEmpty()) startTracking() else permissions.launch(needed.toTypedArray())
    }
    private fun startTracking() {
        if (hasLocation() && session.token().isNotBlank()) ContextCompat.startForegroundService(this, Intent(this, TrackingService::class.java))
        else { LiveUnit.gps = "Sin permiso GPS · solo actualización en pantalla"; refresh() }
    }
    private fun renderDashboard(force: Boolean = false) {
        if (loginVisible || isFinishing || isDestroyed) return
        val unit = LiveUnit.unit
        val signature = "${unit}|${LiveUnit.error}|${LiveUnit.connected}|${LiveUnit.gps}|${LiveUnit.banner}|$tab|$busy"
        if (!force && signature == rendered) return
        rendered = signature
        shell(unit?.optString("codigo")?.ifBlank { session.code() } ?: session.code())
        connection.text = "${if (LiveUnit.connected) "● En vivo" else "● Respaldo cada 15 s"} · ${session.username()}" 
        if (LiveUnit.error.isNotBlank()) text(content, LiveUnit.error + "\nLos datos mostrados pueden estar desactualizados.", 14f, Color.rgb(255, 166, 150))
        if (LiveUnit.banner.isNotBlank()) {
            val banner = column(content, Color.rgb(70, 47, 24))
            text(banner, LiveUnit.banner, 18f, Color.rgb(255, 211, 128), true)
            if (unit == null || !UnitRules.pending(unit, session.acceptedKey())) button(banner, "Entendido") { LiveUnit.banner = ""; renderDashboard(true) }
        }
        val status = column(content, panel)
        text(status, "ESTADO OPERATIVO", 12f, muted, true)
        text(status, label(unit?.optString("estado") ?: "CONECTANDO"), 24f, teal, true)
        text(status, "${unit?.optString("tipo")?.let(::label).orEmpty()} · ${LiveUnit.gps}", 13f, muted)
        if (LiveUnit.updated > 0) text(status, "Última sincronización ${SimpleDateFormat("HH:mm:ss", Locale.getDefault()).format(Date(LiveUnit.updated))}", 12f, muted)
        if (!hasLocation()) button(status, "Activar ubicación") { requestTracking() }
        if (unit != null) {
            dispatchResponse(unit)
            when (tab) { "Inicio" -> home(unit); "Incidente" -> incident(unit); else -> history(unit) }
        } else text(content, "Buscando tu unidad…", 18f)
        val nav = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        root.addView(nav)
        listOf("Inicio", "Incidente", "Historial").forEach { name ->
            val item = TextView(this).apply {
                text = name; textSize = 14f; gravity = android.view.Gravity.CENTER; minHeight = dp(52)
                setTextColor(if (tab == name) teal else muted); setTypeface(null, if (tab == name) Typeface.BOLD else Typeface.NORMAL)
                setOnClickListener { tab = name; renderDashboard(true) }
            }
            nav.addView(item, LinearLayout.LayoutParams(0, -2, 1f))
        }
        button(content, "Actualizar") { refresh() }.isEnabled = !busy
        button(content, "Cerrar turno y detener GPS") {
            AlertDialog.Builder(this).setTitle("¿Cerrar turno?").setMessage("Se detendrá el GPS de este teléfono. Esto no cambia el estado ni libera la unidad en la consola.")
                .setNegativeButton("Cancelar", null).setPositiveButton("Cerrar sesión") { _, _ ->
                    stopService(Intent(this, TrackingService::class.java)); session.clear(); LiveUnit.reset(); login()
                }.show()
        }
    }
    private fun dispatchResponse(unit: JSONObject) {
        if (!UnitRules.pending(unit, session.acceptedKey())) return
        val detail = unit.optJSONObject("incidente_detalle") ?: return
        val card = column(content, Color.rgb(70, 47, 24))
        text(card, "DESPACHO PENDIENTE", 18f, Color.rgb(255, 211, 128), true)
        text(card, "${detail.optString("folio")} · ${detail.optString("prioridad")}", 20f, ink, true)
        text(card, "${label(detail.optString("tipo_incidente"))}\n${detail.optString("direccion")}\n${detail.optString("municipio")}")
        text(card, "Ciudadano: ${detail.optString("ciudadano")}\nTeléfono: ${detail.optString("telefono")}", 14f, muted)
        button(card, "ACEPTAR DESPACHO", true) { respond(unit, true) }.isEnabled = !busy && LiveUnit.error.isBlank()
        button(card, "RECHAZAR DESPACHO") {
            AlertDialog.Builder(this).setTitle("¿Rechazar despacho?").setMessage("La consola podrá reasignarlo y tu unidad volverá a disponible.")
                .setNegativeButton("Cancelar", null).setPositiveButton("Rechazar") { _, _ -> respond(unit, false) }.show()
        }.isEnabled = !busy && LiveUnit.error.isBlank()
    }
    private fun respond(unit: JSONObject, accept: Boolean) {
        val key = UnitRules.dispatchKey(unit)
        if (key != LiveUnit.unit?.let(UnitRules::dispatchKey)) { refresh(); return }
        mutate("/units/me/respond", "POST", JSONObject().put("accept", accept), response = true) { success ->
            if (success) {
                session.acceptDispatch(key)
                DispatchAlert.stop()
                LiveUnit.banner = if (accept) "Despacho aceptado" else "Despacho rechazado"
                renderDashboard(true)
            }
        }
    }
    private fun stateButtons(unit: JSONObject) {
        if (IncidentRules.isTerminal(unit.optJSONObject("incidente_detalle")?.optString("estado").orEmpty())) {
            text(content, "Incidente finalizado. La consola debe confirmar la liberación de la unidad.", 15f, muted)
            return
        }
        val pending = UnitRules.pending(unit, session.acceptedKey())
        if (pending) { text(content, "Responde al despacho antes de cambiar el estado.", 14f, muted); return }
        text(content, "Actualizar estado", 18f, ink, true)
        UnitRules.states(unit.optJSONObject("incidente_detalle") != null, pending).forEach { state ->
            button(content, label(state), state == "EN_CAMINO" || state == "DISPONIBLE") {
                AlertDialog.Builder(this).setTitle("¿Cambiar a ${label(state)}?").setMessage("El cambio se enviará a la consola y quedará auditado con tu usuario.")
                    .setNegativeButton("Cancelar", null).setPositiveButton("Confirmar") { _, _ -> mutate("/units/me/status", "POST", JSONObject().put("status", state)) }.show()
            }.isEnabled = !busy && state != unit.optString("estado") && LiveUnit.error.isBlank()
        }
        if (unit.optJSONObject("incidente_detalle") != null && incidentId(unit) != null) {
            text(content, "Cierre de atención", 18f, ink, true)
            text(content, "Finaliza el incidente completo. No equivale a liberar únicamente esta unidad. Disponible al estar EN SITIO.", 13f, muted)
            button(content, "Finalizar incidente") { completeIncident(unit) }.isEnabled = !busy && canComplete(unit) && LiveUnit.error.isBlank()
        }
    }
    private fun home(unit: JSONObject) {
        val detail = unit.optJSONObject("incidente_detalle")
        val card = column(content, panel)
        text(card, if (detail == null) "Sin despacho activo" else "Despacho asignado", 20f, ink, true)
        text(card, detail?.optString("folio") ?: "En espera de la consola de despacho", 16f, muted)
        if (detail != null) button(card, "Ver incidente", true) { tab = "Incidente"; renderDashboard(true) }
        stateButtons(unit)
        val lat = unit.optDouble("latitud", Double.NaN)
        val lon = unit.optDouble("longitud", Double.NaN)
        text(content, "Ubicación reportada al CAD", 18f, ink, true)
        if (lat.isFinite() && lon.isFinite() && lat in -90.0..90.0 && lon in -180.0..180.0) {
            map = MapView(this).apply {
                setTileSource(TileSourceFactory.MAPNIK); setMultiTouchControls(true)
                controller.setZoom(16.0); controller.setCenter(GeoPoint(lat, lon))
                overlays.add(Marker(this).apply { position = GeoPoint(lat, lon); title = session.code(); setAnchor(Marker.ANCHOR_CENTER, Marker.ANCHOR_BOTTOM) })
            }
            content.addView(map, LinearLayout.LayoutParams(-1, dp(230))); map?.onResume()
            text(content, "© OpenStreetMap contributors · $lat, $lon", 11f, muted)
        } else text(content, "La unidad aún no tiene coordenadas reportadas.", 14f, muted)
    }
    private fun incident(unit: JSONObject) {
        val detail = unit.optJSONObject("incidente_detalle")
        if (detail == null) { text(content, "Sin incidente asignado", 22f, ink, true); return }
        val card = column(content, panel)
        text(card, detail.optString("folio"), 22f, ink, true)
        text(card, "PRIORIDAD ${label(detail.optString("prioridad"))}", 15f, Color.rgb(255, 192, 115), true)
        listOf("tipo_incidente" to "Tipo", "descripcion" to "Descripción", "direccion" to "Dirección", "municipio" to "Municipio", "ciudadano" to "Ciudadano", "telefono" to "Teléfono", "estado" to "Estado del incidente").forEach { (field, title) ->
            text(card, title.uppercase(), 11f, muted, true); text(card, detail.optString(field).takeUnless { it == "null" || it.isBlank() } ?: "No informado")
        }
        val phone = detail.optString("telefono").filter { it.isDigit() || it == '+' }
        if (phone.isNotBlank()) button(content, "Llamar al ciudadano") { open(Uri.fromParts("tel", phone, null), Intent.ACTION_DIAL) }
        val address = listOf(detail.optString("direccion"), detail.optString("municipio")).filter { it.isNotBlank() && it != "null" }.joinToString(", ")
        if (address.isNotBlank()) button(content, "Cómo llegar", true) { open(Uri.parse("geo:0,0?q=${Uri.encode(address)}")) }
        val id = incidentId(unit)
        if (id != null) button(content, "Agregar nota de campo") { fieldNote(id) }.isEnabled = !busy
        stateButtons(unit)
        text(content, "La consola libera la asignación al terminar el servicio.", 13f, muted)
    }
    private fun incidentId(unit: JSONObject) = unit.optString("incidente_id").takeUnless { it.isBlank() || it == "null" }
    private fun fieldNote(id: String) {
        val form = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(20), dp(8), dp(20), dp(8)) }
        val field = EditText(this).apply { hint = "Observaciones desde el sitio"; minLines = 3; maxLines = 8; inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE }
        form.addView(field)
        val errorText = text(form, "", 14f, Color.rgb(220, 70, 50))
        val dialog = AlertDialog.Builder(this).setTitle("Nota de campo").setView(form).setNegativeButton("Cancelar", null).setPositiveButton("Enviar", null).create()
        dialog.setOnShowListener {
            val send = dialog.getButton(AlertDialog.BUTTON_POSITIVE)
            send.setOnClickListener {
                if (busy) return@setOnClickListener
                val note = field.text.toString().trim()
                if (note.isBlank()) { field.error = "Escribe una nota"; return@setOnClickListener }
                if (LiveUnit.unit?.let(::incidentId) != id) {
                    errorText.text = "La asignación cambió. Cierra esta nota y revisa el incidente actual."
                    return@setOnClickListener
                }
                send.isEnabled = false; errorText.text = "Enviando…"
                dialog.setCancelable(false); dialog.getButton(AlertDialog.BUTTON_NEGATIVE).isEnabled = false
                mutate("/incidents/$id/notes", "POST", JSONObject(IncidentRules.notePayload(note)),
                    successMessage = "Nota guardada en la bitácora", onError = { error ->
                        if (error is ApiFailure && error.status == 401) dialog.dismiss()
                        else errorText.text = error.message ?: "No se confirmó el envío. Revisa la bitácora antes de reintentar."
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
        AlertDialog.Builder(this).setTitle("¿Finalizar el incidente?")
            .setMessage("Se marcará como RESUELTO el incidente ${unit.optJSONObject("incidente_detalle")?.optString("folio").orEmpty()} completo, no solo la participación de tu unidad. Confirma que la atención terminó y que estás autorizado para cerrarlo. La liberación de la unidad depende de la consola o del backend.")
            .setNegativeButton("Cancelar", null).setPositiveButton("Finalizar incidente") { _, _ ->
                val current = LiveUnit.unit
                if (current == null || incidentId(current) != id || !canComplete(current)) {
                    Toast.makeText(this, "El incidente o su estado cambió. Actualiza antes de finalizar.", Toast.LENGTH_LONG).show()
                    refresh()
                } else mutate("/incidents/$id/status", "PATCH", JSONObject(IncidentRules.completionPayload()), successMessage = "Incidente marcado como resuelto")
            }.show()
    }
    private fun history(unit: JSONObject) {
        text(content, "Historial de asignaciones", 22f, ink, true)
        val entries = unit.optJSONArray("historial_asignaciones")
        if (entries == null || entries.length() == 0) text(content, "Aún no hay asignaciones registradas.", 15f, muted)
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
        try { startActivity(Intent(action, uri)) } catch (_: android.content.ActivityNotFoundException) { Toast.makeText(this, "No hay una aplicación compatible instalada.", Toast.LENGTH_LONG).show() }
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
        successMessage: String = "Enviado a la consola", onError: ((Exception) -> Unit)? = null, done: (Boolean) -> Unit = {}) {
        if (busy || session.token().isBlank()) return
        busy = true
        val token = session.token()
        val dispatchKey = LiveUnit.unit?.let(UnitRules::dispatchKey).orEmpty()
        renderDashboard(true)
        worker.execute {
            try {
                val result = CadApi.request(path, token, method, body)
                if (response) require(JSONObject(result).optBoolean("success")) { "El servidor no confirmó la respuesta al despacho." }
                val refreshed = runCatching { CadApi.myUnit(token) }
                handler.post {
                    if (!isDestroyed && session.token() == token) {
                        busy = false
                        done(true)
                        Toast.makeText(this, successMessage, Toast.LENGTH_LONG).show()
                        refreshed.onSuccess { LiveUnit.publish(this, it); renderDashboard(true) }.onFailure {
                            if (it is ApiFailure && it.status == 401) failure(it)
                            else {
                                LiveUnit.error = "La operación se guardó, pero no se pudo actualizar la unidad. Pulsa Actualizar; no repitas el envío."
                                renderDashboard(true)
                            }
                        }
                    }
                }
            } catch (error: Exception) {
                val fresh = if (response && error is ApiFailure && error.status == 409) runCatching { CadApi.myUnit(token) }.getOrNull() else null
                handler.post {
                    if (!isDestroyed && session.token() == token) {
                        busy = false
                        if (fresh != null) {
                            if (UnitRules.dispatchKey(fresh) == dispatchKey && fresh.optString("estado") == "ASIGNADA" &&
                                error.message?.contains("No hay un despacho pendiente", ignoreCase = true) == true) session.acceptDispatch(dispatchKey)
                            LiveUnit.publish(this, fresh)
                        }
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
            stopService(Intent(this, TrackingService::class.java)); session.clear(); LiveUnit.reset(); login("Tu sesión venció. Inicia sesión nuevamente.")
        } else {
            LiveUnit.error = error.message ?: "No fue posible conectar con el CAD."
            Toast.makeText(this, LiveUnit.error, Toast.LENGTH_LONG).show(); renderDashboard()
        }
    }
}
