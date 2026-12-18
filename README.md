# OpenRUM Android SDK (`dev.openrum:openrum-android`)

Lightweight, production-ready Android Real User Monitoring (RUM) SDK for [OpenRUM](https://openrum.dev).

> This directory is structured as a standalone multi-module Gradle project so it can be published directly to Maven Central or pushed as the independent `open-rum/openrum-android` repository.

## Modules

- **`openrum-core`** (`dev.openrum:openrum-core`) — Pure Kotlin/JVM Envelope V1 protocol, DSN parser, deterministic session sampling, 10s error deduplication & rate limiting, privacy scrubber, breadcrumb ring buffer, remote config negotiation, and `HttpURLConnection` + gzip transport. Zero third-party runtime dependencies.
- **`openrum-android`** (`dev.openrum:openrum-android`) — Android AAR (`minSdk 21+`): `OpenRUM.init()`, automatic Activity screen tracking, crash-safe atomic disk queue, chained `UncaughtExceptionHandler`, ANR Watchdog + API 30+ `ApplicationExitInfo`, network connectivity recovery, cold/warm app start, and frame metrics.
- **`openrum-okhttp`** (`dev.openrum:openrum-okhttp`) — Optional OkHttp interceptor for API timing/failures, W3C `traceparent` propagation, and server-governed header/body capture.

## Quick Start

```kotlin
// app/build.gradle.kts
dependencies {
    implementation("dev.openrum:openrum-android:0.1.0")
    implementation("dev.openrum:openrum-okhttp:0.1.0") // optional
}
```

```kotlin
class MyApplication : Application() {
    override fun onCreate() {
        super.onCreate()
        OpenRUM.init(this) {
            dsn = "https://YOUR_PUBLIC_KEY@rum.example.com/ingest/v1/envelope"
            environment = "production"
            release = BuildConfig.VERSION_NAME
            dist = BuildConfig.VERSION_CODE.toString()
        }
    }
}
```

## ProGuard / R8 Symbolication

Upload your release `mapping.txt` via `@openrum/cli`:

```sh
openrum proguard upload \
  --base-url https://rum.example.com \
  --project-id "$OPENRUM_PROJECT_ID" \
  --release "$VERSION_NAME" \
  --dist "$VERSION_CODE" \
  --file app/build/outputs/mapping/release/mapping.txt \
  --token "$OPENRUM_UPLOAD_TOKEN"
```

## Building & Testing

```sh
./gradlew :openrum-core:test
./gradlew :openrum-android:testDebugUnitTest :openrum-okhttp:testDebugUnitTest assembleRelease
```

### Verification Coverage

- **Core JVM tests (`openrum-core`)**: DSN validation & credential stripping, server-aligned PII/header/body redaction, 30-minute idle / 24-hour session rotation, 10-second error deduplication & per-minute capping, and backward-compatible `eventFields` JSON encoding.
- **Server & protocol contract tests (in `open-rum/openrum`)**: Envelope V1 JSON Schema fixtures (`valid-android-mobile.json`, `invalid-mobile-vital.json`), originless native ingest + forged-`Origin` rejection, `app://` screen URI normalization, JVM/Kotlin stack fingerprinting, ProGuard/R8 `mapping.txt` symbolication, and `mobile_performance_metrics_1m` ClickHouse rollups across replicated/shared/standalone topologies.
