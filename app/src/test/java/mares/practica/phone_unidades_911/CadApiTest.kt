package mares.practica.phone_unidades_911

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class CadApiTest {
    @Test fun serverMessageReadsString() {
        assertEquals("El campo estado es inválido", CadApi.serverMessage("""{"message":"  El campo estado es inválido  "}"""))
    }
    @Test fun serverMessageJoinsValidationArray() {
        assertEquals("latitud debe ser número\nlongitud fuera de rango",
            CadApi.serverMessage("""{"message":["latitud debe ser número","","longitud fuera de rango"],"error":"Bad Request"}"""))
    }
    @Test fun serverMessageHandlesEmptyBodies() {
        assertNull(CadApi.serverMessage("""{"error":"Not Found"}"""))
        assertNull(CadApi.serverMessage("""{"message":null}"""))
        assertNull(CadApi.serverMessage("<html><body>Bad Gateway</body></html>"))
        assertNull(CadApi.serverMessage(""))
    }
}
