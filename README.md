# Offline-First Café POS

An offline-first Android point of sale for a café.

## Setup

You need JDK 17 or newer (built with JDK 21) and the Android SDK, with platform 37.1 and build tools 37.0.0.
Point the build at the SDK with `ANDROID_HOME`, or with `sdk.dir` in `local.properties`.

```sh
./gradlew test            # JVM unit tests
./gradlew assembleDebug   # app/build/outputs/apk/debug/app-debug.apk
```

Design choices are in [DECISIONS.md](DECISIONS.md).

## Hours spent

| Date | Work | Hours |
| --- | --- | --- |
