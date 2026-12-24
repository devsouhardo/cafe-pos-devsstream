# Offline-First Café POS

An offline-first Android point of sale for a café.

## Setup

You need JDK 17 or newer (built with JDK 21) and the Android SDK, with platform 37.1 and build tools 37.0.0.
Point the build at the SDK with `ANDROID_HOME`, or with `sdk.dir` in `local.properties`.

```sh
./gradlew test            # JVM unit tests
./gradlew assembleDebug   # app/build/outputs/apk/debug/app-debug.apk
```

Design choices are in [DECISIONS.md](DECISIONS.md). [ANSWERS.md](ANSWERS.md) answers Q1-Q6, with the command that prints the evidence. [TESTING.md](TESTING.md) lists the test for each TC, how to run the suite with a changed catalog, and the results on a device.

## Fake API and test controls

`FakeCafeApi` is the server, running in memory inside the app. Calls take 300-2,000 ms and fail at random: 20% with an `IOException`, and a further 10% of order posts with HTTP 500 after the order is saved.

The debug build installs a second launcher icon, **Café POS tests**. It sets the server time, forces the next calls to fail or succeed, and switches the catalog between versions 1, 2 and 3, through the same hooks the unit tests use. Version 2 raises the Latte to 240 BDT. Version 3 is a different menu, with other ids, limits and promotion values, to check that none of them is in code. The app learns a new server time or catalog from its next successful call; for the catalog, tap **Refresh** (or **Try again** on first launch). Failures and the catalog version go back to their defaults when the app process ends; the server time is kept.

**TC-15 and restarts.** The fake's orders live in the app's process, so killing the app also wipes the server:

- **Simulated restart (JVM test):** one `FakeCafeApi` stays alive while the client is cancelled after the server saved its order, then a new client posts the same order again. The reply is `duplicate = true` with the same order number, and the server has one order.
- **Real process kill (device):** this shows that the app keeps the unsynced order and sends it again with the same client id. The new, empty server answers `duplicate = false`, so a real kill cannot show the duplicate reply. The order number is made from the client id, so it is still the same one.

## Card payments and a killed app

The card terminal keeps its charges in memory, inside the app's process. What a check can show therefore depends on what survives (TC-17):

- **Rotation, or a new screen in the same process:** the terminal still knows every charge. The app shows the same waiting payment, or looks up its result. The tests read `attempts(ref)` and find one charge.
- **Simulated restart (JVM test):** a new view model gets the same database with either the same terminal or a new, empty one. The first shows that a known result is saved once. The second shows that a forgotten one stays with the cashier.
- **Real process kill (device):** the order, its amounts and the card ref are still in Room, but the new, empty terminal answers `NOT_FOUND` for every ref, and its attempt count is 0.

After a real kill, `NOT_FOUND` does **not** mean the card was not charged. The charge may have been approved, declined or never sent, and the app cannot tell which. It shows "Card result unknown, do not charge again" and never charges by itself. The cashier records the result shown on the terminal. One charge per ref cannot be read from the terminal after a kill; what can be seen is that Room still has the one payment with its old ref.

To repeat it on a debug build: charge 77 BDT, whose callback never comes, and within 15 seconds run

```sh
adb shell 'run-as com.devsstream.cafepos kill -9 $(pidof com.devsstream.cafepos)'
```

Then open the app again.

## Order upload

Paid orders are uploaded by WorkManager, one at a time in the order they were created. The rules are in D2 and C3 of [DECISIONS.md](DECISIONS.md).

- **When it runs:** after each payment and each app start, once the phone has a network. A phone that is only pretending to be offline through the test controls still counts as online, so for TC-14 use airplane mode.
- **Failures:** WorkManager waits 10 s, then 20 s, 40 s and 80 s, so an order that keeps failing becomes `FAILED` after about two and a half minutes. For TC-15 and TC-16, use **Force HTTP 500 after save** or **Force IOException** in the test controls. The catalog refresh also uses up a forced `IOException`, so do not reopen the app or tap Refresh in between.
- **What counts:** an upload cut off because the app closed or the network was lost is not counted as a failure. A failed order that is retried arrives after the later ones; its receipt and `paidAt` still show when it was sold.
- **On screen:** **Orders** on the menu lists every order with its state, and shows how many are not synced. Opening one shows its receipt. A failed one also has **Retry upload**, which gives it five new tries. If another order is waiting between two tries, the retried one goes with the next try.
- **To repeat TC-16:** force HTTP 500 in the test controls, make a sale, and wait for "Upload failed". Close and open the app: the order is still there. Then retry it. Closing the app also ends the forced failure and empties the fake server, so the reply after a restart is not a duplicate; `OrderUploadTest` covers that case.

## Seed sales (Appendix B)

The six sales of 20 November 2026 (O1-O6) are added when the app starts, so there is nothing to tap. Later starts add nothing. They are listed under **Orders** as synced, and are never uploaded. Their client ids are `seed-20261120-O1` to `seed-20261120-O6`. The rules are in D6 of [DECISIONS.md](DECISIONS.md).

Each has the server number `S-` followed by its client id. The fake server does not get them. No terminal is called, so their card payments have a ref but no auth code. If 20 November already has sales, those keep their receipts and the seed sales follow.

To print each sale's breakdown, tenders and units, with the totals of the day, as read back from Room:

```sh
./gradlew :app:testDebugUnitTest --tests '*SeedSalesTest*' --rerun -Pprint
```

## Daily summary

**Daily summary** on the menu shows one business day in Dhaka: total payable, paid orders, top item, cash, card, and sales not synced. It opens on the server's current day. Tap the date to choose another, or use **Previous day** and **Next day**. The totals are a Room `Flow`, so they follow every sale and upload. The rules are in D6 of [DECISIONS.md](DECISIONS.md).

An order has a business date only once it is paid, so unfinished and cancelled ones are left out. The current day moves on at midnight until another day is picked. "Not synced" here covers only the day shown; the menu and the order history count every day.

For TC-18, choose 20 November 2026. On a new install it shows the seed sales: 4,914 BDT from 6 orders, Croissant ×9, 2,325 cash, 2,589 card, and none unsynced. `DailySummaryTest` checks this and the live updates.

## Hours spent

| Date | Work | Hours |
| --- | --- | --- |
