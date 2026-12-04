# Daily expenditure and district returns

Restart the application after installing this update, then download fresh district templates. Existing receipts and expenditure remain in place. Existing seven-column expenditure files remain supported; they retain their original treatment as USD operating expenditure. The updated roster includes Seke (SEK), alongside the seven previously configured branches. Startup checks for existing branch names/districts before adding it.

## What the clerk fills

The workbook opens on **Daily return**. Use all three input sheets:

| Sheet | What to enter |
| --- | --- |
| Receipts | Each physical receipt, client, purpose and amount. These create the client's transactions. |
| Expenditure | One line per payment: actual payment date, stable voucher/internal reference, category, purpose, recipient, USD amount, clerk, report date, payment kind, currency and notes. |
| Daily return | One declaration per branch/date: date written on the source, physical/phone inquiries, reported total collections, reported total expenditure/payments, clerk and notes. These are reconciliation controls and never create transactions. |

Enter **0 only when confirmed**. If there was no expenditure, enter 0 in Daily return and leave Expenditure empty. A blank amount or missing daily return means unknown/not submitted, not confirmed zero. Leave unknown inquiry counts blank.

Reported collections include fees, customer deposits and repayments. Receipt counts are transaction counts, not necessarily distinct people. Deposits and repayments remain separate from earned income.

## Expenditure and ambiguous payments

In a fresh template, each payment needs **Currency** and **Payment Kind**:

- `OPERATING`: a confirmed operating expense.
- `REVIEW`: an unclear payment or claim. Its amount and reported wording are retained, but it stays outside confirmed operating expenditure and confirmed outflows. The report shows it separately.

For an item such as “Account $60”, retain that wording, choose REVIEW, and ask who received it, what it paid for and whether it is an expense, transfer, banking or another type of payment. After confirmation as an operating expense, use **Expenditure → Confirm as operating expenditure**, select the category and record the evidence. This preserves the original amount, date and reference and records the reviewer. Transfers and banking must not be confirmed as operating expenses.

Use the project workflow for approved project disbursements. Do not enter the same loan payment again as an operating expense.

The ledger uses USD. Foreign-currency entries are held as import errors until the currency/conversion is verified and a USD entry is supplied. No exchange rate is guessed. Resolve whether wording such as “quachas” is a supplier name or a currency before posting.

## Delayed reporting and duplicate prevention

**Date** on Expenditure is when the payment occurred. **Report Date** is when it was reported (blank means the same day).

For a Saturday transport payment mentioned on Monday, keep Saturday's payment date and enter Monday as Report Date. Keep one stable reference, for example `EXP-MRE-20261024-01`. Re-importing the same reference does not count it again. Reusing it with a different date, amount, recipient or purpose produces a review error. Do not renumber an existing payment to force an import.

Cash/expense reports use the actual payment date. Declaration reconciliation uses Report Date, so the late-reported item can be checked against Monday's declaration without moving Saturday's expense into Monday.

## Source dates and corrections

The confirmed report date and source date must agree. A source marked 26/10/2025 is not silently assigned to 26/10/2026. Obtain confirmation from the clerk, keep the evidence in notes, and use the confirmed date.

Repeating an identical daily declaration is skipped. A different declaration for the same branch/date is not silently overwritten. Open **Daily declaration**, load the existing branch/date, choose correction and record the reason/evidence. The previous totals, inquiries, source date, notes, reviewer and reason remain in correction history. Changing a declaration does not change any receipt or payment.

## Reporting

Daily reports, their WhatsApp text and monthly reports show:

- Received versus expected branch-day returns, missing reports and follow-up items.
- Known physical/phone inquiry totals; blank counts remain unknown.
- Declared collections/payments compared with captured receipts and itemised payments.
- Confirmed operating costs, loan disbursements and payments awaiting classification separately.
- Original payment dates and delayed-reporting exceptions.

Monthly Excel includes **Return coverage** and **Payment detail** sheets. Coverage uses the configured operating roster and calendar days through today; check the roster and reporting period when interpreting monthly completeness.

Collections less recorded outflows is a reconciliation difference, not a confirmed closing cash balance or profit. Missing returns and unclassified payments can leave figures incomplete. Reconcile opening cash, banking, transfers and supporting payment records separately.

The pasted WhatsApp examples are not automatically imported, and the disputed dates and classifications are not assumed to be corrected.
