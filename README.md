# Nextcloud Sync for Sony PlayMemories cameras

Nextcloud Sync is a camera app for the Sony RX100 V and other PlayMemories Camera Apps bodies. It uploads your photos
and videos from the memory card straight to your own Nextcloud, with no phone app, no computer and no cloud service in
between. You set it up once from your phone's browser and write rules such as "photos from 20 November onwards go to
/Photos/2026/Iceland". From then on you open the app on the camera and press ENTER, and everything pending is
uploaded over Wi-Fi with TLS, with the server certificate checked.

> Español: la guía de uso completa está en [docs/guia.md](docs/guia.md).

| Who's uploading? | Home | Uploading |
|---|---|---|
| ![Account picker](docs/img/camera-picker.png) | ![Home screen](docs/img/camera-home.png) | ![Upload screen](docs/img/camera-upload.png) |
| **Phone setup (QR + PIN)** | **Options** | |
| ![Phone setup](docs/img/camera-phone.png) | ![Options](docs/img/camera-options.png) | |

| Status | Accounts | Rules | Review |
|---|---|---|---|
| ![Status](docs/img/web-status.png) | ![Accounts](docs/img/web-accounts.png) | ![Rules](docs/img/web-rules.png) | ![Review](docs/img/web-review.png) |

*The screenshots use demo data only: made-up people, example.com servers and drawn placeholder photos. The camera
screens were re-drawn on a PC at the camera's 640×480 design size. The phone pages are the real web UI, served by a
desktop build of the camera's web server.*

## Features

- **Rules by date range, per account.** A rule sets a start date, an optional end date, which file types (JPG, ARW
  RAW, video) and a destination folder template such as `/Photos/{yyyy}/{yyyy-MM-dd}`. Leave the end date empty and
  the rule stays open, so photos you take later are included too. Each photo goes to the first rule that matches.
- **Several servers and accounts.** Each account is a person who uses the camera and has their own rules. Accounts
  can be switched off without deleting them.
- **Set up from your phone.** The camera starts a small web server and shows its address as a QR code together with
  a one-time PIN. The phone page handles servers, accounts, app passwords, rules, connection tests and photo review.
  Nothing is typed with the D-pad.
- **Account picker.** With more than one account, the app opens on a full-screen "Who's uploading?" picker.
- **Review before uploading.** Mark photos or whole days as "don't upload", from the camera or the phone. A RAW and
  its JPEG count as one shot. Nothing on the card is changed.
- **Upload order and speed.** Upload in card order or JPG first, then RAW. Two files are sent at a time, which hides
  Nextcloud's processing pause after each file.
- **Safe uploads.** Each file is uploaded under a temporary name and only renamed when it is complete, so an
  interrupted upload never leaves a half file under the real name. A ledger on the card remembers what was uploaded,
  so the next run continues where the last one stopped. A file already on the server with the same size counts as
  uploaded. A different file with the same name is never overwritten.
- **Wi-Fi only when needed.** Wi-Fi is turned on for an upload or for phone setup, and turned off again afterwards.
- **Battery guard.** A warning below 20 %, a confirmation below 10 %, and no upload below 5 %. The camera cannot tell
  when it is on a charger, so a manual "Plugged in" option turns off the battery limits and screen dimming. The
  screen dims after 20 s without a key press during long uploads.
- **Credentials stay on the camera.** App passwords are encrypted (AES-GCM) in the app's private storage and never
  written to the card or the log.
- **Strict TLS.** Certificates are checked against a bundled Mozilla root store (the camera's own trust store is far
  too old), along with the hostname and the validity dates, using the camera's own clock. An invalid certificate
  stops the upload. There is no "ignore" button.
- **Fast TLS with a fallback.** By default the camera's built-in TLS 1.2 is used, with the app's own certificate
  checks. A bundled BouncyCastle TLS 1.3 client takes over if the built-in stack cannot connect.
- **Camera controls.** Use the D-pad, ENTER, MENU and trash keys, plus the rear wheel. The screen size is adjustable
  (Options → Screen size).
- **Diagnostics.** `NCSYNC/LOG.TXT` on the card records what happened: storage, Wi-Fi signal, TLS version, per-file
  timings and errors. It never contains passwords. The phone page can download it, and it includes a Wi-Fi speed
  test.

## Compatibility

- **Tested on:** Sony RX100 V (DSC-RX100M5), firmware 2.00, which runs Android 4.1.2 (API 16) inside its PlayMemories
  subsystem.
- **Should work on:** other PlayMemories Camera Apps bodies from roughly 2012–2017 that run Android 4.x apps and that
  [PMCA-RE RELOADED](https://masterflai.github.io/pmca-re-reloaded/) supports. These are untested. Reports are
  welcome.
- **Needed:** a Nextcloud server reachable over **https://** from the network the camera uses, and a Nextcloud
  **app password** (Nextcloud → Personal settings → Security). Use an app password, not your login password, so you
  can revoke it at any time.

## Install

The app is installed with [PMCA-RE RELOADED](https://masterflai.github.io/pmca-re-reloaded/).

- **From RELOADED's app list:** this repository publishes a `pmca-source.yaml`, so the app shows up in RELOADED's app
  sources. Pick *Nextcloud Sync* and install it. RELOADED remembers the signing certificate from the first install
  and refuses any later APK signed with a different key.
- **From the command line**, with an APK from the releases:

  ```sh
  pmca-console install --apk nextcloud-sync-<version>.apk --cert reloaded-test-cert-geotrust-expired-root.pem
  ```

  `--cert` points to RELOADED's own test certificate, which comes with RELOADED and is not part of this repository.
  Without it, the install can fail with "Communication error 201 (SSL error)" once the camera's clock has been set,
  for example after the app has used Wi-Fi. The cause and the workaround are described in the upstream report
  [masterflai/pmca-re-reloaded#30](https://github.com/masterflai/pmca-re-reloaded/issues/30).

Install new versions on top of the old one. Don't uninstall first: uninstalling deletes the app's settings and
encryption key.

## First setup

1. Open **Nextcloud Sync** from the camera's application list.
2. Press **▶ (Phone)**. The camera turns on Wi-Fi and shows a QR code, an address and a 6-digit PIN. If the camera
   doesn't know your Wi-Fi yet, press MENU there to open the camera's Wi-Fi settings.
3. With your phone on the **same Wi-Fi**, scan the QR code and type the PIN.
4. In **Accounts**, add your server (`https://…`) and an account with its app password. Tap **Test connection**,
   then **Save**.
5. In **Rules**, add at least one rule.
6. Back on the camera, press trash to close the phone page and turn Wi-Fi off. Home now shows what is pending.
   Press **ENTER** to upload.

From then on: open the app and press ENTER.

## Performance

The camera's Wi-Fi radio is small and weak. Even when the camera reports a good signal, the router hears it poorly.

- **Directly to a home router:** about 0.2–0.4 MB/s.
- **Through a phone hotspot placed next to the camera:** about 1.3 MB/s, even if the phone itself uses the home
  Wi-Fi.

A 24 MB RAW file therefore takes 20 s to 2 min. The Wi-Fi speed test on the phone page shows what your link can do.

## Known limits

- **8.3 file names on the card.** The camera's card filesystem only takes short names, so the app's files in `NCSYNC/`
  look like `LEDGER.JSN` and `LOG.TXT`.
- **Tiny internal storage.** The camera has under 1 MB of app storage (/data) in total, and the APK takes most of it.
  This is why the APK is kept small and the preview cache lives on the card.
- **No charger detection.** The camera doesn't report when it is plugged in. Use Options → Plugged in.
- **The app must stay open.** PlayMemories apps can't run in the background or wake up on their own. "Automatic"
  means: open the app and it uploads everything pending.
- **Capture dates** come from the photo's EXIF date in camera local time (file date for videos). Only dates are
  compared, never times.

## Security notes

- **The phone page is plain HTTP.** The camera can't have a trusted certificate for its own local address, so the
  setup page travels unencrypted over your Wi-Fi. Set up passwords on a network you trust, such as your home Wi-Fi
  or your phone's hotspot.
- **PIN.** The page needs the 6-digit PIN shown on the camera, which changes every time. After 5 wrong PINs the page
  is locked for a minute. The page closes by itself after 2 minutes without use.
- **Uploads always use TLS** with full certificate validation. The app password is never sent over plain HTTP.
- **Nextcloud app password.** Use a dedicated one per camera and revoke it from Nextcloud if the camera is lost.
- **The card is never changed.** The app only reads photos. It writes only inside `NCSYNC/`.

## Build

Needs JDK 17–21 and the Android SDK (platform 35, build-tools 36.0.0).

```sh
./tools/make-keystore.sh          # once: creates the release key and keystore.properties (never commit them)
./gradlew :app:assembleRelease    # prints the APK size, dex method count and whether a v1 signature is present
./gradlew -PnoAndroid :core:test  # desktop-only unit tests, no Android SDK needed
```

| Module | What it is |
|---|---|
| `bc/`   | BouncyCastle (`*-jdk15to18`) repackaged under `com.github.akabilih.ncupload.bc`, so the camera's old built-in copy can't shadow it |
| `core/` | Plain Java that also runs on a desktop JVM: rules, ledger, TLS, certificate validation, HTTP/WebDAV client, the phone web server |
| `app/`  | The Android app for the camera |

Every release must be signed with the same key, using a v1 (JAR) signature, because RELOADED pins the certificate.
Without `keystore.properties` the release APK is unsigned.

## License

GPL-3.0-or-later, see [LICENSE](LICENSE). The bundled BouncyCastle keeps its own MIT-style licence, which is
compatible with the GPL.

## Credits

- [OpenMemories](https://github.com/ma1co) by ma1co, including the PMCA research, OpenMemories: Tweak and the
  original [Sony-PMCA-RE](https://github.com/ma1co/Sony-PMCA-RE) tools, which made apps on these cameras possible.
- [PMCA-RE RELOADED](https://masterflai.github.io/pmca-re-reloaded/), for installing and distributing apps today.
- [The Legion of the Bouncy Castle](https://www.bouncycastle.org/), for the TLS and crypto library.
- Mozilla's CA root store, via curl's `cacert.pem`.

## Trademarks

Nextcloud and the Nextcloud logo are trademarks of Nextcloud GmbH. Sony, PlayMemories and RX100 are trademarks of
Sony Group Corporation. This project is not affiliated with or endorsed by Nextcloud GmbH or Sony.
