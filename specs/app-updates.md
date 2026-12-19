---
type: Specification
title: App updates
description: How Dhan Khata tells the user how to get a newer version without any network access, following the suite's app-update behaviour within its offline rule.
tags: [update, github, release, settings, android, offline]
status: draft
---

# App updates

Every KS-Suite app has an **Updates** section ([suite behaviour](https://github.com/kslabs-apps/ks-utility/blob/main/specs/app-update.md)). Dhan Khata keeps its constraint (offline only), so it **never checks for updates by itself** and has no download or install step: the app has no `INTERNET` permission, and nothing in this section may add one.

- **Settings, Updates:** "Version X" and **Check for updates**, ks-utility's `OfflineUpdatesSection` (`com.ks:utility-app-update-ui`, decision D67). The button opens `https://kslabs-apps.github.io/#dhan-khata` in the user's browser with an `ACTION_VIEW` intent, and the line below it says so. The browser makes the request, not this app; the app sends nothing and learns nothing.
- No "Check for updates automatically" switch and no pop-up, since both need the network. `checkNoInternet<Variant>` still fails the build if the shared module ever brings the permission.
- The user installs the new APK by hand. Android accepts it as an update only when it is signed with the same key, which the suite's release signing keeps.
- Changing this (for example, allowing the one daily request the other apps make) is a change to [Constraints](constraints.md) and needs the owner's decision first.
- The Google Play build (`play` build type, the AAB) shows only "This is version X": no link, because Play updates the app ([Google Play](google-play.md)).
- ks-utility's suite check expects every app to check for updates; this app declares the allowed exception in `ks-suite-check.json` (`no-updater`, with this reason).
