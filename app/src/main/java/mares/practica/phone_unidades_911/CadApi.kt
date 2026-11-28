package mares.practica.phone_unidades_911

import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

class ApiFailure(val status: Int, message: String) : Exception(message)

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

object CadApi {
    const val ORIGIN = "https://sistema911.13.185.64.52.sslip.io"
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
            if (status !in 200..299) {
                val message = runCatching { JSONObject(text).optString("message") }.getOrDefault("")
                throw ApiFailure(status, if (status == 401) "Sesión vencida. Inicia sesión nuevamente." else message.ifBlank { "Error del servidor ($status)" })
            }
            return text
        } finally {
            connection.disconnect()
        }
    }
    fun myUnit(token: String) = JSONObject(request("/units/me", token))
}
