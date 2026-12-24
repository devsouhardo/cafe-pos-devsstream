# Testing

JVM test results and device results are kept apart. The device shows what a JVM test cannot: a real network, real rotation, a killed process and a changed phone clock.

## JVM suite

```sh
./gradlew test                      # everything below
./scripts/test-changed-catalog.sh   # the same suite with another catalog
```

Time is fixed or moved by the test, delays and failures are forced, and the network is a WorkManager test constraint. Only the terminal's own 1-3 second callbacks run in real time.

| ID | Tests |
| --- | --- |
| TC-01 | `SelectionValidatorTest` · TC-01 a sized product needs a size<br>`OrderViewModelTest` · TC-01 to TC-04 every violation blocks adding until it is resolved |
| TC-02 | `SelectionValidatorTest` · TC-02 three shots are too many |
| TC-03 | `SelectionValidatorTest` · TC-03 hazelnut needs either milk |
| TC-04 | `SelectionValidatorTest` · TC-04 the syrup limit and R2 are both reported |
| TC-05 | `OrderPricingTest` · TC-05 a unit price includes the size and every unit of an option |
| TC-06 | `OrderPricingTest` · TC-06 the coupon wins during happy hour<br>`OrderViewModelTest` · TC-06 to TC-08 the open cart follows server time and checkout keeps its own |
| TC-07 | `OrderPricingTest` · TC-07 at 17-00 there is no happy hour and the coupon reaches its cap |
| TC-08 | `OrderPricingTest` · TC-08 an expired coupon is reported and the threshold discount applies |
| TC-09 | `ServerClockTest` · TC-09 the server date wins over the phone date, offline and after a restart |
| TC-10 | `OrderViewModelTest` · TC-10 600 by card and 500 cash give 6 change and one order with two payments |
| TC-11 | `CardTerminalTest` · TC-11 a decline keeps its reason |
| TC-12 | `CardTerminalTest` · TC-12 a lost callback is settled by the status after 15 seconds, with one charge<br>`OrderViewModelTest` · TC-12 and TC-13 end with one order, one payment and one charge |
| TC-13 | `CardTerminalTest` · TC-13 the real terminal's double callback gives one approval and one charge |
| TC-14 | `OrderUploadTest` · TC-14 three offline sales upload in order once the network returns |
| TC-15 | `OrderUploadTest` · TC-15 an app killed after the server saved the order gets the first number back<br>`OrderUploadTest` · TC-15 HTTP 500 after the save is retried and accepted as a duplicate<br>`FakeCafeApiTest` · TC-15 a client killed after the save gets the same order back as a duplicate |
| TC-16 | `OrderUploadTest` · TC-16 a failed order survives a relaunch and Retry leaves one record and one charge |
| TC-17 | `OrderViewModelTest` · four tests that start with TC-17: rotation, a terminal that still knows the charge, one that forgot it, and termination before the paid order is saved |
| TC-18 | `DailySummaryTest` · TC-18 the summary of 20 November 2026 matches Q1 to Q3 |

### Answers

`AnswersTest` and `SeedSalesTest` print the evidence for Q1-Q6. The command is in [ANSWERS.md](ANSWERS.md).

### Reconciliation

`ReconciliationTest` sells one day with a split payment, a decline, a lost callback, a double callback, a cancelled order and five failed uploads. It then checks that Room, the receipts, the terminal's attempts, the server's orders and the summary agree with each other and with totals worked out by hand. It runs with catalog version 1 and with version 3.

### Changed catalog

- **Other values:** version 3 has other ids, prices, limits, VAT and promotions. The validator, pricing, catalog storage and reconciliation tests use it with their own expected results.
- **Other ids, whole suite:** `scripts/test-changed-catalog.sh` copies the project to a temporary folder and renames the Appendix A product, option, group, size, category, rule and promotion ids and the coupon code, in the fake server's data and the tests only. App code that knows an old one then fails the suite. The prices stay the same, so the expected amounts still hold.

### Results, 24 December 2026

| Run | Result |
| --- | --- |
| `./gradlew test` in a new clone, without the build cache | 110 tests, 0 failures |
| `./scripts/test-changed-catalog.sh` | 110 tests, 0 failures |
| Both again after adding `AnswersTest` | 114 tests, 0 failures each |
| The same script after writing `"BEVERAGE"` into the pricing code on purpose | 45 failures, so it does catch this |

## Device run, 24 December 2026

Android 15 (API 35) emulator, `sdk_phone64_x86_64`, debug build. The fake server was set to 25 November 2026 15:30, a day without sales, and to never fail unless a step says otherwise. After each step the saved rows were read with `sqlite3`.

| Check | Steps | Outcome |
| --- | --- | --- |
| Offline checkout, clock moved back (TC-09, TC-06) | Set the phone to 19 Nov 10:00 and turn on airplane mode. Sell the TC-06 cart with DEVS10. | Happy hour applied, payable 1,094.00, receipt `T1-20261125-0001`. |
| Rotation and lost callback (TC-12, TC-17) | In that sale charge 677 by card, rotate at once, rotate back, wait 15 s, then take 500 cash. | "Waiting for card" stayed on screen. One card payment with the same ref, approved by the status check. Change 83. |
| Offline restart, clock moved forward (TC-09) | Still offline, close and reopen the app and sell a Veg Wrap. Set the phone to 1 Dec 2027 and sell a Brownie. | "1 not synced" after the restart. Receipts 0002 and 0003, both on 25 Nov. |
| Reconnect (TC-14) | Turn airplane mode off while reading Room five times a second. | The three orders became synced one by one, 0001, 0002, 0003. |
| Decline and double callback (TC-11, TC-13) | Sell a Veg Wrap: charge 13, then 55, then take 220 cash. | "Card declined: INSUFFICIENT_FUNDS" with 273 still due. Then one approved payment of 55 and 2 change. |
| Five failures and Retry (TC-16) | Force HTTP 500 after save for 5 calls and sell a Croissant by card. Wait, close and reopen the app, turn on airplane mode, tap Retry upload, reconnect. | "Upload failed" with 5 tries after about two and a half minutes, and still there after reopening. Retry set it to "Paid, not synced" with 0 tries. It synced with the same client id, receipt and card payment. |
| Process death (TC-17) | Sell a Veg Wrap, charge 77, and `kill -9` the app while it waits. Reopen it. | "Card result unknown, do not charge again", with the same ref. Check again changed nothing. After recording "approved", 200 cash finished the sale with one card payment. |
| Clock moved back while online (TC-09) | Set the phone to 19 Nov, refresh the menu and open the summary. | The summary still opened on 25 Nov. |
| Summary and rotation (TC-18) | Compare the summary with sums over the Room rows. Rotate. | 7 orders, 2,355.00 payable, 1,230.00 cash, 1,125.00 card, Croissant ×4, 0 not synced. Room gave the same. 6 card attempts had 6 different refs. |

A second Croissant sale, `-0004`, was reopened after 4 failed uploads. Reopening ends the forced failures, so it synced on its next try. The sale used for TC-16 is `-0005`.

What the device cannot show, and which JVM test does:

- **Terminal attempts and the server's records:** the app does not show them, so on the device only their effect in Room was checked. `ReconciliationTest` reads both.
- **`duplicate = true` after a kill:** the fake server ends with the process. The TC-15 tests keep it alive.
