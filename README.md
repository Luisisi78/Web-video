# StreamRust

Reproductor Android nativo con extracción de fuentes multimedia implementada principalmente en Rust.

## Funciones
- Pega la URL de una página y busca fuentes multimedia declaradas en su HTML.
- Rust analiza HTML y detecta enlaces directos MP4, HLS (.m3u8) y DASH (.mpd).
- Kotlin reproduce los enlaces compatibles mediante AndroidX Media3 / ExoPlayer.
- Fallback WebView manual con ventanas emergentes deshabilitadas.
- Sin anuncios propios, cuentas, pestañas ni servicios en segundo plano.

## Requisitos
- Android Studio reciente, JDK 17 y Android SDK 35.
- Rust estable, Android NDK y `cargo-ndk`.
- `cargo install cargo-ndk`
- `rustup target add aarch64-linux-android armv7-linux-androideabi x86_64-linux-android`
- Define `ANDROID_NDK_HOME` con la ruta del NDK.

## Compilar
Abre la carpeta del proyecto en Android Studio, deja que Gradle sincronice y selecciona **Build > Build Bundle(s) / APK(s) > Build APK(s)**.

También puedes compilar desde una terminal que tenga Gradle instalado:
```bash
gradle assembleDebug
```
APK: `app/build/outputs/apk/debug/app-debug.apk`

## Limitaciones
No todos los sitios publican la URL del video en el HTML. Algunos crean el reproductor con JavaScript, requieren sesión/cookies o utilizan DRM. La app no elude DRM, autenticación, paywalls, CAPTCHA ni otras protecciones. El modo WebView es una alternativa manual, no un extractor universal.
