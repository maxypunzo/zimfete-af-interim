# Rebuilding from matched historical sources

The reconstruction report and all personal source extracts are kept privately under `data-backups/reconciliation-20261011/`. They are excluded from Git. The CSV records every primary receipt, scanned form and signed loan page, along with supporting workbook references, matching evidence, posted amounts and reasons for manual review.

Matched physical cash receipts use `Receipt.SOURCE_RECONCILED`. `recordedPayer` preserves the receipt-book payer separately from the beneficiary. A receipt can retain corroborated cash while its client, account or project allocation is pending; it must not credit a guessed balance. Unknown payment methods, clerks, registration dates and subscription months stay blank. Historical requests with an unverified lifecycle use `HISTORY_REVIEW`; their project page provides an evidence-required confirmation that they are still saving. Signed original debt facts are documentary evidence, not certified current loan balances.

A reviewed JSON manifest contains `clients`, `accounts`, `projects` and `payments`. Each physical payment has its issuing branch, original number, date, amount and one or more allocations. Allocation totals must equal the physical payment total. The offline helper imports into a new stage, copying only current branch settings. It checks every physical receipt's date, branch and amount, all cash totals, derived opening fees and known corrections, then exercises production reports, exports and every reconstructed record's detail screen.

Run Maven tests first, then use the guarded helpers from the repository root:

```powershell
mvn test -q
java scripts/RunMatchedDatabase.java build target/unique-new-stage data-backups/reconciliation-20261011/manifest.json
```

The helper refuses to overwrite an existing staged database. Java source launch obtains the dependency classpath from the tested Maven runtime without exposing credentials. The production properties file is selected explicitly, `ddl-auto=update` is enforced, and legacy upgrades/corrections are disabled. A `verified.txt` marker is written only after successful database and production-screen checks and shutdown.

When the app is stopped and the verified stage is unlocked, activate with:

```powershell
./scripts/Activate-CleanDatabase.ps1 -StagePath target/unique-new-stage
java scripts/RunMatchedDatabase.java verify data data-backups/reconciliation-20261011/manifest.json
```

Activation resolves and validates all paths within this repository, checks exclusive access, archives the whole old `data` folder, copies the replacement and verifies both SHA-256 hashes. It restores the old folder if the copy verification fails. Verification opens and closes the configured replacement through the production application and repeats its assertions/screens.

For subsequent manual corrections, verify the physical receipt, beneficiary, project and period first. Update or allocate the existing imported physical receipt instead of adding the full cash amount again. The reconstruction is incomplete until held receipts, historic outflows and loan/subscription positions are independently verified. Reported net cash represents the imported transactions; it is not a certified historic bank/cash balance.

Missing contact details, national IDs or membership categories do not block a uniquely matched client and receipt. Import the verified identity and receipt, leave unconfirmed profile fields blank or UNKNOWN, and list them for later profile editing. Conflicting beneficiaries, uncertain payments, dates or allocations still need separate verification. User-confirmed receipt 4803 is one straight $35 deposit; Kuodza's matched project deposits are $255 and opening fees $50.
