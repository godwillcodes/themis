# Themis

An on-device Android app that turns bank and mobile-money SMS into a clear picture of where money goes. Named for the Greek goddess of the scales.

Built in public at [godwill.codes](https://godwill.codes).

## What it does

- Reads transaction SMS from Airtel Money, Absa and PesaLink.
- Parses them with rules, on the phone. Nothing is uploaded.
- Merges duplicate notifications, matches transfers between your own accounts, and checks that balances add up.
- Shows spending by category, fees paid, and rule-based warnings.
- Optionally sends a summary (never raw messages) to a language model using your own API key for a weekly plain-language digest.

## Status

Phase 0 of 10: tooling and project skeleton in place. The scope, build plan and build log are kept out of the repository until public copies exist.

## Building

```sh
source scripts/env.sh   # points at a self-contained toolchain in ~/themis-toolchain
./gradlew :core:test
./gradlew :app:assembleDebug
```

## Privacy

Raw SMS exports live in `docs/private/`, which is gitignored. Test fixtures use real message templates with all personal values replaced.
