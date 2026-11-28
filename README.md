# Unidades 911

Aplicación móvil Android para unidades de campo (ambulancia, patrulla, bomberos, protección civil) del **Sistema 911 CAD**. Permite a una unidad ver su incidente asignado, aceptar o rechazar el despacho, cambiar su estado operativo y reportar su posición GPS en tiempo real a la consola de despacho.

> **Nombre de la app:** 911 Unidades · **Paquete:** `mares.practica.phone_unidades_911`

---

## Características

- **Login con cuenta individual de unidad** — el JWT queda cifrado en el dispositivo con Android Keystore; nunca se guarda la contraseña.
- **Vinculación automática de unidad** — la unidad se resuelve desde el token (`GET /units/me`); si la cuenta no tiene unidad asignada, se muestra un aviso claro.
- **Despacho entrante** — banner destacado, sonido, vibración repetida y notificación persistente hasta aceptar o rechazar.
- **Estados operativos** — botones grandes y táctiles que respetan las reglas del backend:
  - Sin asignación → `DISPONIBLE` / `FUERA_DE_SERVICIO`
  - Con asignación → `EN_CAMINO` / `EN_SITIO`
- **Detalle del incidente** — folio, prioridad, tipo, descripción, dirección, municipio, ciudadano y teléfono, con acciones directas de **llamada** y **"Cómo llegar"** (Google Maps / Waze).
- **Mapa** — OpenStreetMap (osmdroid) con la ubicación reportada de la unidad.
- **GPS en tiempo real** — servicio de ubicación en primer plano con notificación persistente; envío cada ~20 s mientras la sesión esté activa.
- **Tiempo real** — Socket.IO (`units:changed`, `incidents:changed`) con respaldo por polling cada 15 s.
- **Notas de campo** — reportes de texto que se agregan a la bitácora del incidente.
- **Finalizar incidente** — cierre de atención desde `EN_SITIO` con confirmación explícita (`RESUELTO`); la liberación de la unidad la realiza la consola o el backend.
- **Historial** — asignaciones previas de la unidad.
- **Sesión resiliente** — ante un `401` la sesión se limpia y se solicita un nuevo inicio de sesión.

## Flujo operativo de un despacho

```
Consola asigna unidad
      │
      ▼
App detecta ASIGNADA + incidente (socket / polling)
      │  Alerta sonora + vibración + banner
      ▼
Unidad:  ACEPTAR  ──────►  POST /units/me/respond {accept:true}
         RECHAZAR ──────►  POST /units/me/respond {accept:false}
                                 (unidad vuelve a DISPONIBLE)
      │
      ▼
EN CAMINO ──► POST /units/me/status   +  GPS cada ~20 s
      │
      ▼
EN SITIO  ──► POST /units/me/status
      │
      ▼
Finalizar incidente ──► PATCH /incidents/:id/status {status:"RESUELTO"}
      │
      ▼
Consola libera la unidad ──► incidente_detalle desaparece
      (la app muestra "Asignación terminada" y vuelve a DISPONIBLE)
```

## Stack técnico

| Componente | Elección |
|---|---|
| Lenguaje | Kotlin |
| UI | Views nativos, AppCompat + Material 3 |
| Mapa | osmdroid 6.1.20 (tiles OpenStreetMap) |
| Realtime | socket.io-client 2.1.1 (compatible con Socket.IO v4) |
| HTTP | `HttpURLConnection` nativo con wrapper de Bearer token |
| GPS | `LocationManager` + servicio en primer plano (`location`) |
| Seguridad | Android Keystore (AES/GCM) para el token |
| Build | AGP 9.1.1 · Gradle 9.3.1 · Kotlin integrado |

- `minSdk 24` · `targetSdk 35` · `compileSdk 37`
- Probado en dispositivo físico por USB.

## Estructura del proyecto

```
app/src/main/java/mares/practica/phone_unidades_911/
├── MainActivity.kt       # Pantallas: login, inicio, despacho, incidente, historial
├── TrackingService.kt    # GPS en primer plano, Socket.IO, polling y alertas
├── CadApi.kt             # Cliente HTTP, reglas de estados y despacho
└── SessionStore.kt       # Sesión cifrada con Android Keystore

app/src/main/res/drawable/  # Logo vectorial (ícono normal, redondo y monocromático)
app/src/test/java/          # Pruebas unitarias de reglas operativas
```

## Integración con el backend

La app consume un backend externo (NestJS + PostgreSQL/PostGIS) — **no incluido en este repositorio**.

| Método | Endpoint | Uso |
|---|---|---|
| `POST` | `/api/auth/login` | Autenticación `{username, password}` → `{token, user}` |
| `GET`  | `/api/units/me` | Unidad completa vinculada al JWT |
| `POST` | `/api/units/me/status` | Cambio de estado operativo |
| `POST` | `/api/units/me/location` | Reporte de GPS `{latitud, longitud}` |
| `POST` | `/api/units/me/respond` | Aceptar / rechazar despacho `{accept: bool}` |
| `GET`  | `/api/incidents/:id` | Detalle del incidente |
| `POST` | `/api/incidents/:id/notes` | Nota de campo `{text}` |
| `PATCH`| `/api/incidents/:id/status` | Finalizar incidente `{status:"RESUELTO"}` |
| Socket.IO | `units:changed`, `incidents:changed` | Refresco en tiempo real |

> La URL del servidor está centralizada en `CadApi.ORIGIN`.

## Requisitos de compilación

- Android Studio (versión reciente, con SDK Platform 37 y Build-Tools 36)
- JDK 17 o superior (el JDK embebido de Android Studio es suficiente)
- Un dispositivo o emulador con Android 7.0+ (API 24)

## Compilación e instalación

```powershell
# Windows (PowerShell)
$env:JAVA_HOME = 'C:\Program Files\Android\Android Studio\jbr'
.\gradlew.bat :app:assembleDebug
```

El APK de depuración queda en `app/build/outputs/apk/debug/app-debug.apk`.

Para instalarlo por USB con `adb`:

```powershell
adb install -r app\build\outputs\apk\debug\app-debug.apk
```

## Verificación

```powershell
.\gradlew.bat :app:testDebugUnitTest :app:assembleDebug :app:lintDebug
```

Incluye pruebas unitarias de las reglas operativas (despacho pendiente, estados permitidos, payload de notas y de finalización).

## Notas de seguridad y operación

- El token JWT se cifra con **Android Keystore** y queda excluido de las copias de seguridad del dispositivo.
- **No hay credenciales en el repositorio.** Cada unidad debe usar su propia cuenta (la auditoría del backend registra el usuario que realiza cada cambio).
- El GPS puede verse interrumpido por cierre forzado, permisos revocados, pérdida de señal o restricciones del sistema operativo.
- La app **no autoasigna ni libera unidades**: la liberación es operación de la consola de despacho.
- La telefonía SIP del CAD no forma parte de esta aplicación.
