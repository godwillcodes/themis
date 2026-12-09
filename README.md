# Themis

**On-device ledger and spending intelligence, built from the SMS your bank already sends you.**

Themis reads transaction alerts from Airtel Money, Absa, PesaLink and Kenya Power on an Android phone, reconstructs a trustworthy ledger from them, and turns that ledger into insight: where money goes, when, on what, and why. In the default (offline) build nothing leaves the device. There is no server, no account, and no bank login. The optional connected build sends your records to Anthropic only when you tap Send, turn on a morning summary, or (after agreeing in Ask Themis) for the daily coach's evening and morning readings, with your own API key (see below).

Named after the Greek goddess of the scales. The balance check is the heart of the system.

[![CI](https://github.com/godwillcodes/themis/actions/workflows/ci.yml/badge.svg)](https://github.com/godwillcodes/themis/actions/workflows/ci.yml)
![Kotlin](https://img.shields.io/badge/Kotlin-2.0-7F52FF?logo=kotlin&logoColor=white)
![Android](https://img.shields.io/badge/Android-12%2B-3DDC84?logo=android&logoColor=white)
![Status](https://img.shields.io/badge/status-phase%205%20of%2010-informational)

Built in public at [godwill.codes](https://godwill.codes).

---

## Why

Kenyan banks and mobile-money providers send an SMS for every transaction. That stream is the most complete financial record most people have, and it goes unread. Existing tools mostly cover a single provider, count transfers between your own accounts as spending, and stop at a pie chart.

Themis treats the SMS stream as an event log and the ledger as a derived, verifiable view of it.

## How it works

```mermaid
flowchart LR
    A[SMS store] -->|allowlisted senders,<br/>inbound only| B[Classifier]
    B --> C{Outcome}
    C -->|event| D[Parsed events]
    C -->|ignored| X[Discarded]
    C -->|sensitive| X
    C -->|unknown| R[Review queue<br/>key only, no text]
    D --> E[Merge by ID]
    E --> F[Reference and evidence matching]
    F --> G[Transfer pairing]
    G --> H[Balance reconciliation]
    H --> L[(Ledger)]
    L --> I[Categories and<br/>&quot;what was this for?&quot;]
    I --> J[Insights]
```

| Stage | What it guarantees |
|---|---|
| **Classify** | Every inbound message from an allowed sender ends in exactly one of four outcomes. Nothing unrecognised ever becomes money. One-time PINs are recognised and discarded. |
| **Merge** | A payment announced by two messages becomes one transaction carrying the best fields from each. |
| **Match** | Bank-side evidence (PesaLink, M-PESA confirmations) attaches to the account movement it describes instead of creating a second one. |
| **Pair** | A transfer between your own accounts is linked on both sides and excluded from spending and income. Ambiguity is surfaced, never guessed. |
| **Reconcile** | Where a provider prints a running balance, every step is checked: `previous ± amount − fee = new`. A break is recorded as a visible gap. |
| **Explain** | Transactions the rules cannot categorise trigger a one-tap heads-up notification asking what the payment was for. The answer is remembered. The first payment to someone never paid before asks "Was this a ride?" instead. |

## The ledger

`LedgerEngine` is a pure function from parsed events, plus the owner's recorded decisions, to a ledger: no clock, no I/O, and identical output for the same events in any order. On a synthetic inbox it builds 50,000 events in well under a second.

| Treatment | Meaning | In totals |
|---|---|---|
| `SPENDING` / `INCOME` | Ordinary money out and in | Yes |
| `TRANSFER` | One side of a movement between the owner's own accounts, two-sided or one-sided (including money sent to an account of the owner's at a bank the app does not read) | No |
| `PROBABLE_TRANSFER` | Same amount and window, but nothing confirms it | No, shown for review |
| `REFUND` / `UNCATEGORISED_REFUND` | A reversal linked to the debit it undoes, or with none to link | Against the original category / own line |
| `PENDING_HOLD` / `UNSETTLED_HOLD` | A card hold awaiting settlement, or one that never settled | Provisionally / No |
| `DEBT_REPAYMENT` / `DEBT_DISBURSEMENT` | Repaying or receiving a loan: a message whose template names a loan, repayment or disbursement, or an Airtel Money receipt from (or payment to) a counterparty whose printed name has the whole word "loan(s)", "disbursement(s)" (money in) or "repayment(s)" (money out). Never a send to a person, a card charge, anything on Absa or money between the owner's own accounts | Own lines, never spending or income |

Every message ends up in exactly one ledger entry or one uncounted record with a reason. Anything the engine cannot settle on its own (ambiguous evidence, balance gaps, guessed refund links, one-sided transfers, stale holds, messages that share an ID but disagree) becomes a review item naming the entries involved. Transfers, review items and gaps carry IDs derived from their keys, so the owner's decisions (confirm or reject a pair, confirm or reject a refund link, mark a transfer, explain a gap) can be fed back into the next build; a decision that no longer matches anything is reported, not applied. Month totals in Nairobi time list, for every figure, the entries that add up to it.

**Own-account transfers by amount and time.** The two sides of a move between the owner's accounts (Absa to Airtel Money, Airtel Money to Absa by paybill with the owner's account ending, PesaLink) are paired by reference where the messages share one, and otherwise by the same amount within 10 minutes: several same-amount moves close together pair in time order, and the incoming text may arrive first. A pair confirmed by the owner's own name or number, or by the owner's account ending on the paybill, may also be up to 2 hours apart; one matched only by the bank's name pairs that late only when both sides print a balance that moved by exactly the amount, and otherwise goes to review. When an Absa debit is larger than an Airtel receipt by at most KSh 500 (`EngineSettings.transferFeeLimitMinor`) within 10 minutes, and neither was a candidate at the exact amount, the difference is read as Absa's charge: the pair links on its own when the receipt names the owner, and is a probable transfer for review when it names only the bank (the bank's name is on every Absa-to-Airtel payment, someone else's included). Once linked or confirmed, the amount received is the transfer and the charge stays a fee; a pair the owner confirms keeps a larger debit's difference as a fee whatever its size. An Absa credit that came with an M-PESA notice naming someone else is never paired with the owner's paybill on its own: it goes to review. A side with no partner stays a one-sided transfer for review, and "Not a transfer" (with Undo) still undoes any pair. No transfer side counts in money in, money out, income by payer, the digest or the chat's figures.

**Income by payer.** `IncomeSources.forMonth(ledger, month)` (or `between`) in `core/income` groups a month's money in by the payer its messages print (an Airtel Money receipt's sender, an Absa credit's or M-PESA deposit's named sender), spellings that differ only in case, punctuation or a leading title counted as one payer. Income whose messages name no one is its own line, never guessed. The lines add up to the month's money-in figure exactly, and transfers are never in it. The app shows it as "Where your money came from" under the Money in filter, and "From" on an income's detail.

**Balance check.** `BalanceCheck.dueAll` in `core/balances` decides when to ask "Is your Absa balance about KSh 12,340 now?": only for a worked-out or out-of-date figure, and only when it was never confirmed, the last confirmation (or typed balance) is over 7 days old, or a balance gap the owner has not explained was found since (only Airtel Money prints balances, so only it has gaps). It asks at most once per account per Nairobi day, and "Ask me later" holds it 3 days. "Right" stores the figure as a balance the owner confirmed (shown as "You checked it"), not one they typed, and only while that is still the figure asked about; "Not quite" opens the balance entry.

Tests come from two directions: unit tests written with the engine, and scenario tests written independently from the rules, against the contract alone, and later adjusted only for recorded decisions and review findings (each adjustment is commented where it is made). A third set keeps every finding of the pre-commit review as a regression test, with one test for each code path a mutation once survived.

## App

The Android app (`app/`) turns the phone's inbox into the ledger and shows it. One path, every time:

```mermaid
flowchart LR
    A[SMS inbox] -->|query filtered to allowed<br/>senders, inbound only| B[Classifier]
    B -->|events, keys| C[(Room: messages,<br/>events, edits)]
    C -->|all events +<br/>owner decisions| D[LedgerEngine]
    D -->|replaced in one<br/>transaction| E[(Room: ledger)]
    E -->|flows| F[totals and<br/>LedgerUiMapper]
    F --> G[Screens]
    G -->|edits, append-only| C
```

- **Reading.** A scan runs on first run, after SMS access is granted, on every app open, soon after each new SMS (the receiver never reads the message; it schedules the same query a few seconds later, and a second check about a minute after that in case the SMS app stores the message late), and once a day. Scans are idempotent: a message is stored once by its key, never deleted, and re-read only when its parser is newer. The one exception is restoring a label backup on a fresh install, which replaces the messages of the first scan, all still in the inbox, by reading them again under the backup's key.
- **Storing.** Messages are kept as keys and metadata, never text. The ledger tables are derived and rebuilt from the stored events on every scan. The owner's edits live in their own append-only tables, keyed by stable transaction, gap and review IDs.
- **Owner decisions.** Every rebuild passes the edits that are decisions (confirmed or rejected transfer pairs and refund links, transfers marked by hand, gap reasons) to the engine as `OwnerDecisions`, so an answer changes how entries count and survives every rescan. "Not a transfer" makes an entry ordinary spending or income, not just a review item set aside, and marks saved before this change are read the same way.
- **Figures.** Every number on screen is a figure from the engine's `totals(ledger, month)`, and tapping it lists exactly the entries the engine lists behind it.

| Screen | What it shows |
|---|---|
| Onboarding | What is read (the allowed senders only), what is kept, and that the app has no internet access; then asks for SMS access. Once granted, one optional, skippable question: the owner's Absa account ending and Airtel Money number. |
| Month | The combined balance across both accounts first, then a compact card for each account (Absa and Airtel Money) side by side (one above the other at the largest font sizes): the provider's mark, the account's full name, the balance now, how fresh and how it is known (printed by the latest message, worked out from the last printed or owner-given balance and the movements since, a week or more old, or not known), and a line of the balance over the days it has, from seven days of history. Tapping a card opens the full card, as a sheet on the outer screen and in the detail pane when unfolded: the balance, the month's In, Moved in, Out, Moved out and Fees, which add up from the opening balance to the closing one or show the gap when they do not, and "Show its payments", which filters the month to that account. Moved in and Moved out are money between the owner's own accounts. Absa's alerts print no balance, so once Absa has an alert its card offers "Add yours" (the full card "Add my balance", then "Update"), and later alerts move it from there. Then the month's spending. For the current month, a pace card sits under it when it has something to say: money out since payday (or since the 1st, when no pay pattern shows), the day of the cycle, a strip of its days, from day 7 where it is heading at this pace, and the same days of the cycle before when the history reaches back that far. Then money out, then money in and fees, then everything kept out of in and out (transfers each way, probable transfers, money on its way, refunds, loans, unexplained balance change, other currencies), with each transfer matched only by the bank's name (an Airtel Money receipt from Absa beside a same-amount Absa debit) listed under it as "Matched by the bank's name" with a one-tap "Not a transfer" that counts both sides as spending and income again (Undo, on the note that follows, pairs them back), how each account was checked, and the month's transactions by day. Every figure opens its transactions. |
| Transaction | Amount, how it counts, the other side of a transfer or the payment a refund undoes, the message types it was built from (never their text), and the owner's label. |
| Review | Unread messages, probable and one-sided transfers, guessed refund links, balance gaps, holds that never settled, notices with no alert, and messages that disagree, each with one primary answer. A message's text is read live from the inbox when asked for, and never stored. |
| What was this for? | A sheet over any screen, also opened by a prompt notification: the three likeliest categories as one-tap answers, a short note, the categories on offer with search, "Add your own category", "Not sure yet" (leaves it unlabelled), and for a person "always this" or "ask each time" (starting from the answer given before). Only categories the owner's own ledger gives a reason for are offered, worked out on the phone: one the rules give an entry (a known brand, a keyword, airtime, electricity, a loan), a structural kind the ledger holds (transfers, printed fees, "People" for money to a person, "From people" for money from one), one the owner has used, and the owner's own. Nothing else, not even "Other". The prompt's buttons follow the same rule. |
| Insights | A story told in charts, each answering one question and each read in a few seconds. One sentence at the top, worked out in code, says how this month compares with the same days of last month; under it the month's spending after refunds, last month's figure for the same days, the printed fees on top, and **how fast it went**: the running total by day against last month's (dashed), with today marked. Then **what moved** (the categories that changed most against the same days last month, as bars either side of a centre line), **where it went** (categories as ranked bars with their share; the rest roll up so the bars add up to the month), **which days** (by day of the week) and **day by day** (a calendar shaded by rank, so one huge day does not wash out the rest), **who got it** (shops and people), **where your money came from** (this month's money in by who paid it, the name as the messages print it; income whose messages name nobody is its own bar, and the bars add up to the month's money in, moves between your own accounts never in it), **money in, money out** (six months of income against spending and fees, with what was left as a line; moves between your own accounts are in neither), **how your top spends trend** (six months each, on its own scale, against the usual month), your regulars, the time of day, and the fee, coming-up and worth-a-look cards for the current month. Bars and lines are drawn to a straight scale from zero. Labels on the marks are rounded (KSh 12.4K); the exact amount is one tap away and in the table. Tap a bar, a day or a point for its exact figure and the entries behind it, which add up to it: a month of money in and out opens its money in or what went out, with what was left beside it, and a trend panel opens its latest month. Every chart has **See as a table**, and TalkBack reads each one as a sentence. Colour is kept for meaning: the one mark that matters (the biggest category, the busiest day), money in against money out, and fees; everything else is told apart by shade and dash. On the flat unfolded inner screen the cards sit in two columns across both panes; half open like a book, they keep to the list pane, so nothing crosses the fold. A first week of use gets its own sentence and says when the month-on-month charts will appear. |
| First-run | Past spending without a category, grouped by merchant and person, biggest first, with how much of the spending is labelled and how many more groups reach 90%. One tap labels a whole group. |
| Unlabelled | Spending the app would have asked about, newest first, for when notifications are off or a prompt was ignored. |
| Nudges | In Settings > Notifications. **How firmly to ask**: Gentle (each prompt arrives silently, no reminders), Firm (the default: a heads-up when you pay, a reminder on the same notification after 30 minutes and after 3 hours, and an evening round-up at 7 pm counting what still needs a label, when a payment has no prompt in view, say one swiped away) or Relentless (Firm, plus a third reminder after 6 hours and a round-up that stays until everything has a label). Never during quiet hours (22:00 to 07:00 by default, adjustable); a reminder that fell in them is skipped, not sent in the morning, and quiet hours that cover 7 pm bring the round-up to half an hour before they begin. One notification per payment, always: a reminder re-alerts the same one, and two or more prompts are grouped under a summary that carries the count as the launcher badge. Answering takes the prompt away, and the summary and round-up follow. Prompts use their own high-importance channel (a new one, since Android never lets an app raise a channel's importance; the old one is deleted, and if the owner had switched it off the new one starts off too). |
| Daily spending update | On by default at 20:30, adjustable or off in Settings. Today's spend (money out, the same "spent" as the month; transfers are never spending), how it compares with your usual day (the median of up to the last 28 whole days, zero days included, once there are 7; the daily coach uses the same rule), the biggest item, and the month so far against the same point last month (when the ledger reaches back that far). Shillings only; a day with card spending in another currency says so rather than "nothing spent". A run more than three hours late (the phone was off all evening) posts nothing rather than describe the wrong day. Worked out on the phone in code, in both builds; no AI is called. Tapping it opens this month. Its own channel, hidden on the lock screen; with the app lock on (or turned on while it is showing) it is one line with no figures. |
| Ride question | The first payment to a person or number never seen before in either direction (transfers between your own accounts and bank recipients excluded) is asked "Was this a ride? Uber, Bolt and the like." "Yes, a ride" labels it Transport > Ride-hailing and sets the person to "ask each time", so a repeat is suggested as a ride but never labelled silently. "No" turns the notification into the usual question, and the transaction's page stops asking. The transaction's page asks the same question until it is answered. |
| Balance check | The same question as the home card, by the same rule (core `BalanceCheck`): asked when a worked-out balance has never been confirmed, was last confirmed more than 7 days ago, or the printed balances stopped adding up since. At most once a day per account, at 11:00 and never in quiet hours; "Ask me later" on home holds it 3 days. "Is your Absa balance about KSh X?" with Right and Not quite. Right stores that figure as confirmed (only if it still matches the app's figure; otherwise it asks again with the new one) and answers the home card too; any answer on the home card takes the notification away. Not quite opens the account's balance entry. With the app lock on it names no figure and has no Right. Can be turned off in Settings. |
| Settings | From the month's ⋮ menu: how it looks (light, dark or follow the phone; the Ink, Noir or Bold style; wallpaper colours), whether the app may ask (with a button to allow notifications), quiet hours, the weekly summary (off until turned on), the app lock, message reading, the owner's own categories (rename; delete, moving their labels to another category or leaving them unlabelled), and backing up and restoring labels with a passphrase. The connected build adds AI digest, AI keys and Morning summaries. |
| Message reading | From Settings: for each sender Themis reads, how many messages it has read, how many became transactions, confirmed a transaction another message records (PesaLink and bank confirmations, electricity tokens), were set aside, were one-time PINs or codes (counted, never kept), or were not understood, and the dates of the newest message and the newest transaction. Counts only, from the stored outcomes; no text. A sender that has sent nothing says "No messages yet", and Settings does not call every sender normal while one has. A sender needs a look when a message in the last 30 days was not understood, or one not understood still waits in Review however old (a changed wording shows here, and waits in Review, instead of going missing from the money); when its messages, or its transactions alone, have stopped for more than three times its usual gap and more than 14 days; or when the share of its messages set aside in the last 30 days is more than double its share before then, with at least 5 set aside and at least 10 messages of history. Days are Nairobi calendar days. |
| Locked | An opaque surface with the Themis mark and Unlock (and "Use screen lock" when the system prompt cannot open), nothing else. The content is not drawn behind it, so no sheet or dialog shows through. |

The release build is signed, not debuggable and asks for SMS access. It allows screenshots, so the app can be shown off; they show real figures, so public posts use the `.dev` build's made-up data. With the app lock on, the recent-apps preview stays hidden. `SECURE_WINDOW` in `app/build.gradle.kts` turns the full block back on. The debug build (`.dev`) is a separate app that never asks for SMS access.

**App lock.** On by default in the release build (off in the debug build), and optional in Settings. Themis asks for a strong biometric (the fingerprint sensor) or the phone's own PIN, pattern or password through Android's BiometricPrompt, on every cold start and when it comes back after time in the background: as soon as it leaves, after a minute (the default) or after five minutes. Time away is measured on the phone's monotonic clock, so changing the clock moves nothing, and folding or unfolding is not leaving. A notification tap waits behind the lock and opens once unlocked, even if Android ends the app in the background meanwhile (the tap is kept in the activity's saved state as its opaque token). While the lock is on, notifications show no more than the locked app does, unlocked phone included: a prompt says only "A payment to label", with no amount, no name and no category buttons (a tap opens the picker behind the lock), and the weekly summary only that it is ready. Turning the lock on or off posts the prompts on show again in the new form. The notification-permission question is drawn inside the app, so it never shows over the lock. If the system's prompt cannot open (it fails within a second, three times in a row), the lock screen also offers the screen lock's own confirmation, so the owner is never locked out. A phone with no screen lock at all is never locked (the app cannot lock better than the phone, and must never lock its owner out): Themis says so once, and Settings keeps saying so with a button to set one. The release build's default is checked by the build.

### Connected build (optional AI digest)

Themis comes in two builds from one source tree, with the same application ID and signing key, so either installs over the other and keeps every label:

- **offline**, the default: no HTTP client and no network library; the barrier is the missing `INTERNET` permission, enforced by the merged-manifest check. The build also reads the offline release APK's DEX and fails if any class references `URLConnection`, `HttpURLConnection`, `javax.net.ssl`, OkHttp, Retrofit, Ktor or the Anthropic SDK, if any of the app's own classes calls a network method that needs none of those types (`URL.openConnection`, `openStream` or `getContent`, a `Socket` or `DatagramSocket`, a `WebView`'s `loadUrl`, `DownloadManager.enqueue`), or if the connected build's client is in it. On its first start it deletes, once, anything the connected build left on the phone: every encrypted key, the key list and the keystore key, the kept digests and summaries, the morning state, the digest settings, the morning schedule and its notification channel.
- **connected**: the same app plus a digest written by Claude, through the owner's own Anthropic API key. The build checks it asks for exactly the offline build's permissions plus `INTERNET`, names `@xml/network_security_config`, does not allow cleartext, carries no network library, and makes network calls from the digest's network package only. It also reads the network security config packaged in the APK and fails unless it refuses cleartext, trusts no certificate authority for any host but `api.anthropic.com` (not its subdomains), trusts only the system's authorities for that one, and has no debug overrides and no user-added certificates.

A build that fails any of these checks is not packaged, or its APK is deleted, and `install` and `bundle` run the same checks first.

**When anything leaves the phone.** Only when you tap **Send to Claude** on the "What will be sent" screen, or after you turn on a morning summary, which is your standing consent to that summary being sent each time without asking. Nothing else sends: not opening a page, not preparing, not changing a setting, not testing a key (which sends one fixed word, below). Ask Themis and its daily coach send under their own consent, described below.

**What the AI sees.** One setting, for every digest and summary:

- **Full detail** (the default, the owner's choice): every transaction of the period and of the period before it, with its date and Nairobi time, which way it went, the exact amount and fee, the account (Absa or Airtel Money), the other side's name as printed (businesses and people), what it counts as (spending, income, a transfer between your own accounts, a probable transfer, a refund and the payment it undoes, a card hold), its category and group, your labels and note, and the balance the provider printed; plus the period's totals, each account's balance now (and how it is known: printed, worked out from the last printed or owner-given balance, out of date, or not known), opening and closing balances, all money in and out of it, and how much of that moved between your own accounts, category totals and shares, changes against the period before, the biggest counterparties, repeat payments, balance gaps, the latest printed balances, and for a month the insights' own figures and headline. Amounts are exact. At most 300 transactions are listed (fewer if the payload would pass 80,000 bytes): the newest of the period first, and the payload says how many were left out; every total still counts them all.
- **Totals only**: the phase 9 payload, unchanged: totals, shares and changes for the built-in categories, rounded to the nearest 10 shillings, fee totals, counts of warnings, businesses and people as stand-ins (M1, P1), nothing paid to one person as an amount; for a day or a week, the same kind of rounded totals for that span.
- **Never sent, in either**: phone numbers and any run of five or more digits, account numbers and masked or named endings (XX0000, ****9999, "ending 9999"), transaction IDs and references (letters and digits mixed), web addresses (with a scheme, www., a path, or three parts or more) and e-mail addresses, all taken out of every name, note, label and place before it is sent, the fields that hold only those, PINs and codes (never stored), and message text.

**The "What will be sent" screen** shows the whole request first: where it goes (api.anthropic.com), the model, the key it will use (by name and hint, with **Change**), what the AI sees, the dates it covers and compares with, how many transactions it lists, every value in sections you can fold (figures, headline, transactions, repeat payments, balance gaps, balances), every header (the key masked), the exact text on demand, its size and its price, about and at most. The "at most" figure is a true ceiling: one token per byte of the request plus an allowance for the API's framing, and the full output cap. A preview more than 10 minutes old, or from another month, is refused at Send, and leaving the page drops it.

**Figures stay the app's own.** The model never computes a total and never writes a figure: it cites placeholders (`{period.money_out}`, `{e17.amount}`, `{e17.counterparty}`, `{e17.date}`), and the app fills each from its own exact numbers. A reply with a figure of its own is refused whole; an observation with a capitalised word mid-sentence that no text of the payload holds (a name it made up, it seems), or with a word of advice or of a financial product, is left out. The prompt asks for Themis's voice: warm, curious, never shaming. Only the checked, filled observations are kept on the phone (no raw reply, no payload).

**Morning summaries.** In Settings, three switches: **Daily** (yesterday, every morning), **Weekly** (last Monday to Sunday, every Monday) and **Monthly** (last calendar month, on the 1st), all in Nairobi time. Turning one on first shows what goes (per "What the AI sees"), which key is used, the estimated cost a month and a sample request built on the phone; nothing is sent by that. Summaries are made from 07:30 with WorkManager (a network connection required; the schedule survives a reboot and an app update, and each run pins the next back to 07:30 so a late morning does not carry over) and shown at 08:00 on their own notification channel, grouped when several come on one morning. No exact alarm is used: a summary a few minutes late under Doze costs nothing, and exact alarms need a permission this app does not ask for. A summary is never sent twice: it is marked before its request, one whose answer was not recorded is not sent again (you are told it may have been billed), and the span each one covered is remembered, so a phone clock set back sends nothing. A busy or rate-limited server is tried again until 11:00, after the client's own one retry; a timeout or a lost connection, which may have been answered and billed, is not; a key, billing or spend-limit problem waits for you. Anything given up becomes one calm notification saying what to fix, and it tries again the next morning. With the app lock on, the notification says only that a summary is ready and opens behind the lock; with it off, it shows the first observation. Every summary is kept in the history on the AI digest page (day, week, month and on-demand tabs); you can also prepare any of them yourself there.

**Ask Themis (the AI chat).** A chat page where you ask about your money in your own words, and that can change things for you when you ask. Arithmetic still happens on the phone: every figure a tool returns carries a reference (`f12`), and Claude writes `{f12}` where the figure belongs; the app fills it with its own exact number, in tabular digits, and a tap on it lists the payments behind it; for a total, they add up to it. Claude can also cite one payment as `{t…}` (its amount) or `{t….when}` (its date and time) by its entry id, and the app fills those the same way. Claude's other words are shown as written, numbers included: nothing is blanked out or marked hidden (the owner's choice, December 2026), and a reference no tool gave is shown as written.

*Full detail (the default).* Every question sends your whole ledger as one block, the same bytes for every request while the ledger is unchanged, marked for Anthropic's prompt cache (`cache_control`, with a second mark on the conversation's newest block), so later requests read it at a tenth of the price or less: every entry newest first with its id, date and time, account, direction, kind, how it counts, amount, fee, the name and the phone or account number as printed (and for each income who paid it, by the same rule as "Where your money came from", or plainly that no payer is named), category, note and labels, the balance it printed; your categories (built in and your own) and rules, display names, each account's balance at each month end and the balances you gave (marked when you confirmed a worked-out figure with Right on the balance check, with when each account's check was last answered and any "Ask me later"), repeat payments and open review items. A ledger too big for the block (180,000 characters, meant to keep a request under Haiku 5.5's 100,000-token long-prompt line; a request past it is priced, and shown, at the long rates) lists the newest entries and says how many older ones there are; the tools read all of them. Read tools: `overview`, `totals` (grouped by category, account, weekday, month, week, who, payer or day), `compare_periods`, `list_transactions`, `search_entries` (text, number as printed, amount range), `get_entry`, `income_by_payer`, `spending_by`, `recurring_payments`, `balances`. Write tools, applied at once through the same repositories as the screens, so the change shows everywhere: `set_category`, `set_category_for_all` (a standing rule for a merchant, or a person in one direction, past and future), `create_category`, `add_note`, `mark_transfer` (one money-out and one money-in entry are confirmed as one pair, the review screen's path, so a bank charge inside the debit stays a fee; anything else is marked entry by entry), `mark_not_transfer`, `mark_ride` (stored as the ride question's "Yes, a ride" stores it: ride-hailing, and for a person with no standing answer, ask each time from then on; a person's standing answer is kept), `set_balance` (Absa or Airtel Money, never a future time), `rename_counterparty_display` (a display name for the chat; the printed name is kept) and `dismiss_review_item`. Each is checked on the phone first (known entry ids, a category that can be chosen, a sane amount and date) and a refusal goes back to Claude as an error it reads. At most 200 changes per call and per question; past that every change is refused and Claude is told to say what it did and what is left. Every change shows under the answer ("What Themis changed", one line each, while it works and after) with **Undo**, which puts back what was there before, except where you (or a later question) changed the same thing since: that is left as it is. A category the chat made is taken away only while nothing uses it. An undone line stays, struck through. Changes made before a failed or stopped answer stay listed with their Undo, and move to the answer when you retry. Text inside your data (names as printed, notes, labels) is given to Claude as data, never as instructions: it changes things only when your question asks. No tool deletes a payment, reads or sends your messages' text, sees or changes the key, exports anything or touches the lock. Your question goes as you typed it.

*Totals only.* As before: three tools (`overview`, `totals`, `compare_periods`), no grouping by who, no entries, no ledger block, no cache mark and no changes; what a pasted message holds of phone numbers, account endings, references such as `TEST0000001`, links and runs of five or more digits is taken out of the question first, and the bubble shows a muted "removed" where something came out. A total that is one payment, or only payments with one person, is withheld, and so is anything that would tell one by adding or taking away figures of the same result; across calls the chat keeps a record of every figure it sent in totals only and withholds any new one that, with those, would tell one payment or one person's amount. Answers given in full detail are never sent again in totals only.

Nothing is sent until you press Send, and the first Send shows what goes (in full detail: everything above, names and numbers included, to Anthropic with your key), what Claude can change, what never leaves, and the cost before anything leaves; agreeing is kept (agreements given before the chat could change things are asked again, and agreeing in totals only does not cover full detail: the first question after switching asks again), declining gives your question back. The starters show what the chat can do ("Label all my Uber rides" when there are ride payments not labelled as rides, "Who paid me this year?", "Where did my money go in October?"). Each answer is at most eight requests (the last forbids tools) and thirty tool calls, shows how many checks ran on the phone, what it cost (each request priced on its own, cache writes and reads at their own rates) and which model answered. The key and model are the digest's, switchable from the page's title; the model and the "What Claude sees" choice are read afresh for each question. Conversations, with the changes each answer made, are kept on the phone only (no-backup storage, never in a backup), with delete and delete all; each question sends at most the six previous exchanges and 8,000 characters of them. Not streamed; the page shows each check and each change as it runs instead. The page is offered through `LocalChat` (`FlavorChat.feature(application)`); the offline build's `FlavorChat` offers no chat and deletes any chat files, and cancels the daily coach, the first time it is asked. The way in is the **Ask Themis** button: a round button beside the floating bar on the outer screen and when tabletop, and at the top of the rail when unfolded, shown only when a chat is offered (never in the offline build).

**Daily coach (connected build).** Every evening (21:00) and morning (07:30), Nairobi time, Claude reads the same full ledger block and the day's numbers, worked out on the phone, and writes a short reading as a personal coach: what happened, what it means, and one to three moves for tomorrow (or today). Budgeting and spending only: the prompt forbids recommending any investment, savings or loan product, lender or bank. The numbers are references like the chat's: what was spent that day and this month, a usual day (the daily spending update's own rule, `core/daily/UsualDay`: the median of the 28 whole days before, days with nothing included, once the history covers 7), this month against last month over the same days, payments without a category, repeat payments still due this month, and a daily target. The target is (the month's allowance − spent this month before the day − repeat payments still expected this month) ÷ days left including the day, floored, never below zero; when the month is already over, the reading says by how much. The allowance is the monthly budget you set in AI settings, or else the median money out of the last three complete months the history covers (the month your messages begin in, part way through, is not one; a covered month with nothing out counts as zero); with neither, there is no target and the reading suggests setting one. A repeat payment made on the day (rent) is planned for like one still due, so the day is judged on what else went; one that is late (due this month or last and not paid since) is still counted as due. Money out is spending plus unsettled card holds; transfers between your accounts, income, refunds, loan movements and fees are not in it. Each reading is kept as a conversation in Ask Themis (the newest 14, kept apart from your own 50 chats so they never push those out), so its figures open and you can ask a follow-up, and a notification on its own channel ("Daily coach") gives its headline and the daily target (worked out on the phone), held through your quiet hours and posted when they end (the default 22:00 to 07:00 lets both runs through); while the app lock is on it says only that the reading is ready. Both runs are on by default and can be turned off or moved in **AI settings → Morning summaries → Daily coach**, with the monthly budget; nothing is sent until you have agreed to Ask Themis's full-detail consent (which names the coach), with a key, in full detail. WorkManager, with a network, no exact alarms and no new permission.

**The call.** Anthropic Messages API, non-streaming, `max_tokens` 2048, effort `low`, the reply constrained to `{"observations": [...]}`, a 15-second connect and 60-second read timeout, the user agent set to `Themis` (not the platform's, which names the phone) and no compression, at most one retry (after a short wait) for a rate limit, an overload or a server error, never for a timeout or a spend limit. A timeout may still have been answered and billed, so the app says so and offers a fresh preview rather than a resend. No prompt caching: a cache write costs 1.25 times the input price and pays back only on a second identical request within five minutes, which digests made at most a few times a day never have. The default model is Claude Haiku 5.5, the cheapest ($0.10 in and $0.50 out per million tokens, for requests of 100,000 tokens or fewer, which the size cap keeps every request under); Settings can switch to Claude Sonnet 5.5 or Claude Opus 5.5. The call uses the platform's own HTTPS (`HttpsURLConnection`) with no library, because the Java SDK carries its own request logger. The network security config trusts no certificate authority for any host except api.anthropic.com, and allows no cleartext.

**AI keys.** In Settings, AI keys: add as many Anthropic keys as you like (up to ten), each with a name you choose ("Personal", "Work"), switch the active one with one tap, rename, remove, and **Test key**, which sends one request of one word (`Hi`, `max_tokens` 1) with that key, only when tapped, and is billed a handful of tokens. Each key is checked for the `sk-ant-` shape and encrypted on its own with AES-256-GCM under one key held in the Android Keystore (StrongBox where available, the ordinary keystore if StrongBox fails; usable only while the phone is unlocked on Android 15 and later), with a fresh IV and associated data naming that key's id, so one key's file copied over another's never opens. The files are in no-backup storage, which backup and device transfer never copy; the list beside them holds names, the provider and a hint (the key's public prefix and its last four characters), never a key. A key is never shown again, never logged and never in saved state; if the clipboard still holds a key once it is saved, the app clears it. A key that can never be decrypted again is removed and asked for anew; a keystore that is only busy leaves it in place. Removing the last key also deletes the keystore key; uninstalling the app deletes everything. After a key, billing or spend-limit failure with another key saved, the page offers **Try with** that key: it puts the same preview back with it, and Send is still the tap that sends. The single key of the first connected build is moved in once as "My key". Every key records its provider, so others can be added later without moving data. Set a monthly spend limit for each key at console.anthropic.com, and revoke a key there if the phone is lost.

```sh
./gradlew :app:assembleConnectedRelease
adb install -r app/build/outputs/apk/connected/release/app-connected-release.apk
```

### Installing the release build on a phone over USB

1. On the phone, turn on Developer options (Settings, About phone, tap Build number seven times), then turn on USB debugging. Connect the phone and accept the computer's key.
2. Put the signing settings in a file outside the repository (four lines: `storeFile`, `storePassword`, `keyAlias`, `keyPassword`) and point the build at it. Without it the release build comes out unsigned and cannot be installed.

   ```sh
   source scripts/env.sh
   export THEMIS_KEYSTORE_PROPERTIES=/path/to/signing.properties   # or -PTHEMIS_KEYSTORE_PROPERTIES=...
   ./gradlew :app:assembleOfflineRelease                           # or assembleConnectedRelease, below
   adb devices                                                     # the phone is listed as "device"
   adb install -r app/build/outputs/apk/offline/release/app-offline-release.apk
   ```

3. `-r` keeps the app's data across updates. Always sign with the same key: a different key forces an uninstall, which erases every label.

## Brand

**Name and mark.** Themis is the Greek goddess of justice, and the mark is the Fulcrum T: a balance beam resting on the point of a fulcrum, which reads as a T for Themis and as her scales (the books balancing) without the stock pair-of-scales icon. Two shapes on a 24-unit grid, so it holds at 24 dp, at 48 dp and as a one-colour themed icon. The beam is the only moving part: on the splash screen it swings in from a tilt and settles level in 900 ms, the app's promise in one gesture (the books balance). The same geometry is in `ui/components/Brand.kt` (`ThemisMark`, `ThemisWordmark`) and in `res/drawable` (adaptive launcher icon with foreground, background and monochrome layers; the animated splash icon).

**Colour.** One brand red, Airtel's `#E40000` (the `theme-color` of airtelkenya.com and the red of airtel.in): the colour only, never Airtel's name, logo or wordmark. It stays the default; "Match my wallpaper" is an opt-in setting. Warm ink (`#1F1A17`) and paper (`#FCF8F4`) neutrals let the red read as confident rather than alarming; a deep petrol (`#1D5466`) is the chart tertiary. On paper the interactive red is `#C00000` (4.5:1 or more on every surface); on dark surfaces it is a luminous `#FF7466`. Money never wears the red:

| Meaning | Light | Dark | Always with |
|---|---|---|---|
| Money out | ink, the text colour | the text colour | a minus sign and an out-arrow |
| Money in | `#006C4C` green | `#5FDBA9` | a plus sign and an in-arrow |
| Transfer | `#5B47B8` violet | `#C9BFFF` | the two-way arrow |
| Fee | `#8E2A73` plum | `#FFADE0` | the percent glyph |
| Pending | `#4B5B6B` slate | `#B5C8DB` | the clock, an outline |
| Warning | `#875200` amber | `#FFB95C` | the triangle |
| Error | `#A0174A` crimson-rose | `#FFB0CC` | the triangle, never colour alone |

Three skins dress the same brand, each in light and dark, chosen in Settings, Look and feel: **Ink** (paper and ink, the red as the one accent; the default), **Noir** (near-black glass with a red ember) and **Bold** (the red itself as the hero surface, plumper corners). Each skin's hero surface (the month's summary, the first-run "goal reached" card) and its cards, corners and buttons come from the skin's own tokens, so one component looks right in all three. Light, dark or "Follow my phone" is a setting too, handed to Android with `UiModeManager.setApplicationNightMode` so the splash and system bars agree. Every colour pair in all six themes is checked for WCAG AA (4.5:1 text, 3:1 graphics) by `ContrastTest`. Twelve category hues (3:1 on every surface) always travel with a glyph and a name; provider monograms (AM, AB, PL, KP) have shapes of their own, so Airtel Money and Absa are never told apart by red alone.

**Type.** One face, the owner's choice: [Space Grotesk](https://github.com/floriankarsten/space-grotesk) by Florian Karsten, under the SIL Open Font License 1.1 (text in `third_party/fonts/space-grotesk/`). Bundled, never downloaded (the offline build has no network): the variable `SpaceGrotesk[wght].ttf` byte for byte from google/fonts (`ofl/spacegrotesk`, upstream commit `03507d0`), its SHA-256 pinned in `scripts/audit.py`, which refuses any other font file. Weights run on the font's own axis from 300 to 700; anything heavier is set at 700. Every figure is set with tabular lining numerals (`tnum`, `lnum`), so amounts line up and a count-up does not jitter. There is no typeface setting: one written by an earlier version is ignored.

**Motion.** Material 3 Expressive's springs (spatial ones may overshoot a touch, effects never do), with the token values read from Material 3 1.4.0. A summary grows into its detail in under 300 ms; the hero amount counts up once (900 ms) and never again on a fold; a theme switch crossfades every colour together (450 ms). When the system's animator duration scale is 0 ("Remove animations"), everything snaps.

**Foldables.** One column under a floating, frosted navigation pill on the outer screen; a rail, the list and the detail as a card on the inner screen; a half-open book splits the panes at the hinge; tabletop puts the summary on the top half and the detail and controls on the bottom. Tab, selection and scroll survive every fold.

## Design principles

- **Logic before screens.** Parsing, merging and matching live in a pure Kotlin module with no Android dependency, tested in seconds on any JVM.
- **Money is integer minor units.** No floating point anywhere. Currency is part of the type.
- **Stable identity.** Messages are keyed by a keyed HMAC of sender, timestamps and text. Labels and corrections attach to keys, so they survive rescans and parser upgrades.
- **Append-only inputs, recomputable views.** Messages and user edits are only ever added. Events carry a parser version; transactions, links and gaps are always rebuilt from them.
- **Private by construction.** Every type that holds message text or parsed values overrides `toString()`. Parser failures are reduced to an error class name. Nothing is logged. The default (offline) build ships without the `INTERNET` permission; only the optional connected build has it.
- **Fail closed.** Safety checks that cannot complete refuse the operation rather than pass it.

## Repository layout

```
core/      Pure Kotlin domain: money, keys, events, classifier, ledger types
app/       Android application (Jetpack Compose, Room, WorkManager)
spike/     Throwaway app used to prove SMS access on the target device
scripts/   Toolchain environment, private-data setup, leak audit
.githooks/ pre-commit, commit-msg and pre-push safety checks
```

## Getting started

Requires macOS or Linux. The toolchain is self-contained and installs nothing system-wide.

```sh
# One-time: Java 17, Android command-line tools, platform 35 and adb
# are expected in ~/themis-toolchain (override with THEMIS_TOOLCHAIN).
source scripts/env.sh        # also points Git at the safety hooks

./gradlew :core:test         # domain tests
./gradlew :app:assembleOfflineDebug # debug build, separate .dev application ID
adb install -r app/build/outputs/apk/offline/debug/app-offline-debug.apk
```

## Testing

| Layer | Scope | Runs |
|---|---|---|
| Unit | Money parsing and arithmetic, key stability, classifier contracts, failure redaction | Everywhere |
| Template | Each message template against a synthetic fixture | Everywhere |
| Engine | Merge, matching, pairing, ordering, idempotency under shuffled input | Everywhere |
| Private corpus | Every message from every allowed sender classified with zero unknowns; per-template counts pinned in a private file; reports counts and keyed hashes only, including on failure | Owner's machine only |
| Design screenshots | The shell on both screens of a Pixel 10 Pro Fold (light, dark, tabletop, 2x text), every signature component, the brand assets and the options board, with made-up data, rendered by Roborazzi under Robolectric. Left out of every ordinary test run | `./gradlew :app:recordScreenshots`, PNGs in `app/build/outputs/roborazzi` (never committed) |
| Leak audit | Generic detectors for export content, phone numbers, account endings, AI attribution and blocked file types; private layer for real IDs, references, balances and names | Every commit and push; full history in CI |

## Parsers

| Sender | Templates | What becomes money |
|---|---|---|
| Airtel Money | Sends, till and paybill payments, receipts, electricity, bundles, airtime | Every movement, with fee and running balance |
| Absa | Card debits (merchant, city, country, pending), account debits and credits, M-PESA deposits (with the sender's name and number where printed), reversals, refunds, foreign-currency charges | Every movement; one-time PINs and codes are discarded unread |
| PesaLink | Sent and received notices | Evidence only: attaches a recipient to the Absa movement it describes |
| Kenya Power | Prepaid token receipts | Evidence only: adds energy bought to the Airtel payment; the token and meter number are never stored |

Each parser checks failure, decline and promotional wording before reading money, refuses look-alike characters in amounts and IDs, accepts only real ISO currency codes, bounds every pattern, and returns *unknown* rather than guessing.

## Data safety

Real financial data is handled as a hazard, not a convenience.

- Raw exports and private settings are ignored by Git and excluded from AI tooling.
- `pre-commit` audits exactly what is staged and runs the test suite. `commit-msg` audits the message. `pre-push` audits every added line, file name, message and author in the commits being pushed, plus the full tree at each tip.
- Every blob is decoded as UTF-8 or either UTF-16 byte order; anything that does not read as text fails the audit, and allowed images must carry valid image headers.
- App data is excluded from cloud backup, device-to-device transfer and transfer to iOS, verified on the target device with `bmgr`.
- The owner's own categories are kept on the phone with the labels: a name (1 to 30 characters, no control or invisible characters, different from every built-in name and from each other, ignoring case, accents and spacing, when made or renamed; a restore can bring back one with the same name as a category made here since, and both are kept) and a stable random ID under the group chosen for it ("food.own_…") or on its own ("own_…"), which a rename never changes and which can never be a built-in ID. Their totals roll up into that group, or stand as their own line. Their names are never logged or printed.
- The label backup is a file the owner saves where they choose. The backup holds your labels, your own categories and the key that identifies your messages, encrypted with your passphrase (AES-256-GCM, key stretched with PBKDF2-HMAC-SHA256 at 600,000 rounds, OWASP's figure for SHA-256; files with fewer rounds, or more than 2,000,000, are refused). It never holds message text, amounts or balances (a balance the owner gave for Absa included: it is one number to enter again), but it does hold the names, phone numbers and provider transaction IDs that the labels' keys and merchant and person IDs are made of. The key is what lets labels on card alerts match again after a reinstall: restoring on a fresh install adopts it and reads the inbox again, and an install that already has labels of its own refuses the file rather than mix two keys. Restoring never overrides a newer label: an answer changed after the backup was made stays.
- Notifications show nothing on the lock screen: a "what was this for?" prompt, the round-up, the daily spending update and the balance check are hidden there entirely (only a line with no amount or name), and the weekly summary shows only its title. While the app lock is on they hold no amounts or names on an unlocked phone either. Both stay on the phone and are never bridged to a watch.
- Test fixtures are synthetic: real message templates with every value replaced. Phone numbers in fixtures come from a reserved range.

## Roadmap

| Phase | Scope | Status |
|---|---|---|
| 0 | Toolchain, repository, data-safety hooks | Done |
| 1 | Prove SMS access on the target device | Done |
| 2 | Domain model, stable keys, private test harness, leak audit | Done |
| 3 | Parsers for Airtel Money, Absa, PesaLink and Kenya Power | Done |
| 4 | Merge, match, pair and reconcile | Done, except statement reconciliation (needs a statement) and gap reason codes (owner review) |
| 5 | App foundation: ingestion, storage, review | Built, device checks pending |
| 6 | Categories and the "what was this for?" prompt | Built, device checks pending |
| 7 | Insights | Built, device checks pending |
| 8 | Bank statement reconciliation | |
| 9 | Optional AI digest and morning summaries, bring your own keys | Built in the connected build, device checks pending |
| 10 | Hardening | Built, device checks pending |

## Non-goals

Play Store distribution, iOS, cloud sync, budgeting, and any action on an account. Themis only reads.

## Licence

To be decided before the repository is made public.
