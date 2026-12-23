# Decisions

Each decision is written here, in 2-5 lines, before the part it covers is built.
Each checkpoint is answered by hand, without code.

## Decision points

### D1. Server time: source, offline use and app restart

_Pending: write before #3._

### D2. Order states, transitions and what the cashier sees

- **Order:** `AWAITING_PAYMENT` → `PENDING_SYNC` once approved payments cover the payable → `SYNCED` on a server reply, or `FAILED` after 5 failed uploads. Retry moves `FAILED` → `PENDING_SYNC`. `AWAITING_PAYMENT` → `CANCELLED` is allowed only while no card payment is approved, pending or unknown, because the terminal has no refund. No order is ever deleted.
- **Payment:** cash is saved as `APPROVED`. A card payment is saved as `PENDING` before the charge, then becomes `APPROVED`, `DECLINED`, or `UNKNOWN` if the 15 s status check settles nothing. `UNKNOWN` can still become `APPROVED` or `DECLINED`; those two are final. Another try is a new payment with a new ref.
- **Payment unresolved:** "Waiting for card" (`PENDING`) has no actions. "Card result unknown, do not charge again" (`UNKNOWN`) offers Check again, or recording the result shown on the terminal; the app never recharges by itself. After a decline the cashier sees the reason and the amount left, and can take another tender or cancel.
- **Upload unresolved:** the sale is done and the receipt is valid in every case. The cashier sees "Paid, not synced" (`PENDING_SYNC`, no action needed), "Synced", or "Upload failed" (`FAILED`) with Retry, which only uploads again and never touches payment.

### D3. When the client order id and card ref are created and stored

_Pending: write before #9._

### D4. Split payment: tender order and a decline after cash is taken

_Pending: write before #11._

### D5. Catalog changes while orders are unsynced: which prices are sent and printed

_Pending: write before #5._

### D6. Room schema and JSON shapes

- **Tables:** `orders` 1–n `order_lines` 1–n `order_line_options`, and `orders` 1–n `payments`, with foreign keys that block deletes. `orders.id` autoincrements and gives the upload order. Names, prices and the full breakdown are copied into the order, so a catalog change cannot alter an old sale. `catalog_cache` is one row holding the last good catalog as JSON, since it is always read whole.
- **Unique:** `orders.clientOrderId`, `orders(businessDate, receiptSequence)`, `orders.serverOrderNo`, `payments.cardRef`, `order_lines(orderId, position)`, and `order_line_options(lineId, optionId)`. Receipt fields stay null until the order is paid; SQLite allows many nulls in a unique index.
- **Catalog JSON:** `{serverTime, catalog: {version, vatBasisPoints, products[], modifierGroups[], rules[], promotions[]}}`. Products list their sizes and group ids; rules and promotions carry a `type`. Limits, percentages, times and ids are all data, and when two order discounts tie, the one listed first wins.
- **Order JSON:** `{clientOrderId, receiptNumber, catalogVersion, times, lines[], breakdown, payments[]}` with the saved prices and only the approved payments. The reply is `{serverOrderNo, serverTime, duplicate}`.
- **Units:** money is Long poisha, percentages are basis points (5% = 500), times are epoch milliseconds in server time, and the business date is `yyyy-MM-dd` in Asia/Dhaka.

## Checkpoints

### C1. Money in a Double, and rounding a VAT of 47.025 BDT

_Pending: answer before #7._

### C2. Card callback: once, twice, never, after cancellation

_Pending: answer before #10._

### C3. The POST reaches the server but the app is killed before the response

_Pending: answer before #13._

### C4. Phone clock says 19 November while offline: which day does a sale belong to

_Pending: answer before #3._
