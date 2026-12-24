# Decisions

Each decision is written here, in 2-5 lines, before the part it covers is built.
D2, D3 and D6 were shortened to five lines on 24 December 2026, after the work. No decision changed: the details are in the README, and `git log -p DECISIONS.md` has the first texts.
Each checkpoint is answered by hand, without code.

## Decision points

### D1. Server time: source, offline use and app restart

- **Source:** every API reply carries server time. The app saves the latest one with the phone's time since boot (`elapsedRealtime`) and boot count. Server time now is the saved time plus the time since boot that has passed. The phone's date and time setting is never read, so changing it has no effect.
- **Offline and app restart:** the saved reading keeps working for as long as the phone stays on, including sleep. It can run behind by up to the delay of that reply (about 2 s), never ahead.
- **Reboot or first use:** time since boot restarts, so there is no trustworthy time until one API call succeeds. Until then the menu can be viewed, but orders cannot be priced or paid. A short, visible stop is better than a receipt with the wrong date, which cannot be corrected later.
- **One moment per action:** pricing uses one server time for the whole order. On payment, `paidAt`, the business date and the receipt number all come from one reading, so midnight cannot split them.

### D2. Order states, transitions and what the cashier sees

- **Order:** `AWAITING_PAYMENT` → `PENDING_SYNC` once approved payments cover the payable → `SYNCED` on a server reply, or `FAILED` after 5 failed uploads. `AWAITING_PAYMENT` → `CANCELLED` only while no card payment is approved, pending or unknown, because the terminal has no refund. No order is ever deleted.
- **Payment:** cash is saved as `APPROVED`. A card payment is saved as `PENDING` before the charge, then becomes `APPROVED`, `DECLINED`, or `UNKNOWN` if the 15 s status check settles nothing. `UNKNOWN` can still become either of the other two, which are final. Another try is a new payment with a new ref.
- **Payment unresolved:** "Waiting for card" (`PENDING`) has no actions. "Card result unknown, do not charge again" (`UNKNOWN`) offers Check again, or recording the result shown on the terminal. After a decline the cashier sees the reason and the amount left, and can take another tender or cancel.
- **Upload unresolved:** the sale is done and the receipt is valid. The cashier sees "Paid, not synced" (`PENDING_SYNC`), "Synced", or "Upload failed" (`FAILED`) with Retry, which sets it back to `PENDING_SYNC` with five new tries, the same client id and no new charge. The menu counts `PENDING_SYNC` and `FAILED` as not synced.
- **Upload queue:** paid orders go one at a time, by `orders.id`, when there is a network. An error reply or no reply counts as a failure, and later orders wait behind it. At 5 failures the order is `FAILED` and the next one goes, so one bad order cannot hold up the rest.

### D3. When the client order id and card ref are created and stored

- **Client order id:** a random UUID, created once when checkout starts, together with the fixed prices. Nothing is stored yet, because no money has moved. The first payment writes the order, its lines and that payment in one transaction, and every later step and upload uses the stored id.
- **Card ref:** a new random UUID for each attempt. It is committed as a `PENDING` payment before the terminal is called, so if the app dies the ref is on disk and is looked up instead of charged again.
- **Paid:** the last approval, `PENDING_SYNC`, `paidAt`, the business date and the receipt number are one transaction, and Done is shown only after it commits. If server time is not known after a reboot, the approval is saved at once and the date and receipt follow when it is (D1).
- **Repeated events:** a payment is accepted only if the order's payments are still the ones the cashier was looking at, and no card is unresolved. A second tap or a second card callback changes nothing.
- **Reopening the app:** an unfinished order opens by itself, before a new checkout can start, and its card ref is looked up. `NOT_FOUND` becomes `UNKNOWN`, and the cashier records what the terminal shows. The open order's id is kept with the cart, so a cart that turns out to be paid is emptied and cannot be sold twice.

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

- **Tables:** `orders` 1–n `order_lines` 1–n `order_line_options`, and `orders` 1–n `payments`, with foreign keys that block deletes. `orders.id` autoincrements and gives the upload order. Names, prices and the breakdown are copied into the order. `catalog_cache` is one row holding the last good catalog as JSON.
- **Unique:** `orders.clientOrderId`, `orders(businessDate, receiptSequence)`, `orders.serverOrderNo`, `payments.cardRef`, `order_lines(orderId, position)`, and `order_line_options(lineId, optionId)`. Receipt fields stay null until the order is paid; SQLite allows many nulls in a unique index.
- **JSON:** the catalog is `{serverTime, catalog: {version, vatBasisPoints, products[], modifierGroups[], rules[], promotions[]}}`, with every limit, percentage, time and id as data. An order is `{clientOrderId, receiptNumber, catalogVersion, times, lines[], breakdown, payments[]}` with approved payments only, and its reply is `{serverOrderNo, serverTime, duplicate}`. Money is Long poisha, percentages are basis points, times are epoch milliseconds in server time.
- **Seed sales (Appendix B):** every app start adds the missing ones of O1-O6, found by fixed client ids, in one transaction. They are past sales, so they are saved as `SYNCED` and never uploaded. They take the next receipts of 20 November in server time order: 0001-0006 in a new database.
- **Daily summary:** one query over the paid orders of one Dhaka business date, so every figure comes from the same moment. Payable, units and tenders are each added up on their own, so an order with many lines or payments counts once. Free units count as sold, a tie shows the first name, and change is left out.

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
