# GhostDropship

App Android nativa (Kotlin, minSdk 30) con agente IA multimodal (Gemini / Claude) que controla el teléfono
mediante un Servicio de Accesibilidad.

## Compilar
1. Abre la carpeta en Android Studio (Ladybug o superior, JDK 17). Sincroniza Gradle (genera el wrapper).
2. Run ▶ en un dispositivo físico con Android 11+ (API 30+).

## Primer uso
1. Abre la app → elige proveedor/modelo → pega tu API Key → Guardar.
2. Otorga **Superposición** y activa el **Servicio de Accesibilidad**.
   (Android 13+ con APK instalado manualmente: Ajustes > Apps > GhostDropship > ⋮ > *Permitir ajustes restringidos*.)
3. Pulsa **Mostrar panel flotante**, abre la app objetivo, elige modo y pulsa **Iniciar**.
4. Resultados: `Documents/GhostDropship/productos_ganadores.csv` y `.json`.

## Seguridad
- System Prompt con freno financiero + `SafetyGuard` local (detecta pantallas de pago y bloquea toques en botones de gasto).
- `pause_for_human` → alarma sonora y el agente se detiene.
- STOP en el panel flotante o en la notificación.
