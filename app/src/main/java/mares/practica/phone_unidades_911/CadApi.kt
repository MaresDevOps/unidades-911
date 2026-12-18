package mares.practica.phone_unidades_911

import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

class ApiFailure(val status: Int, val serverMessage: String?) : Exception(serverMessage ?: "HTTP $status")

enum class DispatchBanner { NEW, ENDED }

object UnitRules {
    fun states(assigned: Boolean, pending: Boolean = false) = when {
        pending -> emptyList()
        assigned -> listOf("EN_CAMINO", "EN_SITIO")
        else -> listOf("DISPONIBLE", "FUERA_DE_SERVICIO")
    }
    fun pending(assigned: Boolean, state: String, key: String, acceptedKey: String) =
        assigned && state == "ASIGNADA" && key.isNotBlank() && key != acceptedKey
    fun dispatchKey(unit: JSONObject): String = if (unit.optJSONObject("incidente_detalle") == null) "" else
        unit.optString("incidente_id").takeUnless { it.isBlank() || it == "null" }
            ?: unit.optJSONObject("incidente_detalle")!!.optString("folio")
    fun pending(unit: JSONObject, acceptedKey: String) = pending(unit.optJSONObject("incidente_detalle") != null, unit.optString("estado"), dispatchKey(unit), acceptedKey)
    fun keepsAcceptance(previous: JSONObject?, next: JSONObject): Boolean {
        val key = dispatchKey(next)
        return key.isNotBlank() && next.optString("estado") == "ASIGNADA" &&
            (previous == null || (dispatchKey(previous) == key && previous.optString("estado") == "ASIGNADA"))
    }
    fun bannerFor(previous: JSONObject?, next: JSONObject, acceptedKey: String): DispatchBanner? {
        val key = dispatchKey(next)
        if (key.isBlank()) return if (previous != null && dispatchKey(previous).isNotBlank()) DispatchBanner.ENDED else null
        if (previous == null) return if (pending(next, acceptedKey)) DispatchBanner.NEW else null
        if (dispatchKey(previous) != key || (next.optString("estado") == "ASIGNADA" && previous.optString("estado") != "ASIGNADA")) return DispatchBanner.NEW
        return null
    }
    fun alreadyAnswered(fresh: JSONObject, dispatchKey: String, serverMessage: String?) =
        dispatchKey.isNotBlank() && dispatchKey(fresh) == dispatchKey && fresh.optString("estado") == "ASIGNADA" &&
            serverMessage?.contains("No hay un despacho pendiente", ignoreCase = true) == true
    fun coordinates(unit: JSONObject): Pair<Double, Double>? {
        val lat = unit.optDouble("latitud", Double.NaN)
        val lon = unit.optDouble("longitud", Double.NaN)
        return if (lat.isFinite() && lon.isFinite() && lat in -90.0..90.0 && lon in -180.0..180.0) lat to lon else null
    }
    fun renderKey(unit: JSONObject?): String {
        if (unit == null) return ""
        val summary = JSONObject()
        listOf("codigo", "estado", "tipo", "incidente_id", "historial_asignaciones").forEach { summary.put(it, unit.opt(it) ?: JSONObject.NULL) }
        val detail = unit.optJSONObject("incidente_detalle")
        if (detail == null) summary.put("incidente_detalle", JSONObject.NULL) else {
            val fields = JSONObject()
            listOf("folio", "prioridad", "tipo_incidente", "descripcion", "direccion", "municipio", "ciudadano", "telefono", "estado").forEach { fields.put(it, detail.opt(it) ?: JSONObject.NULL) }
            summary.put("incidente_detalle", fields)
        }
        summary.put("coords", coordinates(unit) != null)
        return summary.toString()
    }
}

object IncidentRules {
    fun notePayload(note: String): Map<String, String> {
        val text = note.trim()
        require(text.isNotBlank()) { "Escribe una nota" }
        return mapOf("text" to text)
    }
    fun completionPayload() = mapOf("status" to "RESUELTO")
    fun isTerminal(state: String) = state.uppercase() in setOf("FINALIZADO", "RESUELTO", "CANCELADO", "CERRADO")
    fun canComplete(assigned: Boolean, unitState: String, incidentState: String, pending: Boolean) =
        assigned && !pending && unitState == "EN_SITIO" && !isTerminal(incidentState)
}

object SessionRules {
    fun expiryMillis(payloadJson: String): Long? = runCatching {
        JSONObject(payloadJson).optLong("exp", 0L).takeIf { it > 0 }?.times(1000)
    }.getOrNull()
    fun expiresSoon(expiryMillis: Long?, now: Long, windowMillis: Long = 30 * 60_000L) =
        expiryMillis != null && expiryMillis - now <= windowMillis
}

object CadApi {
    const val ORIGIN = BuildConfig.CAD_ORIGIN
    fun serverMessage(body: String): String? = runCatching {
        when (val message = JSONObject(body).opt("message")) {
            is JSONArray -> (0 until message.length()).map { message.optString(it) }.filter { it.isNotBlank() }.joinToString("\n").ifBlank { null }
            is String -> message.trim().takeUnless { it.isBlank() || it == "null" }
            else -> null
        }
    }.getOrNull()
    fun request(path: String, token: String = "", method: String = "GET", body: JSONObject? = null): String {
        val connection = URL("$ORIGIN/api$path").openConnection() as HttpURLConnection
        try {
            connection.requestMethod = method
            connection.connectTimeout = 15000
            connection.readTimeout = 15000
            if (token.isNotBlank()) connection.setRequestProperty("Authorization", "Bearer $token")
            connection.setRequestProperty("Accept", "application/json")
            if (body != null) {
                connection.doOutput = true
                connection.setRequestProperty("Content-Type", "application/json; charset=utf-8")
                connection.outputStream.use { it.write(body.toString().toByteArray(Charsets.UTF_8)) }
            }
            val status = connection.responseCode
            val text = (if (status in 200..299) connection.inputStream else connection.errorStream)?.bufferedReader()?.use { it.readText() }.orEmpty()
            if (status !in 200..299) throw ApiFailure(status, serverMessage(text))
            return text
        } finally {
            connection.disconnect()
        }
    }
    fun myUnit(token: String) = JSONObject(request("/units/me", token))
}
