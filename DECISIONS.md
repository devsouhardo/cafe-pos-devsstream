# Decisions

Each decision is written here, in 2-5 lines, before the part it covers is built.
Each checkpoint is answered by hand, without code.

## Decision points

### D1. Server time: source, offline use and app restart

- **Source:** every API reply carries server time. The app saves the latest one with the phone's time since boot (`elapsedRealtime`) and boot count. Server time now is the saved time plus the time since boot that has passed. The phone's date and time setting is never read, so changing it has no effect.
- **Offline and app restart:** the saved reading keeps working for as long as the phone stays on, including sleep. It can run behind by up to the delay of that reply (about 2 s), never ahead.
- **Reboot or first use:** time since boot restarts, so there is no trustworthy time until one API call succeeds. Until then the menu can be viewed, but orders cannot be priced or paid. A short, visible stop is better than a receipt with the wrong date, which cannot be corrected later.
- **One moment per action:** pricing uses one server time for the whole order. On payment, `paidAt`, the business date and the receipt number all come from one reading, so midnight cannot split them.

### D2. Order states, transitions and what the cashier sees

- **Order:** `AWAITING_PAYMENT` → `PENDING_SYNC` once approved payments cover the payable → `SYNCED` on a server reply, or `FAILED` after 5 failed uploads. Retry moves `FAILED` → `PENDING_SYNC`. `AWAITING_PAYMENT` → `CANCELLED` is allowed only while no card payment is approved, pending or unknown, because the terminal has no refund. No order is ever deleted.
- **Payment:** cash is saved as `APPROVED`. A card payment is saved as `PENDING` before the charge, then becomes `APPROVED`, `DECLINED`, or `UNKNOWN` if the 15 s status check settles nothing. `UNKNOWN` can still become `APPROVED` or `DECLINED`; those two are final. Another try is a new payment with a new ref.
- **Payment unresolved:** "Waiting for card" (`PENDING`) has no actions. "Card result unknown, do not charge again" (`UNKNOWN`) offers Check again, or recording the result shown on the terminal; the app never recharges by itself. After a decline the cashier sees the reason and the amount left, and can take another tender or cancel.
- **Upload unresolved:** the sale is done and the receipt is valid in every case. The cashier sees "Paid, not synced" (`PENDING_SYNC`, no action needed), "Synced", or "Upload failed" (`FAILED`) with Retry, which only uploads again and never touches payment.
- **Upload queue:** paid orders are sent one at a time, by `orders.id`, when there is a network. An unpaid order is not in the queue. If an upload fails, the later orders wait behind it, with a growing delay (10 s, 20 s, 40 s…) between tries.
- **What counts as a failure:** an error reply or no reply, saved per order. An upload cut off because the app closed or the network was lost is not counted. At 5 failures the order becomes `FAILED`, keeps all its data, and the next order goes at once, so one bad order cannot hold up the rest. If it is retried later, it arrives after them; its receipt and `paidAt` still show when it was sold.
- **Retry:** one write moves the order from `FAILED` to `PENDING_SYNC` and sets its failures back to 0, so it gets five new tries. It applies only while the order is `FAILED`, so a second tap changes nothing. The upload is built from the same saved row, with the same client id, so a server that already has the order answers `duplicate = true`.
- **Not synced count:** paid orders that are `PENDING_SYNC` or `FAILED`. The menu shows it, because a failed upload needs the cashier. The order history lists every saved order, newest first, including unpaid and cancelled ones.

### D3. When the client order id and card ref are created and stored

- **Client order id:** a random UUID, created once when checkout starts, together with the fixed prices. Nothing is stored yet, because no money has moved: going back or losing the app here returns to the cart. The first payment writes the order, its lines and that payment in one transaction. Every later step and upload uses the stored id.
- **Card ref:** a new random UUID for each attempt. It is committed as a `PENDING` payment first, and only then is the terminal called. If the app dies at any point after that, the ref is on disk and the app asks the terminal about it instead of charging again.
- **Paid:** the last approval, `PENDING_SYNC`, `paidAt`, the business date and the receipt number are one transaction, and Done is shown only after it commits. If it fails, a card stays `PENDING` and is checked again; for cash the cashier taps again.
- **Repeated events:** a payment is accepted only if the order's payments are still the ones the cashier was looking at, and no card is unresolved. A second tap or a second card callback changes nothing.
- **Card approved after a reboot, still offline:** the approval is saved at once, but the order gets its date and receipt only when server time is known again (D1).
- **Reopening the app:** an unfinished order opens by itself, before a new checkout can start. Its card ref is looked up, never charged. APPROVED or DECLINED is saved. NOT_FOUND becomes `UNKNOWN`, and the cashier reads the terminal and records the result.
- **Paid while the app was closing:** the open order's id is kept with the cart. If that order turns out to be paid, its receipt is shown and the cart is emptied, so the same cart cannot be sold twice.

### D4. Split payment: tender order and a decline after cash is taken

- **Card first, cash last:** a card can be declined and the terminal has no refund, while cash can always be handed back. A card may cover all or part of what is due, in whole BDT. Cash must cover everything still due, so taking it always finishes the order. For 1,094 BDT: 600 by card, then 500 cash, which pays the last 494 and gives 6 change.
- **Cash and change:** the payment stores the part applied to the sale (494) and the cash handed over (500). Change is the difference, and is never counted as sales.
- **Cash handed over before a card decline:** the app has not recorded it, because it takes cash only when that finishes the order. The cashier keeps it aside until the card is settled. After a decline they take cash for the full amount due, try a card again, or hand the cash back and cancel.
- **Decline after another card was approved:** the approved part stays and only the rest is due, by card or cash. The order can no longer be cancelled, as the app cannot return card money.
- **Cancelling:** going back from checkout after nothing but declines marks the order `CANCELLED` and returns to the same cart. Checking out again starts a new order.

### D5. Catalog changes while orders are unsynced: which prices are sent and printed

- **Unsynced orders keep their sale prices:** when checkout starts, the names, prices, discounts, VAT and catalog version are copied into the order. The screen, the receipt and every upload attempt read that copy, never the catalog. A Latte sold at 220 BDT under version 1 is still shown, printed and sent at 220 with `catalogVersion = 1` after version 2 arrives, because that is what the customer paid.
- **Open cart:** nothing is agreed yet, so the whole cart is priced with the active catalog and follows a refresh until checkout starts. One order never mixes two versions. A line whose product, size or option is gone must be changed or removed first.
- **Refresh:** the app asks for the catalog when it starts and when the cashier taps Refresh. A good reply replaces the saved catalog in one write, and a failed one changes nothing, so the last good catalog keeps working offline.
- **First launch:** there is no built-in menu, since it could be out of date and orders need server time anyway (D1). The app shows "Loading menu", or an explanation with Try again until the first call succeeds.

### D6. Room schema and JSON shapes

- **Tables:** `orders` 1–n `order_lines` 1–n `order_line_options`, and `orders` 1–n `payments`, with foreign keys that block deletes. `orders.id` autoincrements and gives the upload order. Names, prices and the full breakdown are copied into the order, so a catalog change cannot alter an old sale. `catalog_cache` is one row holding the last good catalog as JSON, since it is always read whole.
- **Unique:** `orders.clientOrderId`, `orders(businessDate, receiptSequence)`, `orders.serverOrderNo`, `payments.cardRef`, `order_lines(orderId, position)`, and `order_line_options(lineId, optionId)`. Receipt fields stay null until the order is paid; SQLite allows many nulls in a unique index.
- **Catalog JSON:** `{serverTime, catalog: {version, vatBasisPoints, products[], modifierGroups[], rules[], promotions[]}}`. Products list their sizes and group ids; rules and promotions carry a `type`. Limits, percentages, times and ids are all data, and when two order discounts tie, the one listed first wins.
- **Order JSON:** `{clientOrderId, receiptNumber, catalogVersion, times, lines[], breakdown, payments[]}` with the saved prices and only the approved payments. The reply is `{serverOrderNo, serverTime, duplicate}`.
- **Units:** money is Long poisha, percentages are basis points (5% = 500), times are epoch milliseconds in server time, and the business date is `yyyy-MM-dd` in Asia/Dhaka.
- **Seed sales (Appendix B):** every app start adds O1-O6 with fixed client ids, `seed-20261120-O1` to `-O6`, in one transaction, and skips any that are already saved. They are saved as `SYNCED`, with the number the server would give, because they are past sales: they never enter the upload queue or the not synced count, and the fake server does not get them. No terminal is called, so the card payments have a ref but no auth code.
- **Seed receipts:** they take the next numbers of 20 November in server time order (O1, O5, O2, O6, O3, O4), like any other sale. A new database gives them 0001-0006 and the next sale that day 0007. If that day already has sales, those keep their numbers and the seeds follow. A skipped seed takes no number.
- **Daily summary:** one query over the orders of one business date, so every figure comes from the same moment. An order has a business date only once it is paid, so unfinished and cancelled ones are left out. Payable, units and tenders are each added up on their own, so an order with many lines or payments is counted once. Cash and card are the approved amounts, without change.
- **Top item:** the product with the most units, all sizes together and free units included. In a tie, the first name in the alphabet is shown.
- **Which day:** the server's day in Dhaka, moving on at midnight, until the cashier picks another. "Not synced" here covers only the day shown; the menu and the order history count every day.

## Checkpoints

### C1. Money in a Double, and rounding a VAT of 47.025 BDT

A Double stores binary fractions, and 1,094.31 has no exact one: the stored value is 1,094.30999999999994…. Each sum or percentage can add a little more error, so two totals that should match may differ, and a value that should sit exactly on a half can land just below it and round the wrong way.
Long poisha has no such gap: 1,094.31 BDT is the whole number 109,431.
By hand: 5% of 940.50 BDT is 94,050 × 500 ÷ 10,000 = 4,702.5 poisha. That is exactly half, and half goes up, so the VAT is 4,703 poisha = 47.03 BDT. As a Double, 47.025 is stored as 47.02499999999999857…, which rounds to 47.02, one poisha short.

### C2. Card callback: once, twice, never, after cancellation

Each charge has one empty result slot. The first answer fills it, whichever thread it comes from, and every later answer is ignored.

- **(a) Once:** the callback fills the slot and the waiting checkout gets Approved with its auth code, or Declined with its reason.
- **(b) Twice:** the first callback fills the slot. The second finds it full and does nothing, so there is one result and one payment.
- **(c) Never:** after 15 seconds the app asks the terminal for the status of that ref, which never charges. APPROVED or DECLINED is the result, without an auth code or reason because the status has none. NOT_FOUND is Unknown, not a decline: the money may have been taken, so the app does not charge again. If the callback arrives during this check, whichever fills the slot first wins.
- **(d) After cancellation:** cancelling stops the waiting, not the terminal, so the money may still be taken. The late callback fills a slot nobody reads: nothing crashes, and nothing is saved from it. The payment is still `PENDING` on disk with its ref (D3), so the app asks for its status later instead of charging again.

### C3. The POST reaches the server but the app is killed before the response

Say order 7 has client id `K`, and its row says `PENDING_SYNC` with no server order number.

1. The app posts order 7. The server saves it under `K` with a server order number, and replies.
2. The app is killed before the reply arrives. The row on disk has not changed, so the app does not know that the server has the order. No failure is counted, because nothing was left running to count it.
3. On relaunch the app finds order 7 still `PENDING_SYNC` and posts it again, built from the saved row: same `K`, receipt, prices and payments. No card is charged, because an upload never touches payment.
4. The server already has `K`. It saves nothing new and replies with the first server order number and `duplicate = true`.
5. The app treats that as success: it saves the number and `SYNCED` in one write. There is one sale in the app and one on the server.

A kill between steps 4 and 5 only repeats steps 3 and 4. An HTTP 500 after the save is the same case, except that the app is alive to count one failure. A new id for each attempt would have made a second sale in step 4.

### C4. Phone clock says 19 November while offline: which day does a sale belong to

The sale belongs to 20 November, the server's day in Dhaka. The phone's date is only a setting that anyone can change.
Suppose the last reply said 20 November 15:00 and the phone has counted 30 minutes since then. It is 20 November 15:30, whatever the phone's calendar shows, so happy hour applies, the coupon is checked against that time, and the receipt starts `T1-20261120-`. Closing and reopening the app changes nothing, because the reply and the count are both kept.
If the phone was also switched off, the count is lost and 19 November could be right or wrong. The app then waits for one server reply instead of guessing. Orders already paid keep the date they were given.
