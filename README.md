# Lekhya

Lekhya is an Android app. It reads the payment SMS messages from Indian banks. It adds the payments for each month. All data stays on the phone. Banks no longer send an SMS for small payments, so Lekhya is learning to read the bank emails too. That work is in beta and is not switched on yet.

This is Phase 1. Lekhya reads the bank SMS messages, removes duplicates, and shows the monthly total. It includes a debug screen and a CSV export.

## Features

- Reads bank SMS messages. On first launch, Lekhya scans the whole inbox. After that, it reads each new message as it arrives.
- Finds each debit and credit. It reads the amount, the account's last 4 digits, the payee, the reference number, and the bank.
- Rejects messages that are not payments, such as OTPs, reminders, offers, and failed payments. Each rejection gives a reason.
- Removes duplicates. One payment often sends two or three messages. Lekhya counts it once.
- Shows a month at a time on Home: Spent, Money in, Net, a weekly cash flow chart, spending by category, recurring payments, and spending by account.
- Lists all payments on Transactions in one list, the newest first. The header shows the month, the number of payments, and the amount spent. Filter by direction, category, account, bank, and amount.
- Assigns categories. Lekhya guesses some categories. You can change a category, and a rule applies it to the same payee.
- Has subcategories, for example Transport > Fuel and Cabs & autos. You can add your own subcategories. A category's total includes its subcategories.
- Finds recurring payments, such as subscriptions, EMIs, and SIPs. Lekhya uses AutoPay and mandate messages, and payments of about the same amount at regular intervals. You can mark a payment as recurring or not recurring.
- Separates spending by account. An account is a bank and the last 4 digits of the account or card. You can give an account a name.
- Groups payments. A group is a label. It never changes the totals.
- Links refunds to the purchases they refund.
- Leaves payments out of the totals. Card bill payments are left out by default.
- Shows an optional notification for each new payment.
- Exports all transactions as CSV.

Lekhya uses a dark theme only.

## Privacy

- Lekhya asks for the internet permission for one reason: to read bank emails over IMAP. Email reading is not switched on yet, so this build makes no network connection.
- When email reading is on, Lekhya opens a TLS connection (port 993, no plain-text fallback) to the mail server you set up, and to no other host. It has no server of its own and sends nothing anywhere else.
- It will ask the mail server only for messages from the bank senders and the folder you choose. It will not download other mail, and it will not change or delete any message.
- It trusts only the certificates of the phone's system certificate authorities, and checks the server's certificate before it sends your password.
- Use an app password for your mail account, not your main password. Lekhya will store it encrypted with the phone's Android Keystore, and never in the database, a log, or a CSV file.
- Only the code in the mail package can open a connection. The build removes the network-state permission, and no web view, HTTP client or analytics library is in the app.
- Lekhya stores all data in its private database on the phone.
- Android backup and device-to-device transfer are off.
- Lekhya reads only bank senders. It does not store personal messages.
- Lekhya does not read your contacts.
- A CSV file leaves the phone only when you save or share it.
- CI checks each release against these rules: the permission list, the exported components, which code can reach the network, and the list of libraries.

## Install

The Play Store restricts SMS permissions. Install Lekhya as an APK file.

1. On the phone, open the latest release on GitHub.
2. Download the file `lekhya-vX.Y.Z.apk`.
3. Open the file. Allow your browser or file manager to install apps.
4. Open Lekhya. Tap **Allow SMS access**.
5. If the switch is grey, open **Settings → Apps → Lekhya**.
6. Tap **⋮**. Choose **Allow restricted settings**.
7. Go to **Permissions → SMS**. Choose **Allow**.

Each release installs over the one before it. All releases use the same signing key.

## Build

You need:

- JDK 17 or later.
- The Android SDK, platform 37 and build tools 36.0.0.

To build:

1. Set the SDK path in `local.properties`: `sdk.dir=/path/to/sdk`. Or set the `ANDROID_HOME` variable.
2. Run `./gradlew test assembleDebug`.
3. Find the APK at `app/build/outputs/apk/debug/app-debug.apk`.

For code layout, tests, and database migrations, read [AGENTS.md](AGENTS.md).

## Use

### Check a month's total

1. Open **Home**.
2. Tap a month.
3. Read **Spent**, **Money in**, and **Net**.

### Change a category

1. Tap a payment card in **Transactions**.
2. Tap **Category**.
3. Tap a category, or tap one of the subcategories shown under it.

### Add a subcategory

1. On **Transactions**, open **⋮** and choose **Settings**.
2. Tap **Categories**.
3. Tap a category, then tap **Add a subcategory**.

You can also add a subcategory when you choose a category for a payment. Scroll the category's subcategories to the end, then tap **New**.

### Mark a payment as recurring

1. Tap a payment card.
2. Turn on **Recurring**. Turn it off to show that the payments are not recurring.

To see all recurring payments, tap the **Recurring** card on **Home**, or open **Settings** and tap **Recurring payments**.

### Name an account

1. On **Transactions**, open **⋮** and choose **Settings**.
2. Tap **Accounts**.
3. Tap an account and type a name.

### Leave a payment out of the totals

1. Tap a payment card.
2. Turn off **Counts in totals**.

### Export transactions

1. On **Transactions**, open **⋮** and choose **Settings**.
2. Tap **Save CSV** or **Share CSV**.

### Check the parser

1. Open **Settings**, then **Diagnostics**.
2. Read the rejected messages and their reasons.
3. Tap **Rescan** to read the whole inbox again.
4. Tap **Re-parse** to run stored messages through the current parser.
