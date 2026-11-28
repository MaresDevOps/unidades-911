package mares.practica.phone_unidades_911

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

class UnitRulesTest {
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
}
