# Tycoon Runner

Runs your own PC copy of Game Dev Tycoon on Android, including Workshop mods. Built for the Retroid Pocket Duo; needs Android 10 or later.

Unofficial, and not affiliated with or endorsed by Greenheart Games. **No game files are included:** you need to own the game.

## Install
1. Download the APK from [Releases](https://github.com/NoName4U/TycoonRunner/releases/latest) and open it on your device.
2. Open Tycoon Runner and tap **Download from Steam**. Scan the code with the Steam app, using the account that owns the game.
   Or copy your PC `Game Dev Tycoon` folder, or a zip of it, to the device and import that.
3. Play.

With a Steam sign-in, **Workshop mods** browses the Workshop and adds mods, and saves sync with Steam Cloud when you press Play and when you exit. Steam also counts your play time and unlocks achievements as you earn them. The start screen shows how each of these is doing. **Show me as in-game**, in Settings, is off unless you turn it on.

On a device with two screens, **Game info on the other screen** in Settings moves the sales, lab and trend panels to the screen the game isn't using. It is off unless you turn it on.

Your saves are copied when you open the game, if they've changed. **Automatic backups** in Settings lists the last 5 copies (up to 20 MB in all) and can put one back. They are deleted with the app, so use **Back up saves** to keep a copy elsewhere.

The app checks this repo for new releases when it opens. Android asks you to confirm each update.

## How it works
The PC game is HTML and JavaScript. `GameActivity` serves the imported folder to a WebView, and
`app/src/main/assets/shim.js` stands in for the desktop parts (`fs`, `path`, `nw.gui`, the Steam plugin).

- Saves are files in the app's private storage, not WebView localStorage, which is too small.
- `Steam.java` signs in and downloads the Windows depot with [JavaSteam](https://github.com/Longi94/JavaSteam). It reuses files whose hash
  matches, so downloads resume and updates only fetch changes. It has no Android code, so it can be tested on a desktop JVM.
- Sign-in is by QR code only. `SteamAccount` encrypts the token with the Android Keystore. Never log it or expose it to the game's page.
- `Workshop.java` lists and subscribes, `Mods.java` installs. Downloads are checked against the SHA-1 in Steam's link. Only mods the app installed
  are removed when a subscription ends, and never because of an empty reply.
- `Cloud.java` decides which way saves sync; `SteamCloud.java` moves them. It runs outside the game, whose own cloud code can overwrite saves when
  a second device joins. If both sides changed, the player chooses, and the replaced side is copied first. Saves under a running game are never changed.
- `Screen.java` holds the look the app's own screens share: pure black for OLED, with a white outline on whatever the controller has selected.
- `Info.java` and `assets/info.html` draw the game's panels on the second screen. `shim.js` sends them what to draw, and hides the originals only while that screen is showing.
- `Backups.java` makes, limits and restores the automatic save backups.
- `Keyboard.java` is the app's own keyboard, for touch and controllers. `shim.js` opens it when a text box is tapped or the game selects one, and makes the edits.
- `PlayTime.java` tells Steam the game is running, only while it is on screen. Playing in two places signs an account off, so it waits while the
  account is in a game elsewhere.
- Inside the game, Steam is a stand-in. Achievements go to the app, which stores them on Steam and tells the game only once Steam has them; until then the game sends them again whenever a save is loaded. Steam replaces up to 32 achievements with every write, so `Achievements.java` always starts from a fresh read, only adds, and reads back afterwards.
- **Workshop sync must fail, never return an empty list.** The game deletes any Workshop mod missing from a successful reply.
- `file://` is stripped from mod scripts as they are served.
- **The game and mods are offline.** Only the app itself uses the internet. `GameActivity` blocks the WebView's network,
  and must keep doing so: mods are third-party code.
- A Java `null` from the bridge reaches JavaScript as `undefined`. Test with `== null`.

## Build
`./gradlew assembleRelease` with the Android SDK (platform 35) and JDK 17+.

Official builds are signed with a key that isn't in this repo (`app/sideload.keystore` and `keystore.properties`).
Builds signed with another key can't install over an official one, and uninstalling deletes saves, so back them up first.

To release: raise `versionCode` and `versionName`, rewrite `RELEASE_NOTES.md`, and push to `main`. GitHub Actions builds, signs and publishes it.

## Tests
- `DeviceCheck` (androidTest): imports a real copy, then plays through the WebView. The import and PC save steps have passed on an Android 14 emulator.
  The game steps have not run: WebView crashed on that emulator even on a blank page.
- `DeviceCheck` with `-e mode steam`: real Steam without an account. Passed on an Android 11 emulator: encrypted sign-in storage, finding the
  game's depot, and downloading a free package. Signing in and downloading the game itself need an account that owns it.
- The Workshop and cloud code has no Android code either. Checked on a desktop JVM: 45 real mods installed, and every sync case against a stand-in cloud.
  Listing an account's subscriptions and real cloud transfers need an account that owns the game.
- `StoreTest` (unit tests): written but not yet run, because Robolectric's runtime couldn't be downloaded.

## License
GPL-3.0, for the code in this repo only. Game Dev Tycoon belongs to Greenheart Games.

The app includes JavaSteam and Bouncy Castle (MIT), OkHttp, Kotlin, ZXing and Apache Commons Lang (Apache 2.0), Protocol Buffers and
zstd-jni (BSD), and XZ for Java (0BSD).

The Android robot is reproduced or modified from work created and shared by Google and used according to terms described in the
Creative Commons 3.0 Attribution License.
