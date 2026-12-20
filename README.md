# Clonenix

Old-style app cloner for Android by Eshan Ahmed Emon.
Pick an installed app and get a side-by-side copy with its own
separate data and login — like the classic App Cloner.

## Download
Latest APK (v1.0.1): https://github.com/Eshanxx2/Clonenix/raw/main/Clonenix.apk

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
- Clone name/icon stay the same as the original.

Original code. Third-party: apksig (Apache License 2.0).
