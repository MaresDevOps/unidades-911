# Project guidance

- Native Android app in Kotlin with AppCompat/Material Views; do not replace it with a web or Expo project.
- Build using JDK 17 or newer supported by Gradle. On this Windows workstation use Android Studio's bundled JDK: `$env:JAVA_HOME = 'C:\Program Files\Android\Android Studio\jbr'`.
- Verify with `.\gradlew.bat :app:testDebugUnitTest :app:assembleDebug :app:lintDebug` in PowerShell.
- AGP 9.1.1 uses built-in Kotlin and Gradle 9.3.1. compileSdk 37 is required by existing AndroidX dependencies; targetSdk remains 35 and minSdk 24.
- The CAD backend is external. Do not create backend infrastructure or submit production mutations during verification.
- Resolve the unit from the JWT through GET /units/me; never fetch all units or ask users to select a code. Login must reject accounts whose user.unidad_id is null.
- Use POST /units/me/status, POST /units/me/location and POST /units/me/respond ({accept: boolean}). A status response is a list, not the current unit: always refetch /units/me.
- ASIGNADA with incidente_detalle requires accept/reject before status controls. Persist locally confirmed acceptance for the incident; stop repeated dispatch alerts only on response success or a changed assignment. On 409, display the server message and refetch. The contract lacks an explicit accepted-assignment field; a matching active ASIGNADA assignment after the specific no-pending-response conflict is reconciled as already answered.
- Assigned units may only request EN_CAMINO / EN_SITIO; unassigned units may request DISPONIBLE / FUERA_DE_SERVICIO. Release remains a console operation.
- Tokens are encrypted with Android Keystore; never store passwords or include test credentials in the app.
- Deployed console frontend verified on 2026-11-26: field notes use POST /incidents/:id/notes with {text: string}, not content/nota. Incident completion uses PATCH /incidents/:id/status with {status: "RESUELTO"}; read-side states can be lowercase aliases. Preserve note text and show backend failures inline; never auto-retry note mutations.
- Finalizar incidente is a global incident operation, not unit release. Show it for the assigned incident, enable only at EN_SITIO after acceptance and for nonterminal incident states, and require explicit confirmation. Refetch /units/me after success; never force the unit to DISPONIBLE or call release as part of completion.
- GPS runs in a location foreground service while the session is active and permission is granted, with a 20-second upload target. Force-stop, permission revocation, loss of signal, and OS restrictions can interrupt delivery.
