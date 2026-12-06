# Sony PMCA Nextcloud Uploader — Claude Code brief

## Goal

An app for my **Sony RX100 V (DSC-RX100M5)** that uploads photos to Nextcloud. The camera runs custom apps through Sony's legacy PlayMemories Camera Apps (PMCA) Android subsystem.

- **Rules:** a rule has a date range and a target Nextcloud folder. Every photo or video whose capture date falls in the range gets uploaded, including photos taken later, as long as the range is still open.
- **Configuration from my phone:** I don't want to type URLs or passwords with the camera's D-pad.
- **Install method:** I install apps with **PMCA-RE RELOADED** (https://masterflai.github.io/pmca-re-reloaded/). OpenMemories: Tweak is already installed and working on the camera.

We work in **stages**. Finish one stage, show me the result, and wait for my OK before starting the next. Don't scaffold everything at once.

## Facts already verified (don't re-research these)

- **PMCA-RE RELOADED:**
  - It's a Rust desktop tool. App and firmware features only work on PlayMemories-era bodies (about 2012–2017), and that includes the RX100 III–V.
  - CLI install command: `pmca-console install --apk <file>`.
- **Publishing and signing:**
  - Apps are published through `pmca-source.yaml` in a public repo with the GitHub topic `pmca-source`. The format is the OpenMemories AppList format.
  - Fields: `package`, `name`, `author`, `desc`, `homepage`, `release: {type: github, user, repo}`, and optionally `cert_sha256`.
  - The *Latest* GitHub release must contain a `.apk` asset.
  - **Signing:** every APK must be signed with the **same key** using a **v1 (JAR) signature**. RELOADED pins the certificate on first download. An unsigned build, or one signed with a different key, is refused.
  - Old notes (in the pmcaFilesystemServer README) say signed APKs were rejected. That applied to the *old* Python Sony-PMCA-RE and doesn't apply here.
- **OpenMemories: Framework** (`ma1co/OpenMemories-Framework`, via JitPack):
  - It wraps Sony classes, with dummy implementations so the app can be tested on a normal Android emulator.
  - It's documented as incomplete.
  - Its `MediaManager` can query images on the card. Read the Javadoc and source for anything beyond that.
- **Reference apps, so we don't reinvent anything:**
  - `ma1co/PMCADemo`: connects to the configured Wi-Fi, starts a web server and displays its URL. It also has Wi-Fi Direct mode. **This is the main reference for Wi-Fi bring-up and the embedded web server.**
  - `schnatterer/pmcaFilesystemServer`: Wi-Fi plus an HTTP file server. It logs to `/storage/sdcard0/pmcaFilesystemServer/LOG.TXT` and documents the `adb tcpip 5555` / `adb connect` dev workflow.
  - `LubikR/SynologyUploader`: an existing *uploader*. It's the closest match to what we're building.
  - `Bostwickenator/STGUploader`: uploads to Google Photos.

## Unverified. Check these on the real camera in Stage 0

- **Android version and API level on the RX100 V.** I believe it's Android 2.3.x (API 10). Check with `adb shell getprop ro.build.version.sdk` and `getprop ro.build.version.release` (Tweak can enable adb).
- **TLS:**
  - Which TLS versions and cipher suites the camera's Java stack can negotiate.
  - Whether it trusts ISRG Root X1 (Let's Encrypt). I expect it doesn't.
  - Test against my Nextcloud and a few known hosts.
- **Background running:** whether an app can keep running, or get woken up, while Sony's normal shooting mode is active. I expect it can't, so "automatic" really means "open the app → it syncs everything pending".
- **Paths:** the DCIM path on the card, and whether ARW/MP4/XAVC files are reachable through the framework or only through the plain filesystem.
- **Method count:** the dex method limit (API 10 has no multidex) if we pull in big libraries.

## Architecture (the target; adjust after Stage 0)

1. **Sync flow on launch:**
   - Bring up Wi-Fi (reuse the PMCADemo or pmcaFilesystemServer code).
   - Fetch the remote config.
   - Scan DCIM, filter files against the rules, and skip files already in the ledger.
   - Upload, showing progress on screen.
   - Show a summary, then exit or wait.
2. **Upload: Nextcloud WebDAV**
   - Basic auth with a Nextcloud **app password**.
   - `MKCOL` for each missing path segment under `/remote.php/dav/files/<user>/…`.
   - `PUT` streamed, not buffered (ARW files are about 40 MB).
   - Verify each upload with `PROPFIND` (size), or check the response status.
   - Optionally use chunked upload v2 for large videos.
3. **Rules:** a list of `{id, start_date, end_date (nullable = open-ended), remote_folder, include: [jpg, arw, video]}`.
   - The capture date comes from EXIF `DateTimeOriginal` for JPG and ARW, using a small EXIF parser with no heavy dependency.
   - Fall back to the file's mtime for videos.
   - The camera clock may be off or set to local time, so store everything in camera local time and compare dates only.
4. **Ledger:** a local JSON file on the card listing uploaded files (path, size, mtime, rule id), so files aren't uploaded twice. Write it atomically.
5. **Config from the phone, in two layers:**
   - **Bootstrap:** the camera starts an embedded HTTP server (NanoHTTPD-style, as in PMCADemo) and shows its URL, ideally as a QR code too. I open the form on my phone (same Wi-Fi or phone hotspot) and set the Nextcloud URL, user, app password and Wi-Fi notes.
   - **Day to day:** the app reads `/CameraSync/config.json` from my Nextcloud on every launch, so I can edit the rules from the Nextcloud app on my phone. A cached copy is kept in case there's no network.
   - The bootstrap server must require a one-time PIN shown on the camera screen, because pmcaFilesystemServer's open server is an example of what *not* to do.
6. **TLS strategy — CONFIRMED by stage 0 (2026-12-04).** The camera runs Android 4.1.2 (API 16). Measured on the
   camera with a monotonic clock (0.0.8): BouncyCastle with TLS 1.3 takes about 1–2.7 s per handshake, the platform
   stack with TLS 1.2 forced on 3–7 s. **Main path: the bundled BouncyCastle client. Fallback: the platform
   `SSLSocket` with TLS 1.2 forced on and our own TrustManager (same roots, validator, camera clock, hostname), only
   when BouncyCastle cannot negotiate; a rejected certificate never falls back** (`SecureConnections`).
   **Roots:** Mozilla's root store (curl's `cacert.pem`), loaded lazily, refreshed with `tools/update-roots.ps1`.
   **Clock:** always `CameraClock` (Sony `TimeUtil`); the Android wall clock is wrong and jumps, so time durations
   with `System.nanoTime()`. Other agreed changes are in `docs/requirements.md`. The original plan follows:

   **Bundle a modern TLS library into the APK.** The camera's own TLS stack won't be used for Nextcloud. The app has to talk to my normal, unmodified Nextcloud over TLS 1.2+ from anywhere (home Wi-Fi or phone hotspot), with no special server-side setup.
   - **Preferred design:**
     - Use **BouncyCastle `bctls` through its low-level API** (`org.bouncycastle.tls.TlsClientProtocol` over a plain `java.net.Socket`), *not* installed as a JSSE provider. The JSSE provider route depends on `javax.net.ssl` APIs that Android 2.3 may lack.
     - On top of that, use a small hand-written HTTP/1.1 client: `PUT` (streamed with a fixed Content-Length), `MKCOL`, `PROPFIND`, `GET`, plus redirects and basic auth. We only need a few verbs.
   - **Relocate the BouncyCastle packages** (Gradle shadow/jarjar, e.g. `org.bouncycastle` → `cat.mwm.bc`). Android 2.3 ships an old, stripped `org.bouncycastle` on the boot classpath, and it takes priority over bundled classes with the same name. (That's the problem SpongyCastle used to solve. Don't use SpongyCastle itself, because it's outdated.)
   - **Method limit:** run ProGuard/R8 shrinking to stay under the 65k dex method limit, since multidex on API 10 is unreliable. Report the method count and APK size after shrinking.
   - **Certificate validation is mandatory:**
     - Use a bundled trust store with ISRG Root X1 and X2, plus whatever chain my Nextcloud actually serves.
     - Validate the chain, the validity dates and the hostname (SNI + SAN).
     - Add an optional "pin this server's key" mode.
     - Show an error and stop the sync rather than skipping validation.
   - **Clock:** certificate dates depend on the camera clock. If the clock looks wrong (for example, before the app's build date), show a clear error on screen. Don't fail with a vague message.
   - **Fallback:** if BouncyCastle can't be made to work on Dalvik/API 10, check Conscrypt (native `.so` for the camera's ABI) before falling back. Stop and tell me before switching approach.
   - Never send the app password over plain HTTP.

## Constraints

- Java only: no Kotlin and no AndroidX. Use language features compatible with API 10 / Dalvik. Confirm what Java level the toolchain can target.
- Keep dependencies minimal and log every new library and why it's needed. Watch APK size and method count.
- The UI is usable with the camera's D-pad and buttons only. Follow PMCADemo's key mapping; for example, the trash button is used as back.
- Write logs to a file on the SD card, e.g. `/storage/sdcard0/NextcloudSync/LOG.TXT`.
- Never write credentials to logs. Store them in app-private storage, not on the card.
- Never modify or delete photos on the card in v1. The app only reads them.
- The repo goes on my Gitea first and is mirrored to GitHub later, when I'm ready for a public `pmca-source`. License: MIT or GPL-3.0; ask me.

## Stages

0. **Feasibility spike.**
   - Read PMCADemo, pmcaFilesystemServer and SynologyUploader. Summarise how each handles Wi-Fi, files and HTTP.
   - Set up a build that produces a **v1-signed** APK installable with `pmca-console install --apk`.
   - Build a "hello" app that shows device info and the API level.
   - Add a TLS probe that connects to a list of URLs I give you, which will include my Nextcloud. The probe runs twice for each URL:
     - (a) with the camera's built-in TLS stack, for reference;
     - (b) with the relocated BouncyCastle `bctls` client, doing a full handshake, certificate validation and a `PROPFIND` request.
   - Show the negotiated TLS version and cipher on screen, plus the APK size and the method count.
   - Report what's actually true about the "Unverified" list.
1. Wi-Fi bring-up and the DCIM scan with EXIF dates, showing on screen what *would* be uploaded (dry run).
2. WebDAV upload to a hard-coded test folder through the bundled BouncyCastle TLS client, plus the ledger.
   - The upload must be streamed.
   - Report the throughput on a 40 MB ARW file. BouncyCastle in software on the camera's CPU may be slow, so measure it.
3. The rules engine, plus the remote `config.json`.
4. The bootstrap web UI with a PIN and a QR code.
5. Polish:
   - Progress UI and battery checks (refuse to start below ~20%).
   - Retry and resume.
   - `pmca-source.yaml` and the GitHub release workflow.

At each stage, include a short manual test checklist I can run on the camera.
