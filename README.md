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

## Fake API and test controls

`FakeCafeApi` is the server, running in memory inside the app. Calls take 300-2,000 ms and fail at random: 20% with an `IOException`, and a further 10% of order posts with HTTP 500 after the order is saved.

The debug build installs a second launcher icon, **Café POS tests**. It sets the server time, forces the next calls to fail or succeed, and switches the catalog between versions 1, 2 and 3, through the same hooks the unit tests use. Version 2 raises the Latte to 240 BDT. Version 3 is a different menu, with other ids, limits and promotion values, to check that none of them is in code. The app learns a new server time or catalog from its next successful call; for the catalog, tap **Refresh** (or **Try again** on first launch). Failures and the catalog version go back to their defaults when the app process ends; the server time is kept.

**TC-15 and restarts.** The fake's orders live in the app's process, so killing the app also wipes the server:

- **Simulated restart (JVM test):** one `FakeCafeApi` stays alive while the client is cancelled after the server saved its order, then a new client posts the same order again. The reply is `duplicate = true` with the same order number, and the server has one order.
- **Real process kill (device):** this shows that the app keeps the unsynced order and sends it again with the same client id. The new, empty server answers `duplicate = false`, so a real kill cannot show the duplicate reply. The order number is made from the client id, so it is still the same one.

## Hours spent

| Date | Work | Hours |
| --- | --- | --- |
