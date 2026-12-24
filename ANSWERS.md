# Answers

All amounts are in BDT, worked out by hand from the original Appendix A catalog (version 1) and the Appendix B sales in a clean database.
This command prints the engine's and Room's figures for every answer, and fails if one differs:

```sh
./gradlew :app:testDebugUnitTest --tests '*SeedSalesTest*' --tests '*AnswersTest*' --rerun -Pprint
```

`SeedSalesTest` prints O1-O6 one by one, and `AnswersTest` prints the rest. P1 makes the cheapest of every three bakery units free, P2 takes 10% off beverages from 15:00 until 17:00, T1 takes 80 off from 1,000, and C1 is the coupon `DEVS10`, 10% up to 120. Only the larger of T1 and C1 applies. VAT is 5%.

## Q1. Each sale of 20 November 2026 and the day's total

| Sale | Time | Lines | P1 | P2 | Subtotal | Discount | VAT | Before rounding | Payable |
| --- | --- | ---: | ---: | ---: | ---: | ---: | ---: | ---: | ---: |
| O1 | 08:40 | 330.00 | 0.00 | 0.00 | 330.00 | 0.00 | 16.50 | 346.50 | **347** |
| O2 | 15:10 | 1,020.00 | 120.00 | 66.00 | 834.00 | 0.00 | 41.70 | 875.70 | **876** |
| O3 | 16:59 | 1,090.00 | 0.00 | 45.00 | 1,045.00 | C1 104.50 | 47.03 | 987.53 | **988** |
| O4 | 17:00 | 1,355.00 | 120.00 | 0.00 | 1,235.00 | T1 80.00 | 57.75 | 1,212.75 | **1,213** |
| O5 | 11:20 | 550.00 | 0.00 | 0.00 | 550.00 | C1 55.00 | 24.75 | 519.75 | **520** |
| O6 | 15:45 | 1,260.00 | 300.00 | 36.00 | 924.00 | 0.00 | 46.20 | 970.20 | **970** |

Day: 347 + 876 + 988 + 1,213 + 520 + 970 = **4,914 BDT** from 6 orders.

## Q2. Cash and card

| Tender | Sales | Total |
| --- | --- | ---: |
| Cash | O1 347 + O3 488 + O5 520 + O6 970 | **2,325** |
| Card | O2 876 + O3 500 + O4 1,213 | **2,589** |

O3 is split: 500 by card, and the other 488 in cash. 2,325 + 2,589 = 4,914, the total of Q1.

## Q3. Top item

**Croissant, 9 units:** O1 1 + O4 2 + O6 6. The two free ones in O6 count, because they were sold and left the shop. Next are Americano and Brownie with 4 each.

The Room query behind the Daily summary screen gives the same for 20 November 2026: 6 orders, payable 4,914, cash 2,325, card 2,589, Croissant ×9, and 0 not synced.

## Q4. O3 step by step

Three large Iced Teas and two Chicken Sandwiches at 16:59, with `DEVS10`.

| Step | Calculation | Exact | Rounded |
| --- | --- | ---: | ---: |
| Iced Tea, Large | (120 + 30) × 3 | 450.00 | |
| Chicken Sandwich | 320 × 2 | 640.00 | |
| P1 | no bakery units | 0.00 | |
| P2 | 10% of 450.00; 16:59 is still happy hour | 45.000 | 45.00, exact |
| Subtotal | 450.00 + 640.00 − 45.00 | 1,045.00 | |
| C1 | 10% of 1,045.00, under the cap of 120 | 104.500 | 104.50, exact |
| T1 | 1,045.00 reaches 1,000, but 80 is less than 104.50 | 80.00 | not used |
| After the discount | 1,045.00 − 104.50 | 940.50 | |
| VAT | 5% of 940.50 | 47.025 | **47.03**, half a poisha goes up |
| Total | 940.50 + 47.03 | 987.53 | |
| Payable | to whole BDT, half up | 987.53 | **988** |

Every percentage is rounded to the poisha as it is taken, and only the last step rounds to whole BDT.

## Q5. A card charge of 1,077 BDT

The amount ends in 77, so the terminal takes the money but never calls back.

| Second | Terminal | App | Charges |
| --- | --- | --- | ---: |
| Before 0 | Knows nothing | Saves the payment as `PENDING` with a new ref | 0 |
| 0 | `charge()` runs and its status becomes `APPROVED`. No callback is planned | "Waiting for card" | 1 |
| 1-14 | Silent. A normal approval would call back at second 2 | Still waiting. It does not charge again | 1 |
| 15 | Asked with `queryStatus(ref)`, which never charges, it answers `APPROVED` | Stops waiting and takes the payment as approved, without an auth code because the status has none | 1 |
| After 15 | Silent | The payment is saved as `APPROVED` | 1 |

**Final charge count: 1.** The test runs the real terminal class and prints each second from 0 to 16, on a virtual clock. `OrderViewModelTest` (TC-12 and TC-13) checks that this ends as one order with one payment.

## Q6. TC-06 with one more Brownie

Two large Lattes with Oat, one extra shot and Vanilla, two Croissants, and now three Brownies, at 15:30 with `DEVS10`.

| Step | TC-06, 2 Brownies | 3 Brownies |
| --- | ---: | ---: |
| Lattes, 410 × 2 | 820.00 | 820.00 |
| Croissants, 150 × 2 | 300.00 | 300.00 |
| Brownies, 120 each | 240.00 | 360.00 |
| P1 | −120.00 | −120.00 |
| P2, 10% of 820.00 | −82.00 | −82.00 |
| Subtotal | 1,158.00 | 1,278.00 |
| C1 | −115.80 | −120.00, capped from 127.80 |
| After the discount | 1,042.20 | 1,158.00 |
| VAT | 52.11 | 57.90 |
| Total | 1,094.31 | 1,215.90 |
| **Payable** | **1,094** | **1,216** |

**P1 does not change.** It frees one unit for every full three, and the bakery units go from 4 to 5: one full group either way, so still one free Brownie (120). The added Brownie is paid for. A sixth bakery unit would complete a second group and free another Brownie.

The payable rises by 122, not 120, because the coupon is now at its cap and takes off only 4.20 more, while VAT is 5.79 higher.
