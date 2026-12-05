# SideSpeed brand attribution

## SideSpeed lightning bolt mark

The SideSpeed logo and launcher icons use an obsidian-and-emerald geometric lightning bolt mark designed for SideSpeed. The master raster mark is `docs/brand/sidespeed-logo-2026.png`; launcher, TV banner, desktop bundle, and tray assets below are generated from it by `docs/brand/make-icons.py`, and the in-app `SsLogoMark` renders the matching vector geometry directly in Compose:

- `app/src/main/res/mipmap-*/ic_sidespeed*.png` (Android TV app icon)
- `app/src/main/res/drawable-xhdpi/tv_banner.png` (Android TV / Fire TV home screen banner)
- `companion-android/src/main/res/mipmap-*/ic_sidespeed*.png` (Android Companion app icon)
- `companion-desktop/src/main/resources/icons/app.{png,ico,icns}` (Desktop installer icons)
- `companion-desktop/src/main/resources/tray.png` (Desktop tray icon)

## Typography

In-app headings, body copy, and the TV banner wordmark use **Plus Jakarta Sans** (`docs/brand/fonts/PlusJakartaSans-{Regular,Medium,SemiBold,Bold}.ttf`), licensed under the SIL Open Font License 1.1 (see `docs/brand/fonts/OFL.txt`). Bundled in `app/src/main/res/font/` and `companion/src/commonMain/composeResources/font/`. On the TV banner, `"Side"` is rendered in `#EEF2F7` and `"Speed"` in emerald `#34D399` over the `#080C11` obsidian canvas.
