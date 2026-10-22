# Clean database

Normal startup uses the current entity schema and leaves `afs.legacy-upgrade.enabled=false`. It keeps `spring.jpa.hibernate.ddl-auto=update` so subsequent restarts preserve your records. Do not change it to create or create-drop for normal use.

The verified replacement retains Nicholas Kuodza on MRW2601ME with his original irrigation project, client details, and original valid allocation IDs:

| Physical receipt | Date | Opening fee | Project deposit | Total payment |
| --- | --- | ---: | ---: | ---: |
| 4801 | 1 August 2026 | $45 | $0 | $45 |
| 4802 | 8 October 2026 | $5 | $30 | $35 |

The account is active with $50 opening fee paid and $30 deposited. There is one client, one account, one project, two physical payment headers, and three allocation rows. The accidental account/project and duplicate payment are kept in the old database backup. Tsitsi Muchena is also kept only in that backup, as requested. Your seven branch configurations are retained, including MRW, MRD and HWZ; unused MRE, MDA and WED duplicates are removed. Startup recognizes existing districts rather than re-creating those duplicates.

The original database was archived to `data-backups/before-clean-reset-20261008-154842`. The replacement is active at `data/afs.mv.db`.

There is no legacy MEMBER table or obsolete STATUS, MEMBER_ID, TOTAL_DEPOSITED or TOTAL_REPAID columns on ASSET_ACCOUNT. Project balances remain on PROJECT. Physical receipt numbers are unique by branch on RECEIPT_PAYMENT; allocations share their header and cash totals count their amounts once. Capture checks the indexed normalized header number.

## Activate the verified replacement

Stop the app in IntelliJ. The activation script refuses to replace a locked or unverified database. It moves the old data folder into `data-backups/before-clean-reset-<timestamp>`, copies the verified replacement to `data/afs.mv.db`, and verifies both file hashes. If installation fails, it restores the original folder. Backups are excluded from Git.

After activation, remove `--afs.correct-kuodza-receipt-4802=true` from IntelliJ's Program arguments and start the app normally. That legacy correction is unnecessary for the clean database.

The original database remains recoverable: stop the app, archive the current data folder, and restore the backed-up folder to data. The old schema requires explicitly enabling `afs.legacy-upgrade.enabled=true` if you choose to reopen it with the new app.
