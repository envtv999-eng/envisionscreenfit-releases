# Envision Screen Fit

Android TV app that shrinks the whole picture to fit TVs that cut off the edges, on boxes with no built-in screen-position setting. You line up four blue corners using the remote: down shrinks, up grows.

- Package: `com.envisiontv.screenfit`
- Size: tiny (no libraries, vector graphics only)
- Works on: Android 4.3 – 10 (most generic Android boxes, Fire OS 5–7)
- Doesn't work on: Android 11+ (Google removed system overscan). The app explains the alternatives on those boxes.

## Cloud build

Every push to `main` builds a signed APK on GitHub and publishes it as a release:
https://github.com/envtv999-eng/envisionscreenfit-releases/releases/latest/download/EnvisionScreenFit.apk

Signing uses `signing/screenfit.p12` (alias `screenfit`), unlocked by the `SIGNING_PASS` repo secret. Keep that password backed up: losing it means future builds can't update installed copies.

## Build (on a PC)

```
gradlew.bat assembleRelease
```

Output: `app/build/outputs/apk/release/app-release.apk`

To sign with the Envision release key, put these in `%USERPROFILE%\.gradle\gradle.properties` (or pass them with `-P`):

```
ENVISION_KEYSTORE=C:/Users/<you>/Documents/Envision/envision-release.jks
ENVISION_STORE_PASSWORD=...
ENVISION_KEY_ALIAS=envision
ENVISION_KEY_PASSWORD=...
```

Without them, the release APK is signed with the debug key.

## One-time setup on each box

No PC needed: turn on ADB debugging in Developer options, open Screen Fit, press **Set up automatically** and accept the prompt (tick Always allow). Or from a PC:

```
adb connect <box-ip>
adb install app-release.apk
adb shell pm grant com.envisiontv.screenfit android.permission.WRITE_SECURE_SETTINGS
```

Rooted boxes can use the in-app **Set up with root** button instead.

## Remote controls on the fit screen

| Button | Action |
|---|---|
| ▼ / CH- | Shrink picture (hold to speed up) |
| ▲ / CH+ | Grow picture |
| ◀ ▶ | All edges → Top → Bottom → Left → Right |
| OK | Save |
| BACK | Cancel and restore |
| MENU | Reset to full |
