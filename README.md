# MyTube for Android

![Android 6.0+](https://img.shields.io/badge/Android-6.0%2B-3DDC84)
![Kotlin](https://img.shields.io/badge/Kotlin-7F52FF)
[![MIT license](https://img.shields.io/badge/license-MIT-green)](LICENSE)

Connect to a self-hosted [MyTube](https://github.com/NekoMizus/MyTube)
instance to browse channels, manage playlists and watch videos. Search
YouTube or Nico and queue downloads on your server when your account allows it.

## Setup

1. Install JDK 17 and the Android SDK with Platform 36, Build Tools 35.0.0
   and Platform Tools. Set `ANDROID_HOME` to your SDK directory.
2. Connect a phone with USB debugging enabled or start an emulator.
3. Build and install the app from a terminal.

```sh
git clone https://github.com/NekoMizus/MyTube-android.git
cd MyTube-android
./gradlew :app:assembleDebug
adb install -r app/build/outputs/apk/debug/app-debug.apk
```

On Windows, use `gradlew.bat`. You can also open the project in Android
Studio and run the **app** configuration.

Open **MyTube**, enter your instance IP or URL and optionally set **Port**.
Check the displayed address, tap **Connect** and sign in.

See the [connection guide](docs/connecting.md) for network examples or
[the manual](docs/index.md) for playback, privacy and development.
