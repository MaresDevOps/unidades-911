package mares.practica.phone_unidades_911

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class UnitRulesTest {
    private fun unit(estado: String, id: String? = "inc-1", folio: String? = "F-1") = JSONObject().apply {
        put("estado", estado)
        if (id != null) put("incidente_id", id)
        if (folio != null) put("incidente_detalle", JSONObject().put("folio", folio))
    }
    @Test fun fieldNoteUsesDeployedTextField() {
        assertEquals(mapOf("text" to "Paciente estable"), IncidentRules.notePayload("  Paciente estable  "))
        assertFalse(IncidentRules.notePayload("Reporte").containsKey("content"))
    }
    @Test(expected = IllegalArgumentException::class) fun emptyFieldNoteIsRejected() {
        IncidentRules.notePayload("  \n ")
    }
    @Test fun completionUsesDeployedResolvedStatus() {
        assertEquals(mapOf("status" to "RESUELTO"), IncidentRules.completionPayload())
    }
    @Test fun onlyOnSiteAcceptedAssignmentCanCompleteIncident() {
        assertEquals(true, IncidentRules.canComplete(true, "EN_SITIO", "en_sitio", false))
        assertFalse(IncidentRules.canComplete(false, "EN_SITIO", "en_sitio", false))
        assertFalse(IncidentRules.canComplete(true, "EN_CAMINO", "en_ruta", false))
        assertFalse(IncidentRules.canComplete(true, "EN_SITIO", "en_sitio", true))
        listOf("finalizado", "RESUELTO", "cancelado").forEach {
            assertFalse(IncidentRules.canComplete(true, "EN_SITIO", it, false))
        }
    }
    @Test fun assignedDispatchRequiresResponse() {
        assertEquals(true, UnitRules.pending(true, "ASIGNADA", "incident-1", ""))
        assertFalse(UnitRules.pending(true, "ASIGNADA", "incident-1", "incident-1"))
        assertEquals(true, UnitRules.pending(true, "ASIGNADA", "incident-2", "incident-1"))
    }
    @Test fun pendingUnitMatchesScalarRules() {
        assertTrue(UnitRules.pending(unit("ASIGNADA"), ""))
        assertFalse(UnitRules.pending(unit("ASIGNADA"), "inc-1"))
        assertFalse(UnitRules.pending(unit("EN_CAMINO"), ""))
    }
    @Test fun inactiveOrMovingUnitDoesNotRequireResponse() {
        assertFalse(UnitRules.pending(false, "ASIGNADA", "", ""))
        assertFalse(UnitRules.pending(true, "EN_CAMINO", "incident-1", ""))
        assertFalse(UnitRules.pending(true, "EN_SITIO", "incident-1", ""))
    }
    @Test fun pendingDispatchCannotSkipAcceptance() {
        assertEquals(emptyList<String>(), UnitRules.states(true, true))
        assertEquals(listOf("EN_CAMINO", "EN_SITIO"), UnitRules.states(true, false))
    }
    @Test fun assignedUnitCannotReleaseItself() {
        assertEquals(listOf("EN_CAMINO", "EN_SITIO"), UnitRules.states(true))
        assertFalse(UnitRules.states(true).contains("DISPONIBLE"))
    }
    @Test fun unassignedUnitCannotMarkArrival() {
        assertEquals(listOf("DISPONIBLE", "FUERA_DE_SERVICIO"), UnitRules.states(false))
        assertFalse(UnitRules.states(false).contains("EN_SITIO"))
    }
    @Test fun dispatchKeyPrefersIncidentId() {
        assertEquals("inc-1", UnitRules.dispatchKey(unit("ASIGNADA")))
        assertEquals("F-1", UnitRules.dispatchKey(unit("ASIGNADA", id = null)))
        assertEquals("F-1", UnitRules.dispatchKey(JSONObject().put("estado", "ASIGNADA").put("incidente_id", JSONObject.NULL).put("incidente_detalle", JSONObject().put("folio", "F-1"))))
        assertEquals("", UnitRules.dispatchKey(JSONObject().put("estado", "DISPONIBLE").put("incidente_id", "inc-1")))
    }
    @Test fun keepsAcceptanceOnlyForSamePendingAssignment() {
        assertTrue(UnitRules.keepsAcceptance(null, unit("ASIGNADA")))
        assertTrue(UnitRules.keepsAcceptance(unit("ASIGNADA"), unit("ASIGNADA")))
        assertFalse(UnitRules.keepsAcceptance(unit("ASIGNADA", id = "inc-1"), unit("ASIGNADA", id = "inc-2")))
        assertFalse(UnitRules.keepsAcceptance(unit("ASIGNADA"), unit("EN_CAMINO")))
        assertFalse(UnitRules.keepsAcceptance(unit("ASIGNADA"), unit("DISPONIBLE", folio = null)))
        assertFalse(UnitRules.keepsAcceptance(unit("EN_CAMINO"), unit("ASIGNADA")))
    }
    @Test fun bannerOnlyForNewOrEndedDispatch() {
        assertNull(UnitRules.bannerFor(null, unit("EN_SITIO"), ""))
        assertEquals(DispatchBanner.NEW, UnitRules.bannerFor(null, unit("ASIGNADA"), ""))
        assertNull(UnitRules.bannerFor(null, unit("ASIGNADA"), "inc-1"))
        assertEquals(DispatchBanner.NEW, UnitRules.bannerFor(unit("ASIGNADA", id = "inc-1"), unit("ASIGNADA", id = "inc-2"), ""))
        assertEquals(DispatchBanner.ENDED, UnitRules.bannerFor(unit("ASIGNADA"), unit("DISPONIBLE", folio = null), ""))
        assertNull(UnitRules.bannerFor(unit("ASIGNADA"), unit("ASIGNADA"), ""))
    }
    @Test fun alreadyAnsweredRecognizesSpecificConflict() {
        assertTrue(UnitRules.alreadyAnswered(unit("ASIGNADA"), "inc-1", "NO HAY UN DESPACHO PENDIENTE DE RESPUESTA"))
        assertFalse(UnitRules.alreadyAnswered(unit("ASIGNADA", id = "inc-2"), "inc-1", "No hay un despacho pendiente"))
        assertFalse(UnitRules.alreadyAnswered(unit("EN_CAMINO"), "inc-1", "No hay un despacho pendiente"))
        assertFalse(UnitRules.alreadyAnswered(unit("ASIGNADA"), "inc-1", "Conflicto de estado"))
        assertFalse(UnitRules.alreadyAnswered(unit("ASIGNADA"), "", "No hay un despacho pendiente"))
    }
    @Test fun coordinatesRequireValidRange() {
        assertEquals(19.4 to -99.1, UnitRules.coordinates(JSONObject().put("latitud", 19.4).put("longitud", -99.1)))
        assertNull(UnitRules.coordinates(JSONObject().put("latitud", 91.0).put("longitud", -99.1)))
        assertNull(UnitRules.coordinates(JSONObject().put("latitud", 19.4).put("longitud", -200.0)))
        assertNull(UnitRules.coordinates(JSONObject()))
    }
    @Test fun renderKeyIgnoresCoordinatesValues() {
        val first = unit("ASIGNADA").put("latitud", 19.4).put("longitud", -99.1)
        val moved = unit("ASIGNADA").put("latitud", 19.5).put("longitud", -99.2)
        assertEquals(UnitRules.renderKey(first), UnitRules.renderKey(moved))
        assertNotEquals(UnitRules.renderKey(first), UnitRules.renderKey(unit("EN_CAMINO").put("latitud", 19.4).put("longitud", -99.1)))
        assertNotEquals(UnitRules.renderKey(unit("ASIGNADA")), UnitRules.renderKey(first))
        assertEquals("", UnitRules.renderKey(null))
    }
}
