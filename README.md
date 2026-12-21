# StreamRust 2

Reproductor Android nativo: Rust analiza HTML estático y Kotlin/WebView detecta reproductores HTML5 dinámicos. Media3 reproduce fuentes directas compatibles.

## Mejoras
- Fallback automático a WebView cuando Rust no detecta una fuente directa.
- Inspección de elementos `video` y `source`, incluyendo cambios dinámicos y documentos iframe del mismo origen.
- WebView bloquea ventanas emergentes y esquemas externos.
- Bloqueo básico de hosts conocidos de publicidad/seguimiento de terceros.
- Media3 recibe Referer, User-Agent y cookies WebView cuando están disponibles.
- Interfaz simplificada, URL completa visible y teclado con acción Ir.
- No elimina atributos sandbox ni intenta evadir DRM, autenticación, paywalls o controles de acceso.

## Requisitos
Android Studio, JDK 17, Android SDK 35, Android NDK, Rust estable y cargo-ndk.
```bash
cargo install cargo-ndk
rustup target add aarch64-linux-android armv7-linux-androideabi x86_64-linux-android
```
Define `ANDROID_NDK_HOME` con la ruta del NDK.

## Compilar
Abre el proyecto en Android Studio y ejecuta **Build > Build APK(s)**. El task `buildRust` compila la biblioteca nativa para las ABI configuradas. También:
```bash
gradle assembleDebug
```
APK: `app/build/outputs/apk/debug/app-debug.apk`

## Limitaciones reales
No existe un extractor universal. Una página puede ocultar la URL detrás de JavaScript, iframes de otro origen, tokens temporales, DRM o autenticación. La política de mismo origen de Android WebView impide leer el DOM de iframes de otros dominios. En esos casos se conserva el reproductor web como compatibilidad, sin intentar romper esas protecciones.

El filtro de anuncios es una lista local de dominios conocidos y no puede eliminar anuncios servidos desde el mismo dominio que el video ni anuncios insertados dentro del propio stream. No se garantiza bloqueo total.


## Bloqueo avanzado (Brave adblock-rust)
El parser manual de dominios se sustituye por el motor real `adblock-rust` de Brave (Rust), que procesa sintaxis de filtros Adblock Plus/EasyList y extensiones de uBlock Origin. Se cargan EasyList, EasyPrivacy, uBlock filters, AdGuard Base, AdGuard Tracking, AdGuard Mobile y Fanboy Annoyance. Las reglas se descargan y almacenan localmente; el motor se compila en Rust y cada solicitud de subrecurso WebView se consulta por JNI. También se registra un `ServiceWorkerClient` cuando la versión de WebView lo soporta.

No se puede prometer un 100% absoluto con Android WebView: `blob:`/`javascript:` y algunas solicitudes internas no pasan por el interceptor; las redirecciones posteriores no siempre generan una nueva llamada; los anuncios servidos desde el mismo host o dentro del propio stream no son distinguibles de la transmisión; y los anuncios first-party pueden requerir reglas específicas. El motor no evade DRM ni controles de acceso. El bloqueo real debe validarse con pruebas en los sitios objetivo.
