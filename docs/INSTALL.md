# Install Shelf Contained

You need an Android phone or tablet with Android 6.0 or newer. The app is not in an app store. You get it from this repository.

Version 1.3.0 was tested on one Android 6 tablet and on emulators with Android 10 and 16. No real phone has run it yet. Read aloud ran on the tablet with its Google voice, with the sound turned off, and the Google Cloud voice has never run with a real key. If something is wrong on your phone, please [open an issue](https://github.com/abe238/shelf-contained/issues).

## On the device

1. Open the [latest release](https://github.com/abe238/shelf-contained/releases/latest) in the device's browser.
2. Tap `shelf-contained.apk`, and open it when the download is done.
3. Android says that your browser may not install apps. This is normal for any app that comes from a website. Tap **Settings**, allow your browser, and go back. On Android 7 and older the switch is in **Settings**, **Security**, **Unknown sources**.
4. Tap **Install**.
5. Turn that permission off again if you like. The app does not need it.

Google Play Protect may offer to scan the app. You can let it.

If an old tablet's browser cannot open GitHub, download the file on a computer and use one of the ways below.

## From a computer, with a cable

1. On the device, open **Settings**, **About**, and tap **Build number** seven times. Then turn on **USB debugging** in **Developer options**.
2. On the computer, install Google's [platform tools](https://developer.android.com/tools/releases/platform-tools), which include `adb`.
3. Connect the cable, accept the question on the device, and run this with the name of the file that you downloaded:

```
adb install -r shelf-contained.apk
```

You can also copy the file to the device and open it in a file manager.

## Updates

The app never checks for updates, because it never connects by itself. You have two choices:

- Watch this repository on GitHub (**Watch**, **Custom**, **Releases**), and install the new file over the old one. Your books and places stay.
- Use [Obtainium](https://github.com/ImranR98/Obtainium), an app that gets updates straight from GitHub. Add `https://github.com/abe238/shelf-contained` there. Obtainium needs Android 8 or newer.

Removing the app removes your books, places and highlights with it. Save a backup first: tap the **i** at the top of the library, then **Save a backup**. A backup does not hold the books themselves.

## Check that the file is ours

Each release has a file `shelf-contained.apk.sha256`. On a computer, in the folder with both files:

```
shasum -a 256 -c shelf-contained.apk.sha256
```

Every release is signed with the same key. Android refuses an update that is signed with another one. To see the signature yourself, use `apksigner` from the Android build tools:

```
apksigner verify --print-certs shelf-contained.apk
```

The SHA-256 digest of the certificate is:

```
df22b143aca49fd68fa43b1dcf997eade4e0d7f6e8e290b72f1fa94e1b91027c
```

## If it does not open

"This device's Android System WebView is too old": the app draws its pages with a part of Android that is updated separately. Open the Play Store, search for **Android System WebView**, and update it. On Android 7, 8 and 9 it can be **Chrome** that needs the update. Version 60 or newer is enough.

"App not installed": free some space and try again. If it still fails, an app with the same name and another signature may be there, for example one that you built yourself. The two cannot replace each other, so that one has to go first. **Removing it deletes every book in it, and a backup does not hold the books.** Before you remove it, save a backup and make sure that you have the file of each book somewhere else, or can download it again.

## Build it yourself

You need:

- JDK 21
- The Android SDK with platform 36 and Build Tools 36.0.0. [Android Studio](https://developer.android.com/studio) brings it along.
- About 2 GB of free space and an internet connection for the first build

Get the source:

```
git clone https://github.com/abe238/shelf-contained.git
cd shelf-contained
```

Tell the build where the SDK is, if you do not use Android Studio:

| System | Command |
| --- | --- |
| macOS | `export ANDROID_HOME="$HOME/Library/Android/sdk"` |
| Linux | `export ANDROID_HOME="$HOME/Android/Sdk"` |
| Windows (PowerShell) | `$env:ANDROID_HOME = "$env:LOCALAPPDATA\Android\Sdk"` |

Build the app, and install it on the connected device. On Windows, write `.\gradlew.bat` in place of `./gradlew`:

```
./gradlew assembleDebug
./gradlew installDebug
```

The file is at `app/build/outputs/apk/debug/app-debug.apk`. It is signed with a key that your computer made, so it does not install over a release from this page, and a release does not install over it.

In Android Studio: **File**, **Open**, pick the folder, wait until it is ready, and press **Run**.
