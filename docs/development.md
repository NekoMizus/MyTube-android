# Development

Use JDK 17, Android SDK Platform 36, Build Tools 35.0.0 and Platform Tools.
The Gradle wrapper pins the build tool version. Set `ANDROID_HOME` or
configure the SDK through Android Studio. Android 6.0 (API 23) is the
minimum runtime. The [build guide](https://github.com/NekoMizus/MyTube-android#build-from-source)
includes the build and install commands.

## Code layout

All application code lives under `app/src/main/java/io/github/nekomizus/mytube`.

| Location | Responsibility |
| --- | --- |
| `MainActivity.kt`, `SessionModel.kt` | Start the app, verify the server and manage sign-in, recovery and sign-out. |
| `data/` | Normalize addresses, call the API with OkHttp, parse responses and store device data. |
| `ui/` | Render Compose screens, handle navigation and retain loaded pages while browsing. |
| `player/` | Request playback links, track download jobs and manage the Media3 service and player. |
| `app/src/main/res/` | Supply icons, themes, user-facing strings and backup exclusions. |

The [server API reference](https://github.com/NekoMizus/MyTube/blob/main/docs/api.md)
defines routes, permissions and response fields. Keep bearer credentials
on API requests. Use signed URLs for player and image requests.

## Verify changes

```sh
./gradlew :app:testDebugUnitTest :app:lintDebug
./gradlew :app:connectedDebugAndroidTest
./gradlew :app:assembleRelease :app:lintRelease
```

The JVM tests use JUnit, MockWebServer and Robolectric. The connected tests
use an English-language emulator with a signed-out debug install. They
serve test responses on device loopback, exercise Android Keystore and
verify custom ports, token handling, sign-out and session expiry.

For a playback check, [connect](connecting.md) to a test instance with a
downloaded video. Seek, change quality, rotate the device, toggle
fullscreen and reopen the video. Verify that position and captions work
with the streams your server provides.

The debug application ID ends in `.debug`. The release build uses
`io.github.nekomizus.mytube`, shrinks code and resources, and produces an
unsigned APK. Sign distribution builds with your own private key outside
the repository.

For a multi-device check, connect a test browser and phone to the same
account. Enable sync separately and confirm changes travel in both
directions. Disconnect the phone and check its original activity. Test
the channel bell, inbox, Home blocks and Shorts with a populated library.
While playing a video, test Back, expanding and closing the miniplayer,
picture in picture, and locking the phone with background audio both off
and on. Check that signing out stops playback.

## Device integration checks

- Save a video and stop the app. Disconnect the test server, restart,
  play the copy and delete it. Test cancellation and an expired media
  ticket. Check that changing accounts removes access to the old files.
- Enable a channel bell and opt into upload notifications. Test both
  permission choices. WorkManager polls `GET /notifications/inbox`
  using a saved password session. Verify repeated polls leave the read
  count unchanged and only notify once per upload. Immediate push would
  need a separate delivery service.
- Share a text link before signing in and open another while playing.
  Check a wrong port and a missing proxy prefix. The manifest declares
  unverified web intents for third-party hosts. Only enable verified
  App Links for a domain publishing Digital Asset Links for the signed
  package. Use text sharing for user-configured hosts.
- Rotate and resize the app during Watch. Try both double-tap directions,
  the accessible ten-second buttons and Shorts likes. On a Play services
  device, select a real Cast receiver, seek and disconnect. The default
  media receiver needs direct access to signed media and byte ranges.
  Check a blocked server, ticket renewal and an unsupported codec.
- Check Settings with and without network access. Stable releases use
  `vMAJOR.MINOR.PATCH` tags in the Android repository. Checks use its
  public GitHub releases API without MyTube authentication.

## Build the manual

Use a Python 3.12 virtual environment and run these commands at the
project root.

```sh
python -m pip install -r docs/requirements.txt
python -m sphinx -n -W -b html docs docs/_build/html
```

Open `docs/_build/html/index.html` to preview the result.
