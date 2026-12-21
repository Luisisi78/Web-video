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
