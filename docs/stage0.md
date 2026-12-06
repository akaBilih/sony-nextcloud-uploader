# Stage 0: feasibility spike

## What the app does

1. Shows device facts: Android version and API level, ABI, VM, Sony model / firmware / platform,
   camera clock and time zone, the platform's TLS protocols, and what is on the card
   (file counts per extension under `DCIM`, `PRIVATE`, `MP_ROOT`, `AVCHD`, `M4ROOT`; names only).
2. Turns on Wi-Fi and waits for the camera to join one of its saved networks.
3. For every URL in `NextcloudSync/probe-urls.txt` on the card (created with defaults on first run):
   - **[system]** handshake with the camera's own TLS stack, for reference only;
   - **[bc]** handshake with the bundled BouncyCastle client, full certificate validation against the
     bundled ISRG Root X1/X2, then an unauthenticated `PROPFIND` (a 401 from Nextcloud means it all works).
4. Writes everything to `NextcloudSync/stage0-report.txt` and `NextcloudSync/LOG.TXT`.

Buttons: **ENTER** runs the probe again, **UP/DOWN** scroll, **MENU** opens the camera's Wi-Fi settings,
**TRASH** exits.

## Checklist on the camera

1. Set the camera's date and time correctly (certificate checks depend on it).
2. Build and install (see README), then open *Nextcloud Sync* from the camera's application list.
3. If it stays on "Turning on Wi-Fi...", press MENU, join your Wi-Fi (or phone hotspot), go back.
4. Wait for "Done". Expected results with the default URLs:
   - `valid-isrgrootx1` and `valid-isrgrootx2`: **[bc] OK**, then a PROPFIND status (405/200/etc. is fine).
   - `expired-isrgrootx1`: **[bc] CERT REJECTED ... has expired**.
   - `www.google.com`: **[bc] CERT REJECTED: Not issued by a trusted root**.
   - Whatever **[system]** says is just for comparison.
5. Connect the card (or use adb) and edit `NextcloudSync/probe-urls.txt`: add your Nextcloud as
   `https://<host>/remote.php/dav/`. Press ENTER to probe again. Expect **[bc] OK** and **PROPFIND -> 401**.
6. Send back `NextcloudSync/stage0-report.txt`.

If installing with RELOADED (or its *Check camera*) fails with **Communication error 201: Error completed (SSL error)**:
install with `--cert reloaded-test-cert-geotrust-expired-root.pem` (RELOADED's test certificate). Found in 0.7.4: the
cause is not Wi-Fi but the camera clock being set, which makes the installer check that certificate's dates.

Optional, with adb (enable it in OpenMemories: Tweak):

```sh
adb shell getprop ro.build.version.release
adb shell getprop ro.build.version.sdk
adb logcat -d | grep -i -E 'ncupload|AndroidRuntime' | tail -50   # if the app crashes
```

## What the reference apps do (summary)

| | Wi-Fi | Files | HTTP |
|---|---|---|---|
| **ma1co/PMCADemo** | `WifiManager.setWifiEnabled(true)`, listens to `NETWORK_STATE_CHANGED`; the camera joins a saved network. Wi-Fi settings via intent `com.sony.scalar.app.wifisettings.WifiSettings`. Disables auto power-off with the `DAConnectionManagerService.apo` broadcast. | Framework `MediaManager` (Sony `AvindexStore`) | NanoHTTPD server; `WebView` for browsing |
| **schnatterer/pmcaFilesystemServer** | Same pattern as PMCADemo | Plain filesystem, the whole card | NanoHTTPD, **no authentication** (what we must not do) |
| **LubikR/SynologyUploader** | Assumes the camera is already connected | `MediaManager.queryImages()` + `ImageInfo.getFullImage()`: **JPEG only**, `getFullImage()` returns null for RAW | `HttpURLConnection`, multipart, chunked streaming. HTTPS with hostname check **disabled** |
| **Bostwickenator/STGUploader** | Same as PMCADemo | `MediaManager` | Google API client libraries (heavy) |

Consequences for us:

- RAW (ARW) and video are not reachable through the framework's `ImageInfo`, so stage 1 will most likely
  scan the filesystem directly (paths confirmed by this stage's storage listing).
- None of the existing apps validates TLS properly; ours does, with BouncyCastle.

## Verified so far (on a desktop JVM, before the camera)

- The relocated BouncyCastle client negotiates TLS 1.3, validates a real chain
  (`repo1.maven.org <- WE1 <- GTS Root R4`, ECDSA) and speaks HTTP over it.
- With only the Let's Encrypt roots, other chains are rejected ("Not issued by a trusted root").
- The app compiles against the Android 2.3.3 (API 10) API.

## Verified on the camera (RX100 V, 2026-12-04, app 0.0.3)

- **Android 4.1.2, API 16**, not 2.3 as assumed (`Build: sony / ScalarA / dslr-diadem`, build 93).
  minSdk 10 still works; raising it to 16 is possible but not done yet.
- APK 474 KB, one `classes.dex` with 4,312 methods after R8 (limit 65,536).
- **The relocated BouncyCastle client runs on the camera's Dalvik:** `valid-isrgrootx1` and
  `valid-isrgrootx2` give **[bc] OK**; `expired-isrgrootx1` is rejected as expired; `www.google.com` is
  rejected as not issued by a trusted root. Handshakes take **more than 10 s** each
  (software crypto on the camera's CPU): too slow to ignore, to be looked at before stage 2.
- **[system]** (the camera's own TLS) fails with `SSLHandshakeException` against the Let's Encrypt hosts;
  it accepts `www.google.com` with TLSv1 (~495 ms). Bundling BouncyCastle was the right call.
- **Clock:** the Android system time is not the time set in the camera menu. The real time comes from
  `com.sony.scalar.sysutil.TimeUtil` (see `CameraClock`).
- **Wi-Fi left on breaks installs over USB:** RELOADED fails with "Communication error 201: Error
  completed (SSL error)". Airplane mode + restart fixes it; since 0.0.3 the app restores the Wi-Fi state on exit.
- **Without a memory card** the app falls back to its built-in URL list and cannot write the report or the log.

- **[native12]** (0.0.4: platform `SSLSocket`, TLS 1.2 forced on, our TrustManager + `CertificateValidator`):
  `valid-isrgrootx1` OK in **428 ms**, against over 10 s for **[bc]**.
- My Nextcloud (`cloud.example.com`) was rejected by both: its chain ends at Sectigo's **USERTrust RSA
  Certification Authority**, not Let's Encrypt. 0.0.5 bundles USERTrust RSA and ECC next to ISRG X1/X2.
- RELOADED's "201 SSL error" came back once with airplane mode on; taking the **battery out** for 30 s fixed it.

- **Correction (0.0.8):** the timings above came from `System.currentTimeMillis()`, and the camera's Android wall
  clock jumps while the app runs (one run printed a 1,796,400,523,830 ms handshake). With a monotonic clock
  (0.0.8), total times per probe on the camera were:

  | URL | [native12] (TLS 1.2) | [bc] (TLS 1.3) |
  |---|---|---|
  | cloud.example.com | 5,374 ms | 1,012 ms |
  | valid-isrgrootx1 | 6,961 ms | 1,410 ms |
  | valid-isrgrootx2 | 3,147 ms | 2,747 ms |

  So BouncyCastle with TLS 1.3 is **faster**, not slower; the ">10 s" and "428 ms" figures were wrong.
  Expired and untrusted-root certificates were rejected by both.

### Decision (2026-12-04, revised with the 0.0.8 numbers)

The uploader uses the bundled BouncyCastle client (TLS 1.3/1.2) as the main path (`SecureConnections`) and
falls back to the platform TLS with TLS 1.2 forced on and the same validation only when BouncyCastle cannot
negotiate. A rejected certificate never falls back. (An earlier 'native first' decision rested on the wrong,
wall-clock timings.) The stage 0 screen keeps all three probes ([system], [native12], [bc]).

Still to confirm: a probe against my Nextcloud (needs a card or a built-in URL), the DCIM path and which
files are reachable, and whether the app can run in the background.
