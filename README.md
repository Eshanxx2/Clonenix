# Clonenix

Old-style app cloner for Android by Eshan Ahmed Emon.
Pick an installed app and get a side-by-side copy with its own
separate data and login — like the classic App Cloner.
Bangla + English UI, Teal-Violet Dark theme + light toggle.

## Download
Latest APK (v1.2.0): https://github.com/Eshanxx2/Clonenix/raw/main/Clonenix.apk

## Features (v1.2.0)
- Clone with its **own name and icon**: edit the name before cloning,
  pick an icon photo from the gallery or a colour/letter/emoji preset.
  The launcher shows the clone's own name/icon.
- Bangla / English language toggle; Teal-Violet Dark theme (deep charcoal #141414,
  teal-to-violet gradient, rounded glass cards, bottom navigation) + light theme
  and accent colours.
- Multiple clones of the same app, batch clone (pick many at once),
  clone from an .apk file, search + favourite/pin apps.
- "My Clones": open, home-screen shortcut (auto after cloning if you
  choose), app info, uninstall, storage size per clone.
- Clone lock (PIN / fingerprint when opening from Clonenix),
  hidden clones (not in the launcher), decoy calculator with secret PIN.
- Clone update checker: when the original app updates, update the
  clone in place keeping its data.
- Backup/restore of clones (APKs + name/icon/lock/settings),
  clone history, permission viewer, clone APK export/share,
  notification marks, stop-all-clones, home-screen widget.

## How it works
- Derives a new package name of the same length as the original.
- Patches binary AndroidManifest.xml (package, provider authorities,
  custom permissions, intent actions — never class names; plus the
  clone's label/icon/launcher visibility), resources.arsc (package
  strings + a new icon resource entry) and classes*.dex (with
  string_ids re-sorted and every string reference remapped,
  checksums recomputed).
- Handles split APKs: all splits are cloned and installed together
  in one PackageInstaller session.
- Re-signs clones on-device with a generated key using apksig
  (Apache-2.0, AOSP — https://android.googlesource.com/platform/tools/apksig).

## Honest limits (Android rules)
- Clones do not receive Play Store updates (Clonenix can update a
  clone itself when the original app changes).
- Some apps check their signature / Play Integrity (banking apps,
  some Google sign-in flows) and may refuse to run as a clone.
- Data/login inside a clone cannot be backed up (app sandbox);
  backup covers the clone APKs and Clonenix settings.
- Clone lock applies when opening from Clonenix/widget; opening
  directly from the launcher bypasses it.
- Hidden clones still appear in Settings > Apps.
- Full Force stop of another app needs system permission;
  Clonenix kills background processes and links to App info.

Original code. Third-party: apksig (Apache License 2.0).
