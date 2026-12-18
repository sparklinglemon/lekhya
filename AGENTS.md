# AGENTS.md

Guidance for agents working in this repository. User-facing behaviour is in README.md.

## What the app is

Lekhya is an Android app (Kotlin, `minSdk` 26, package `dev.sprklmn.lekhya`). It reads the SMS
alerts that Indian banks send, turns them into transactions, and totals spending and income per
month. All data stays on the device. The app is gaining bank email reading, because banks no longer send an
SMS for small payments. Its only network use is a TLS connection to the user's IMAP server, in the `mail/`
package. There is no Lekhya server, and none may be added.

## Module map

All code is under `app/src/main/java/dev/sprklmn/lekhya/`.

- `parser/`: SMS parsing. Plain Kotlin with no Android dependencies. `Patterns.kt` holds the
  generic rules. `BankTemplates.kt` holds per-bank overrides. Add an override only when the
  generic rules get a bank wrong.
- `data/`: Room database (`AppDatabase.kt`), entities (`Entities.kt`), DAOs, `Repository.kt`,
  dedup (`Dedup.kt`), totals (`MonthTotals.kt`, `DayTotals.kt`), refunds and groups
  (`MoneyBack*.kt`, `RefundLedger.kt`, `Groups.kt`), accounts (`Accounts.kt`), recurring
  payments (`Recurring.kt`), CSV export, and money helpers (`Money.kt`).
- `sms/`: inbox scan and live SMS receiver.
- `mail/`: the only package allowed to use the network. An IMAP client over TLS (`MailServer`, `ImapSession`,
  `ImapWire`) and a message reader that turns an email into plain text (`MailText`). Plain Kotlin with no UI.
- `notify/`: payment notifications and dismissal of the SMS app's notifications.
- `categorize/`: category guesses, rules and the resolver.
- `ui/`: screens and `MainViewModel.kt`.

Tests live in `app/src/test/java/dev/sprklmn/lekhya/`. `LabeledSetTest` measures parser accuracy
against `app/src/test/resources/fixtures/sms_samples.csv`; its report is in `app/build/reports/`.

## Commands

Run JVM unit tests with `--no-daemon --max-workers=1`.

```sh
./gradlew --no-daemon --max-workers=1 testDebugUnitTest
./gradlew --no-daemon --max-workers=1 testDebugUnitTest --tests '*MigrationTest'   # one class
./gradlew --no-daemon --max-workers=1 assembleDebug
```

## Money

- Store every amount as a `Long` in paise (`*Paise`, `amount_paise`). Never use `Double`.
- Format only at the display or CSV edge: `formatRupees` and `plainRupees` in `Money.kt`.

## SMS parsing

- A message counts only when a completed debit or credit verb is attached to an amount.
  Balances are removed before the amount is read.
- Every rejected message has a reason name. The labeled set in `sms_samples.csv` uses the
  same names.
- `SmsParser.RULES_VERSION` is the parsing-rules version. Bump it when a parser change must
  apply to stored messages. The app then re-parses the store once after an update.
- Duplicate checks run in this order: same SMS, same reference and amount, then same amount on
  the same account within 5 minutes.

## Stored choices

Parsed rows are derived data. User choices are stored in separate tables: categories, rules,
exclusions, descriptions, groups, refund links. Keep it that way. Choices must survive rescans,
re-parses and duplicate merges. Never write a user choice onto a parsed transaction row.

## Room migrations

- Version 1 has shipped. Every schema change needs a migration.
- Never add `fallbackToDestructiveMigration`. It would delete user choices and stored messages.
- For each change: bump `version` in `AppDatabase.kt`, add an `AutoMigration`, and add an
  `AutoMigrationSpec` when a rename or split needs one. Run a build so Room exports the schema.
- Commit the new schema JSON in `app/schemas/`.
- `MigrationTest` checks each step. Data that needs Kotlin logic runs after the migration
  (for example `Repository.convertLegacySplits`).

## Invariants

- The release manifest may request only `READ_SMS`, `RECEIVE_SMS`, `POST_NOTIFICATIONS` and `INTERNET`, plus the
  AndroidX signature permission. `INTERNET` exists for the mail reader and nothing else. Keep
  `ACCESS_NETWORK_STATE` removed.
- Only classes in `dev.sprklmn.lekhya.mail` may touch the network. Everything else must not reference `java.net`,
  `javax.net` or `android.net`. Inside `mail/`, use only a TLS client socket on port 993: no HTTP or URL
  client, no server or datagram socket, no `TrustManager` or `SSLContext` override, and no plain-text or
  STARTTLS fallback. Keep the certificate and host name checks in `MailServer.connect`.
- Do not add networking libraries, web views or analytics. A mail library is not needed: the IMAP client is
  small and written here. CI runs `scripts/check-manifest.py`, `scripts/check-dex.py` and
  `scripts/check-dependencies.sh`, and `scripts/tests/run.sh` proves each guard fails on a crafted violation.
  Change guards and their self-tests in the same pull request as any change to these rules.
- Mail credentials: store the app password only encrypted with the Android Keystore. Never put it in Room,
  preferences, logs, exception messages, CSV or backups. `MailException` messages must carry no mail content.
- Ask the server only for what is needed: search by sender, folder and date, fetch with `BODY.PEEK`, and open
  folders read-only (`EXAMINE`). Never change a flag on, move or delete a message.
- Release builds run R8 (shrinking and optimization) with `-dontobfuscate`. Keep names readable:
  `check-dex.py --classes` tells libraries apart by package name. R8 inlines library code into Lekhya's
  classes, so `check-dex.py --code` reads the debug APK, which holds the same code before R8.
- Nothing may load a class by name, since R8 removes code it sees no use of. `check-dex.py` already
  forbids `Class.forName` in Lekhya's own code.
- Every downloaded file must match `gradle/verification-metadata.xml`. After a dependency
  change, record checksums with an empty Gradle home:
  `GRADLE_USER_HOME=$(mktemp -d) ./gradlew --write-verification-metadata sha256 testDebugUnitTest assembleDebug assembleRelease :app:dependencies`,
  then run `scripts/check-dependencies.sh --update`. Never skip verification.
- The UI is dark only. Months follow the phone's time zone.
- Excluded payments stay in lists, greyed out. They leave the totals.
