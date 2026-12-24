<p align="center"><img src="docs/banner.png" alt="Tycoon Runner: your Steam copy of Game Dev Tycoon, on Android" width="100%"></p>

<p align="center">
<a href="https://github.com/NoName4U/TycoonRunner/releases/latest"><b>Download the latest version</b></a> · <a href="#install">Install</a> · <a href="#features">Features</a> · <a href="#questions">Questions</a>
</p>

# Tycoon Runner

Play your own Steam copy of Game Dev Tycoon on Android, with Workshop mods, cloud saves and achievements. Built for the Retroid Pocket Duo, and should run on other devices with Android 10 or later.

Unofficial, and not affiliated with or endorsed by Greenheart Games or Valve. **No game files are included:** you need to own the game.

## Install
1. Download the APK from [Releases](https://github.com/NoName4U/TycoonRunner/releases/latest) and open it on your device.
2. Open Tycoon Runner and tap **Download from Steam**. Scan the code with the Steam app, using the account that owns the game.
   Or copy your PC `Game Dev Tycoon` folder, or a zip of it, to the device and import that.
3. Play.

The app checks this repo for new versions when it opens. Android asks you to confirm each update, and your game and saves stay.

## Features

### Steam
- **Download and update the game** straight from Steam. You sign in with a QR code, so the app never sees your password.
- **Workshop mods:** browse the Workshop and add mods in the app.
- **Cloud saves:** sync when you press Play and when you exit. If both sides changed, you choose which to keep.
- **Achievements** unlock on Steam as you earn them, and the app lists the ones you still need.
- **Play time** is counted by Steam. **Show me as in-game** is off unless you turn it on.

Without a Steam sign-in, you can still import the game, mods and saves yourself.

### Two screens
Turn on **Game info on the other screen** in Settings to move sales, labs and trends to the screen the game isn't using. The graphs move just like they do in the game, and you can set the lab budgets there. It's black for OLED screens in dark mode.

### Mods
The second screen matches the look of the original game and these mods:
- **[TAG Mod](https://steamcommunity.com/sharedfiles/filedetails/?id=1527391789)**, light and dark.
- **[Ultimate Tycoon BETA](https://steamcommunity.com/sharedfiles/filedetails/?id=3816636242)**, in its Classic, Modern and Dark themes, with its own devices, Desk and Game report. Its author asks you to turn TAG Mod off when you use it.

Other mods can be added too, but how well each one works depends on the mod.

### Controls
Touch works everywhere. With a controller:

| Button | In the game | On the keyboard |
|---|---|---|
| Left stick | Moves the pointer | Chooses a key |
| D-pad | Jumps between buttons | Chooses a key |
| A | Clicks. Hold it to drag | Types it |
| B | Goes back | Deletes |
| X | | Space |
| Y | | Capitals. Press twice to keep them on |
| L1 and R1 | Change room | Move through the text |
| Right stick | Scrolls | |
| Start | Opens the menu | Done |

The app has its own on-screen keyboard. If you prefer Android's, turn **Tycoon Runner keyboard** off in Settings.

### Saves
- **Automatic backups:** your saves are copied when you open the game, if they've changed. The last 5 copies are kept, up to 20 MB in all. You can go back to one in Settings, and your current saves are backed up first.
- **Back up saves** makes a file you can keep elsewhere. Uninstalling the app deletes everything inside it, including the automatic backups.
- **Import saves** takes one of those files, or your PC's `.localstorage` file.

### Performance
Long games stay smoother: the app clears out finished graph animations, which the game itself keeps forever. **Show frame rate** in Settings lets you check.

## Questions
**Is the game included?** No. You need to own it on Steam, or have your own PC copy.

**Do I need two screens?** No. On one screen, everything stays on the game screen.

**Does it need the internet?** Only for Steam features and updates. The game and its mods run offline.

**Something went wrong. What now?** Use **Save diagnostic log** in Settings, and add the file to a [new issue](https://github.com/NoName4U/TycoonRunner/issues). Have a look through it first, since issues are public.

## For developers

### How it works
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
- `Info.java` and `assets/info.html` draw the game's panels on the second screen. `shim.js` sends them what to draw, and hides the originals only while that screen is showing. The graphs follow the game's own animations and clock. Sales cards added by mods, and Ultimate Tycoon's Desk and Game report, are copied across too.
- `Backups.java` makes, limits and restores the automatic save backups.
- `Keyboard.java` is the app's own keyboard, for touch and controllers. `shim.js` opens it when a text box is tapped or the game selects one, and makes the edits.
- `PlayTime.java` tells Steam the game is running, only while it is on screen. Playing in two places signs an account off, so it waits while the
  account is in a game elsewhere.
- Inside the game, Steam is a stand-in. Achievements go to the app, which stores them on Steam and tells the game only once Steam has them; until then the game sends them again whenever a save is loaded. Steam replaces up to 32 achievements with every write, so `Achievements.java` always starts from a fresh read, only adds, and reads back afterwards.
- `shim.js` also keeps long games smooth: it drops graph animations that have finished, which the game never does, and decodes the point sounds once. The points themselves are left alone.
- **Workshop sync must fail, never return an empty list.** The game deletes any Workshop mod missing from a successful reply.
- `file://` is stripped from mod scripts as they are served.
- **The game and mods are offline.** Only the app itself uses the internet. `GameActivity` blocks the WebView's network,
  and must keep doing so: mods are third-party code.
- A Java `null` from the bridge reaches JavaScript as `undefined`. Test with `== null`.

### Build
`./gradlew assembleRelease` with the Android SDK (platform 35) and JDK 17+.

Official builds are signed with a key that isn't in this repo (`app/sideload.keystore` and `keystore.properties`).
Builds signed with another key can't install over an official one, and uninstalling deletes saves, so back them up first.

To release: raise `versionCode` and `versionName`, rewrite `RELEASE_NOTES.md`, and push to `main`. GitHub Actions builds, signs and publishes it.

### Tests
- The app has been played on a Retroid Pocket Duo. Each release is also checked in the PC game's own code on a desktop browser, and on an Android 11 emulator with a second screen. Most of those checks need a copy of the game, so they aren't in this repo.
- `DeviceCheck` (androidTest) imports a real copy, then plays through the WebView. With `-e mode steam` it checks the parts of Steam that don't need an account.
- `StoreTest` (unit tests) is written but not yet run, because Robolectric's runtime couldn't be downloaded.
- Not yet confirmed: an achievement being unlocked by playing. **Test achievement unlocking** in Settings goes through the same steps without changing anything.

## License
GPL-3.0, for the code in this repo only. Game Dev Tycoon is a trademark of Greenheart Games, and mods belong to their authors.

The app includes JavaSteam and Bouncy Castle (MIT), OkHttp, Kotlin, ZXing and Apache Commons Lang (Apache 2.0), Protocol Buffers and
zstd-jni (BSD), and XZ for Java (0BSD).

The Android robot is reproduced or modified from work created and shared by Google and used according to terms described in the
Creative Commons 3.0 Attribution License.
