# StreamRust 5 — Direct video extractor

## What it does
The app does not render the supplied web page. It runs yt-dlp's site extractors inside the app, asks for metadata with `download=false`, takes the direct media URL and its HTTP headers, then plays it with AndroidX Media3/ExoPlayer.

The UI contains only a URL field, status and video player. No WebView, page HTML rendering, pop-up windows, page ads or tabs.

## Extractor
`dev.ffmpegkit-maintained:yt-dlp-android:2.0.2`
- Embeds yt-dlp and Python 3.13 through Chaquopy.
- Supports a large catalogue (the project states 1000+ sites).
- Extracts media metadata and direct stream URLs without downloading.
- Extracts request headers and forwards them to Media3.
- Uses Rust for the native HTML direct-source fallback module; Kotlin handles Android/Media3 and bridges to the extractor runtime.

## Requirements
Android Studio, JDK 17, Android SDK 35, Android NDK, Rust stable and cargo-ndk.
```bash
cargo install cargo-ndk
rustup target add aarch64-linux-android x86_64-linux-android
```
Set `ANDROID_NDK_HOME`, open the project in Android Studio, then Build > Build APK(s).

## Important trade-off
The yt-dlp Android AAR embeds Python 3.13 and is approximately 60–80 MB. It supports arm64-v8a and x86_64; 32-bit ARM is not supported by this dependency. This is the trade-off for using a mature extractor ecosystem rather than a fragile home-made universal parser.

## Limits
There is no extractor for every arbitrary website. yt-dlp supports many known sites and has a generic extractor, but custom players may remain unsupported. Streams can also require a valid session, cookies, region access, or site-specific headers. This app does not bypass DRM, paywalls, account restrictions, or other access controls. A URL can be extracted successfully yet still be incompatible with Media3.

This build does not load the original web page at all. If the site cannot be extracted, it reports the error instead of opening the page with ads.


## 5.1 — Corrección del error HashMap.get
Se corrigió el puente Chaquopy: `YoutubeDL` recibe ahora un `dict` real de Python creado con `builtins.dict()` y poblado mediante `PyObject.asMap()`. Antes se le entregaba un `java.util.HashMap`; yt-dlp llama a `options.get(key, default)` y el puente lo resolvía contra `HashMap.get(key)`, provocando `TypeError: java.util.HashMap.get takes 1 argument (2 given)`.

También se corrigió el estado de inicialización en `MainActivity`: `initialize()` devuelve `Unit`, no un objeto con `diagnostic`.

Referencias: documentación Chaquopy `PyObject.asMap()` y `PyObject.fromJava()`, y la API oficial yt-dlp-android.
