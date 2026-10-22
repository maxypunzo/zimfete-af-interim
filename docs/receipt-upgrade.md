# Physical receipts and account top-ups

Normal startup now uses the current schema with `afs.legacy-upgrade.enabled=false`. A fresh database has no MEMBER table or obsolete account columns. The old Kuodza correction argument is unnecessary for the clean database and should be removed from the IntelliJ run configuration. The migration and correction sections below apply only when deliberately reopening a legacy backup; enable `afs.legacy-upgrade.enabled=true` first in that case.

Use **Pay opening-fee balance** on the existing account or the client's account row. Opening another account creates another number.

For a $35 physical payment with a $5 opening-fee balance:

1. Select the original account and its existing project.
2. Enter total Amount **35** and the physical receipt number, including leading zeros.
3. Fill Opening-fee allocation **5** and Project deposit allocation **30**.
4. Save once. The account activates, the project receives $30, and cash reports include $35.

Leave both allocation fields blank for a single-purpose receipt. Positive deposits always require the physical number. Split payments require an explicit account and project. The system never creates a project as part of a split payment. Reversing either allocation reverses the whole physical payment.

## Storage and reporting

`receipt_payment` is the physical receipt header, with a unique branch and normalized receipt-number key and the total payment. Existing `receipt` rows are allocation lines linked through `payment_id`. Their amounts sum to the payment total. Receipt dates, payer links, method, reference, source and audit history remain on these lines. Capture is transactional, so a rejected allocation rolls back the entire payment. Case-insensitive duplicate physical numbers remain reserved after reversal.

Existing queries, deposit registers and cash reports sum allocation amounts. The print view shows every allocation and the payment total once. The master export's All receipts sheet contains allocation amounts, physical-payment IDs and original allocation IDs; sum Amount for totals, never multiply a payment total by its allocation count.

District returns use one row per physical payment. For a split, Type must be ACCOUNT_OPENING, Amount is the full payment, and Opening Allocation, Deposit Allocation and Project ID are required. Obtain Project ID from the Accounts sheet. Both account and project must already exist. The Summary sheet separates fee income from project deposits. Reimporting the physical number skips the whole row. Older return templates remain supported for single-purpose payments.

## Existing H2 database upgrade

Stop the app and copy the data folder as a backup before the first start of the updated version. Keep the existing file database and Hibernate `ddl-auto=update` configuration.

Before Hibernate initializes, the upgrade checks for obsolete ASSET_ACCOUNT columns. If present, it makes STATUS, MEMBER_ID, ACCOUNT_NO and OPENED_DATE optional and gives TOTAL_DEPOSITED and TOTAL_REPAID defaults of zero. Existing values, columns and tables are retained; no fake member IDs are assigned. The upgrade is repeatable.

After Hibernate adds the payment table and relation, existing receipt rows receive one payment header each. Receipt IDs, numbers, amounts and history remain intact. This data migration is transactional and repeatable. Ambiguous legacy duplicate physical numbers within a branch stop the upgrade for explicit correction rather than combining unrelated payments.

After that backfill commits, the upgrade removes legacy UNIQUE constraints or unique indexes on RECEIPT(BRANCH_ID, RECEIPT_NO), whose rows now represent allocations. It first verifies the replacement unique constraint on RECEIPT_PAYMENT(BRANCH_ID, NUMBER_KEY) and that every receipt is linked to a matching header. Other constraints, indexes and records remain. This separate step avoids H2 DDL committing the backfill transaction and runs before the Kuodza correction.

The automated tests use separate in-memory databases; they do not upgrade the live file database.

## Mistaken account correction

Before reassigning a historical payment, identify the original and accidental clients/accounts, the receipt number and amount, and all dependent projects/payments. No identities are guessed. Do not reverse and recreate the same physical receipt or delete the accidental client blindly. A targeted reassignment must preserve the payment and allocation IDs, record the correction, recalculate affected balances and check dependencies before closing the accidental account.

The Kuodza correction has been prepared from the inspected records and the user's confirmation: original MRW2601ME, accidental MRW2602ME, initial $45 on 4801, actual second payment $35 on 4802. It combines the $5 retry (MRW-R000002) and the $30 deposit under 4802 on the original account and its irrigation project, reverses the duplicate $5 captured as 4208, cancels the now-empty accidental project, and closes the accidental account. Original allocation IDs and audit history remain. The retry's original incorrect date and number are recorded in its correction note; its payment date becomes 8 October 2026. The generated header remains as a superseded audit record and its number stays reserved.

Stop the previous app, back up the data folder, and start the updated app once with `--afs.correct-kuodza-receipt-4802=true`. The switch is disabled by default. It runs after the general receipt upgrade and checks the exact client, accounts, payment dates, amounts, methods, references, receipt numbers, projects and dependency counts before mutation. Any discrepancy aborts the correction transaction. Successful repeat runs do nothing. Remove the switch after the correction. Do not keep operating the old app against the upgraded database, because it does not understand whole-payment reversals.
