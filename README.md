# Themis

**On-device ledger and spending intelligence, built from the SMS your bank already sends you.**

Themis reads transaction alerts from Airtel Money, Absa, PesaLink and Kenya Power on an Android phone, reconstructs a trustworthy ledger from them, and turns that ledger into insight: where money goes, when, on what, and why. Nothing leaves the device. There is no server, no account, and no bank login.

Named after the Greek goddess of the scales. The balance check is the heart of the system.

[![CI](https://github.com/godwillcodes/themis/actions/workflows/ci.yml/badge.svg)](https://github.com/godwillcodes/themis/actions/workflows/ci.yml)
![Kotlin](https://img.shields.io/badge/Kotlin-2.0-7F52FF?logo=kotlin&logoColor=white)
![Android](https://img.shields.io/badge/Android-12%2B-3DDC84?logo=android&logoColor=white)
![Status](https://img.shields.io/badge/status-phase%204%20of%2010-informational)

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
| **Explain** | Transactions the rules cannot categorise trigger a one-tap notification asking what the payment was for. The answer is remembered. |

## The ledger

`LedgerEngine` is a pure function from parsed events, plus the owner's recorded decisions, to a ledger: no clock, no I/O, and identical output for the same events in any order. On a synthetic inbox it builds 50,000 events in well under a second.

| Treatment | Meaning | In totals |
|---|---|---|
| `SPENDING` / `INCOME` | Ordinary money out and in | Yes |
| `TRANSFER` | One side of a movement between the owner's own accounts, two-sided or one-sided (including money sent to an account of the owner's at a bank the app does not read) | No |
| `PROBABLE_TRANSFER` | Same amount and window, but nothing confirms it | No, shown for review |
| `REFUND` / `UNCATEGORISED_REFUND` | A reversal linked to the debit it undoes, or with none to link | Against the original category / own line |
| `PENDING_HOLD` / `UNSETTLED_HOLD` | A card hold awaiting settlement, or one that never settled | Provisionally / No |
| `DEBT_REPAYMENT` / `DEBT_DISBURSEMENT` | Repaying or receiving a loan. Reserved: no parser emits a loan message yet | Own lines, never spending or income |

Every message ends up in exactly one ledger entry or one uncounted record with a reason. Anything the engine cannot settle on its own (ambiguous evidence, balance gaps, guessed refund links, one-sided transfers, stale holds, messages that share an ID but disagree) becomes a review item naming the entries involved. Transfers, review items and gaps carry IDs derived from their keys, so the owner's decisions (confirm or reject a pair, confirm or reject a refund link, mark a transfer, explain a gap) can be fed back into the next build; a decision that no longer matches anything is reported, not applied. Month totals in Nairobi time list, for every figure, the entries that add up to it.

Tests come from two directions: unit tests written with the engine, and scenario tests written independently from the rules, against the contract alone, and later adjusted only for recorded decisions and review findings (each adjustment is commented where it is made). A third set keeps every finding of the pre-commit review as a regression test, with one test for each code path a mutation once survived.

## Design principles

- **Logic before screens.** Parsing, merging and matching live in a pure Kotlin module with no Android dependency, tested in seconds on any JVM.
- **Money is integer minor units.** No floating point anywhere. Currency is part of the type.
- **Stable identity.** Messages are keyed by a keyed HMAC of sender, timestamps and text. Labels and corrections attach to keys, so they survive rescans and parser upgrades.
- **Append-only inputs, recomputable views.** Messages and user edits are only ever added. Events carry a parser version; transactions, links and gaps are always rebuilt from them.
- **Private by construction.** Every type that holds message text or parsed values overrides `toString()`. Parser failures are reduced to an error class name. Nothing is logged. The app ships without the `INTERNET` permission.
- **Fail closed.** Safety checks that cannot complete refuse the operation rather than pass it.

## Repository layout

```
core/      Pure Kotlin domain: money, keys, events, classifier, ledger types
app/       Android application (Jetpack Compose)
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
./gradlew :app:assembleDebug # debug build, separate .dev application ID
adb install -r app/build/outputs/apk/debug/app-debug.apk
```

## Testing

| Layer | Scope | Runs |
|---|---|---|
| Unit | Money parsing and arithmetic, key stability, classifier contracts, failure redaction | Everywhere |
| Template | Each message template against a synthetic fixture | Everywhere |
| Engine | Merge, matching, pairing, ordering, idempotency under shuffled input | Everywhere |
| Private corpus | Every message from every allowed sender classified with zero unknowns; per-template counts pinned in a private file; reports counts and keyed hashes only, including on failure | Owner's machine only |
| Leak audit | Generic detectors for export content, phone numbers, account endings, AI attribution and blocked file types; private layer for real IDs, references, balances and names | Every commit and push; full history in CI |

## Parsers

| Sender | Templates | What becomes money |
|---|---|---|
| Airtel Money | Sends, till and paybill payments, receipts, electricity, bundles, airtime | Every movement, with fee and running balance |
| Absa | Card debits (merchant, city, country, pending), account debits and credits, reversals, refunds, foreign-currency charges | Every movement; one-time PINs and codes are discarded unread |
| PesaLink | Sent and received notices | Evidence only: attaches a recipient to the Absa movement it describes |
| Kenya Power | Prepaid token receipts | Evidence only: adds energy bought to the Airtel payment; the token and meter number are never stored |

Each parser checks failure, decline and promotional wording before reading money, refuses look-alike characters in amounts and IDs, accepts only real ISO currency codes, bounds every pattern, and returns *unknown* rather than guessing.

## Data safety

Real financial data is handled as a hazard, not a convenience.

- Raw exports and private settings are ignored by Git and excluded from AI tooling.
- `pre-commit` audits exactly what is staged and runs the test suite. `commit-msg` audits the message. `pre-push` audits every added line, file name, message and author in the commits being pushed, plus the full tree at each tip.
- Every blob is decoded as UTF-8 or either UTF-16 byte order; anything that does not read as text fails the audit, and allowed images must carry valid image headers.
- App data is excluded from cloud backup, device-to-device transfer and transfer to iOS, verified on the target device with `bmgr`.
- Test fixtures are synthetic: real message templates with every value replaced. Phone numbers in fixtures come from a reserved range.

## Roadmap

| Phase | Scope | Status |
|---|---|---|
| 0 | Toolchain, repository, data-safety hooks | Done |
| 1 | Prove SMS access on the target device | Done |
| 2 | Domain model, stable keys, private test harness, leak audit | Done |
| 3 | Parsers for Airtel Money, Absa, PesaLink and Kenya Power | Done |
| 4 | Merge, match, pair and reconcile | Done, except statement reconciliation (needs a statement) and gap reason codes (owner review) |
| 5 | App foundation: ingestion, storage, review | Next |
| 6 | Categories and the "what was this for?" prompt | |
| 7 | Insights | |
| 8 | Bank statement reconciliation | |
| 9 | Optional AI digest, bring your own key | |
| 10 | Hardening | |

## Non-goals

Play Store distribution, iOS, cloud sync, budgeting, and any action on an account. Themis only reads.

## Licence

To be decided before the repository is made public.
