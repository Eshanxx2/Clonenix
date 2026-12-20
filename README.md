# Clonenix

Old-style app cloner for Android by Eshan Ahmed Emon.
Pick an installed app and get a side-by-side copy with its own
separate data and login — like the classic App Cloner.

## Download
Latest APK (v1.1.0): https://github.com/Eshanxx2/Clonenix/raw/main/Clonenix.apk

## Features (v1.1.0)
- Search installed apps; sort by name, size, or clones first.
- Multiple clones of the same app (Clone 2, Clone 3, ...), each with
  its own package name, data and login.
- Custom clone name with a home-screen shortcut in that name, so
  clones are easy to tell apart.
- "My Clones" list: open, shortcut, app info, or uninstall a clone.
- Clone directly from an .apk file picked from storage.
- Long-press any app for quick actions; free-space display.

## How it works
- Derives a new package name of the same length as the original.
- Patches binary AndroidManifest.xml (package, provider authorities,
  custom permissions, intent actions — never class names),
  resources.arsc and classes*.dex (with string_ids re-sorted and
  every string reference remapped, checksums recomputed).
- Handles split APKs: all splits are cloned and installed together
  in one PackageInstaller session.
- Re-signs clones on-device with a generated key using apksig
  (Apache-2.0, AOSP — https://android.googlesource.com/platform/tools/apksig).

## Honest limits
- Clones do not receive Play Store updates.
- Some apps check their signature / Play Integrity (banking apps,
  some Google sign-in flows) and may refuse to run as a clone.
- The clone's own name/icon stay the same as the original; use the
  custom-name home-screen shortcut to tell clones apart.

Original code. Third-party: apksig (Apache License 2.0).
