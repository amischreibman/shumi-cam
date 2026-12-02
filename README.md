# המצלמה של שומי (Shumi camera app)

Android app (`il.shumi.camera`) that turns an old phone into a live security camera.
A WebView wraps `app/src/main/assets/index.html` + PeerJS 1.5.4; WebRTC goes through the free PeerJS cloud server, with a 10-digit viewer code.

## Project

- Android Studio / Gradle project. compileSdk 36, targetSdk 36, minSdk 23.
- versionCode 6, versionName 1.5 (`app/build.gradle.kts`). Raise versionCode for every upload to Google Play.
- Launcher icon: adaptive icon (`res/mipmap-anydpi-v26`, vectors in `res/drawable`) plus PNGs for Android 6-7.
- Play Store icon (512x512): `store/play-store-icon-512.png`. Icons are regenerated with `python3 tools/render_icons.py`.

## Building

Open the folder in Android Studio, or:

```
./gradlew assembleDebug      # debug APK for testing on a phone
./gradlew bundleRelease      # app/build/outputs/bundle/release/app-release.aab
```

### Release signing (upload key)

Secrets never go into the repository. The release build reads them from `~/.gradle/gradle.properties`
or from environment variables with the same names:

```
SHUMI_UPLOAD_STORE_FILE=/path/to/upload-key.jks
SHUMI_UPLOAD_STORE_PASSWORD=...
SHUMI_UPLOAD_KEY_ALIAS=upload
SHUMI_UPLOAD_KEY_PASSWORD=...
```

When they are missing, `bundleRelease` still runs but produces an unsigned bundle.
Google Play App Signing holds the app signing key; the key above is only the upload key.

## Updates

- In-app updates use the Google Play In-App Updates API (flexible flow, `UpdateHelper.java`).
  They work only for installs from Google Play; test them with Play internal app sharing or an internal testing track.
- The home screen has: automatic check on launch (on by default), a "check now" button, and a shortcut to the
  app's Play Store page, where automatic installation of updates is turned on or off (an app cannot change that setting).
- An update downloads in the background and its install (which restarts the app) is offered only on the home screen,
  so a running camera or viewer is never interrupted.
