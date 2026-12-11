# Product

<!-- impeccable:product-schema 1 -->

## Platform

android

## Users

The builder and a small group of friends and family. They install the APK from GitHub
releases, because the Play Store restricts SMS permissions. Some of them are not technical.
They must be able to follow the install steps and use the app without help.

All users are customers of Indian banks. Their payments arrive as bank SMS alerts in rupees.

## Product Purpose

Lekhya turns bank SMS alerts into a record of spending and income, with no manual entry. It
shows where the money went each month. Success means the totals are correct and the user
trusts them without checking each message.

Users open the app in these situations:

- Right after a payment: they see the payment notification, then categorize the payment or
  exclude it.
- A daily or weekly check: a quick look at recent payments and the running total.
- A month-end review: they sit down and see the month's Spent, Money in and Net, by category.

## Positioning

Lekhya does the same job as Axio (formerly Walnut): it reads bank SMS and tracks expenses
automatically. The difference is that Lekhya is open source and fully offline. It has no
network permission and no account. No data leaves the phone. Anyone can read the code and
check the privacy claims, and CI enforces them on each release.

## Operating Context

- Input is the phone's SMS inbox. On first launch the app scans the whole inbox. After that it
  reads each new bank message as it arrives.
- One payment often sends two or three SMS messages. Lekhya counts it once.
- An optional notification appears for each new payment. Lekhya can replace the SMS app's
  notification for bank messages.
- A CSV export is the only way data leaves the phone, and only when the user saves or shares
  the file.

## Capabilities and Constraints

- Screens: Home (one month: Spent, Money in, Net, weekly cash flow chart, spending by
  category), Transactions (filter by direction, category, account, bank and amount), payment
  sheet and editor, categories, rules, groups, refunds and money owed back, settings,
  notification settings, and Diagnostics (rejected messages with reasons, rescan, re-parse).
- Lekhya guesses some categories. When the user changes a category, a rule applies it to the
  same payee.
- Groups are labels only. They never change the totals.
- Refunds link to the purchases they refund. Card bill payments are excluded from totals by
  default. Excluded payments stay in lists, greyed out, and leave the totals.
- No network permission, no web views, no networking libraries. The release manifest may
  request only `READ_SMS`, `RECEIVE_SMS` and `POST_NOTIFICATIONS`. Backup and device transfer
  are off. Contacts are not read.
- Money is stored in paise. Months follow the phone's time zone.
- User choices must survive rescans, re-parses and duplicate merges.

## Brand Commitments

- Name: Lekhya.
- The UI is dark only.
- User-facing docs use plain Simplified Technical English (ASD-STE100 style): short sentences,
  one instruction per step. UI copy should be equally plain.

## Evidence on Hand

- `app/src/test/resources/fixtures/sms_samples.csv`: a labeled set of real-format bank SMS
  messages, used to measure parser accuracy.
- No testimonials, user counts, reviews or press. Future work must not invent them.

## Product Principles

1. Trust is the product. A total the user cannot believe is worse than no total. Show where
   each number comes from and let the user correct it.
2. Privacy is a hard rule, not a feature. Nothing may add a network path, an account or
   tracking.
3. Zero effort by default. Payments appear on their own. The user only acts to correct or
   label, never to enter.
4. Fast at a glance, deep on demand. The post-payment and daily checks take seconds. The
   month-end review can go into detail.
5. Plain enough for family. A non-technical user can install, grant access and read their
   month without help.
