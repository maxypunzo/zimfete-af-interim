# District returns and deposit allocation

Restart the application after updating the code. The new allocation-history table is created by the existing schema-update configuration. No database reset is needed.

## Import a return

1. Open **District returns**, select the issuing branch and upload the clerk's Excel file.
2. Read **Posted**, **Already captured** and **Need attention** at the top of the page. Failed rows appear first, with the sheet, Excel row, client/account, receipt/voucher and reason. Download the attention CSV to keep a copy.
3. Correct only rejected rows and upload again. Matching receipts are skipped. A conflicting receipt number is reported for review rather than counted twice.

The **Recent upload reports** selector retains the last ten reports during the current signed-in session, including after refreshing or visiting other pages. Reports from before this feature was installed are not recoverable here; upload those files again to obtain their row reports. Logging out, session expiry or restarting the app clears the session reports. Download a CSV when you need a lasting copy.

## Find clients ready for assessment

Open **Master register → Deposits**, choose **Client project totals**, a branch and **Ready for assessment (at least 30%)**, then filter. These are cumulative project deposits; dates apply only to the individual-receipts view.

The summary links show how many projects are ready, below 30%, missing quotations or awaiting history review. An empty ready list does not imply the branch has no deposits: check these groups or select **Show all projects with deposits**. Historical projects require confirmation through the project page. Approved or running loans and closed accounts do not qualify for a new assessment. Unallocated deposits appear under **Individual receipts**.

Use `ACCOUNT_OPENING` for opening fees and `ASSET_DEPOSIT` for savings. Identify the client with an account number, national ID or an unambiguous full name. Missing contact information and membership category do not prevent asset-finance capture.

For a deposit, provide **Project ID** for an existing project, or **Asset Type** (for example `PIGGERY`, `BOREHOLE`, `WATER_SURVEY`). The importer creates a new project when needed on the client's existing account. An account can have several projects. Quotation and target date can be completed later.

A deposit whose project cannot be identified is posted as **awaiting allocation**. Its cash is counted once; it does not increase any project balance until allocated. Unknown client/account identities still require correction before posting.

`WATER_SURVEY` with `ASSET_DEPOSIT` means client savings towards a survey. A payment earned as a survey service fee belongs under `OTHER_INCOME`.

## Allocate or move savings

1. Open the deposit receipt from **Receipts**, the account statement or the deposit register.
2. Choose **Allocate deposit** or **Move deposit**.
3. Select a savings-stage project on the same account, or choose **Create a new project** and enter its type or description.
4. Record the client's reason and save.

The whole deposit allocation moves. The physical receipt number, amount, payment date, branch and cash total stay unchanged. An opening-fee portion of a split receipt remains unchanged. Both project balances and deposit thresholds are recalculated, and allocation history records the previous project, destination, amount, reason, user and time.

Opening fees, repayments, reversed receipts, unverified historical balances and money committed to an approved or running loan cannot be moved through this form. Historical projects must first be reviewed through the existing project-history workflow.

Re-importing the original return does not undo a manual project allocation.
