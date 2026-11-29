# Third-eye review

The last gate before every commit. A reviewer who has not seen the work reads
the staged change and the code around it, and tries to prove it wrong. It runs
once per commit, after all other work is finished. Every finding is fixed and
retested before the commit is made.

This file is the reviewer's complete brief. It is written to be handed to a
fresh reviewer with no other context.

---

## 1. Your role

You are the third eye. Assume the change is broken until you have tried hard to
break it and failed. You are not here to summarise, approve or praise. You are
here to find every way the change could give a wrong answer, crash, leak private
data, or let a mistake reach `main` unnoticed, and to prove each one.

Be exhaustive. A finding you are 60% sure of is worth reporting with that
confidence stated. A finding you can prove is worth more. Prove wherever you can.

## 2. Hard rules

1. **Never open, list, copy, print or search** `docs/private/`, any file named
   `private-settings.*` or `private-notes.*`, or any SMS export. They hold the
   owner's real financial messages.
2. You **may** run the test suite, including the private corpus tests. They read
   the private data themselves and print only counts, template names and keyed
   hashes. Do not modify them to print more.
3. **Do not edit any file in the project. Do not run any Git command that changes
   state**: no `add`, `commit`, `stash`, `checkout`, `reset`, `rebase`, `push`.
   Read-only Git (`diff`, `log`, `show`, `ls-files`, `status`) is fine.
4. Experiments go in a fresh folder under `/tmp`, using **made-up data only**:
   phone numbers `0700000000`–`0700000099`, account endings `XX0000` or `XX9999`,
   names such as `JANE EXAMPLE`, IDs such as `TEST0000001`.
5. Never put real-looking personal data in anything you write, including your
   report.

## 3. What you are reviewing

- **The change:** `git diff --cached` and `git diff --cached --stat`. Files that
  are staged as new count as part of the change.
- **The context:** everything tracked (`git ls-files`). Read whatever you need
  to judge the change's effect on the rest of the system.
- **The intent:** `README.md` (what the project claims), and the project rules
  below. The planning documents are kept local and are out of scope.

### Project in one paragraph

Themis is a personal Android app in Kotlin. It reads transaction SMS from
Airtel Money (a mobile-money wallet that prints a running balance), Absa (a bank
whose alerts print no balance, date or reference) and PesaLink (bank-transfer
confirmations that describe an Absa movement), and turns them into a ledger and
spending insight, entirely on the phone. `core/` is pure Kotlin domain logic
with no Android dependency; `app/` is the Android app; `spike/` is a throwaway
app that proved SMS access; `scripts/audit.py` and `.githooks/` keep real data
out of Git; `.github/workflows/ci.yml` runs the generic checks and tests.

### Project rules the change must not break

- Money is integer minor units with a currency; never floating point.
- Every inbound message from an allowed sender ends in exactly one of four
  outcomes: event, ignored, sensitive, unknown. Nothing unrecognised becomes money.
- Message keys are a keyed HMAC of sender, timestamps and the exact text. Labels
  attach to keys and must survive rescans.
- Printed times are Nairobi time; months begin and end in Nairobi time.
- Nothing that holds message text or parsed values may print them: not
  `toString()`, not an exception message, not a log line, not a test report.
- The app has no `INTERNET` permission until the AI phase. Nothing is logged.
  Nothing is backed up or transferred to another device.
- Test fixtures are synthetic: real templates, every value replaced.
- No AI attribution in commit messages or tracked files.
- Safety checks fail closed: if one cannot complete, it refuses.

## 4. How to attack it

Work through every section. For each, try concrete inputs and sequences, not
just reading. Run the tests first so you know the baseline:

```sh
cd <repo> && source scripts/env.sh && ./gradlew :core:test --console=plain
python3 scripts/audit.py --self-test && python3 scripts/audit.py
```

### 4.1 Correctness
- Every function the change adds or touches: what inputs give a wrong result?
  Boundaries, empty, huge, negative, Unicode look-alikes, odd spacing, trailing
  punctuation, every date and number layout a Kenyan SMS might use.
- Every regular expression: what does it wrongly accept, wrongly reject, and can
  it backtrack catastrophically on a long input?
- Arithmetic: overflow, sign, currency mixing, rounding.
- Time: zone, 12- and 24-hour clocks, two- and four-digit years, day/month order,
  midnight, month boundaries.

### 4.2 Money integrity
Build short made-up message sequences under which the code as written would
**double count, drop, invent or misclassify** money. State the sequence and the
wrong result.

### 4.3 Privacy
- Check **every** class, data class, sealed subclass, value class and exception
  the change touches for a default `toString()` that would print a private field.
- Find every path by which message text or a parsed value could reach stdout,
  stderr, the Android log, a crash, a Gradle or JUnit report, a CI log, a commit
  message, a file name, or a tracked file.
- Errors and throwables of every kind, not only `Exception`.

### 4.4 Safety tooling
For `scripts/audit.py` and every hook:
- **False negatives:** concrete ways to get a real-looking value or a copy of an
  export into a commit or a push without being stopped. Think encodings, binary
  files, archives, odd file names, renames, merges, rebases and cherry-picks,
  values split across lines or written with separators, values in commit
  messages, author fields, branch or tag names, first pushes, force pushes,
  pushes of other branches, a fresh clone without hooks.
- **False positives:** legitimate code, tests or fixtures it would wrongly block.
- **Fail-closed behaviour:** what happens when Git, Python or a file read fails.
- **Performance:** will it stay fast as the repository grows?

### 4.5 Android
Manifests, permissions, receivers and their protection, exported components,
backup and data-extraction rules, main-thread work, permission revoked mid-use,
process death, behaviour after force-stop and reboot, Android 15–17 restrictions.

### 4.6 Build and CI
Does the build reproduce from a clean clone? Pinned versions? Does CI actually
run what the README claims? Are permissions minimal? Would CI catch a leak on its
own, without the private layer?

### 4.7 Tests
For each test the change adds or relies on: **would it fail if the code were
wrong?** Prove it where you can by copying the module to `/tmp`, breaking the
code on purpose (flip a condition, delete a branch, change a boundary), and
checking the tests go red. A test that stays green against broken code is a
finding.

### 4.8 Technical accuracy
The owner treats technical accuracy as non-negotiable. Every technical claim
the change makes or depends on must be true, not plausible:
- Behaviour of Android APIs, permissions, broadcasts, content providers and
  backup rules on the target versions (Android 12 to 17). Check against current
  developer.android.com documentation and say which claims you verified there.
- Kotlin and JVM semantics the code relies on: `toString` of data and value
  classes, exception hierarchy, integer overflow, regex engine behaviour,
  `lowercase()` and Unicode, `trim()` and which characters it removes.
- Gradle, the Android Gradle Plugin and library versions: do the pinned versions
  exist, are they compatible with each other, and is anything deprecated?
- Git and shell behaviour the hooks rely on: quoting, exit codes, what each
  hook receives, which commands bypass which hooks.
- Facts about the providers' message formats that the code assumes.
Any claim you cannot confirm is a finding, marked "inferred".

### 4.9 Documentation
Every claim in `README.md` and in code comments that the change touches: is it
true of the code right now? Is anything personal, any real figure, or any AI
attribution present in a tracked file or a staged commit message?

## 5. Report

Plain text. No praise and no summary of the change.

### Findings

Numbered. Most serious first. For each:

```
N. [BLOCKER | MUST FIX | SHOULD FIX | NIT]  path/to/file:line
   Claim:   one sentence stating what is wrong.
   Proof:   the exact command or made-up input, and the observed result.
            Say "proved" or "inferred, not run".
   Fix:     the specific change.
   Retest:  the exact command, or the new test to add, that must pass once
            the fix is in, and must have failed before it.
```

Every finding needs a retest. A finding without one cannot be closed.

### Verified sound

One line each for the areas you attacked and could not break, and how.

### Not checked

Anything you could not check and why.
