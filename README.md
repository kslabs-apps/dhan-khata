# Dhan Khata

English · [हिंदी में पढ़ें](README.hi.md)

> Part of the [KS Labs](https://github.com/kslabs-apps).

A small, private expense tracker. All data stays on the device: no internet permission, no account, no ads.

- Add an expense in three taps.
- Bank accounts, cash and credit cards with their bills and due dates.
- EMIs, with the exact amounts you type.
- Money lent to and borrowed from people.
- Budgets, and a look at each month and financial year.
- Offline reminders, app lock, encrypted backup, CSV export.
- English and Hindi, light and dark.

| | |
|---|---|
| **Platform** | Android |
| **Tech stack** | Kotlin, Jetpack Compose, Room on SQLCipher |

## Getting started

```bash
git clone --recurse-submodules <repo-url> ks-expense-manager
cd ks-expense-manager
./gradlew assembleDebug
```

What it does and how: [specs/](specs/index.md). What changed: [CHANGELOG.md](CHANGELOG.md).

## Release

Releases are cut by pushing an annotated Android tag on `main` (`git tag -a android-v1.2.3 -m android-v1.2.3 && git push origin android-v1.2.3`).
How the shared release workflow works: [ks-utility](https://github.com/kslabs-apps/ks-utility/blob/main/specs/release-workflow.md).

## Privacy

No data collected, no internet: see [PRIVACY.md](PRIVACY.md). Google Play: [specs/google-play.md](specs/google-play.md).

## License

MIT. See [LICENSE](LICENSE).
