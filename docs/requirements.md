# Requirements added during the project

Additions and changes to the brief in [CLAUDE.md](../CLAUDE.md), in the order they were agreed.
Until CLAUDE.md is updated, this file wins where the two disagree.

## 2026-12-06: version on the phone page (0.8.5)

- The phone page shows the camera app version at the bottom of every tab («Nextcloud Sync 0.8.5»), so an old
  app is told apart from an old page (the page files are already sent with `Cache-Control: no-store`).
- The account «Activada / Desactivada» button sits under the account name, so it shows on a 320 px phone.

## 2026-12-06: accounts switched off, no migrations (0.8.4)

- Biel: accounts can be **switched off** from the phone (Cuentas, «Activada / Desactivada» on each account) instead
  of being deleted. An account that is off is not offered on the camera (picker, header, pills), its rules do not run,
  and its password and rules are kept; switching it on again brings everything back. config.json:
  `"enabled": false` on the account (written only when off). If the active account is switched off, the camera
  moves to the first account that is on; with none on, Home says «No hay ninguna cuenta activada: actívala desde el
  móvil». The log says «Phone: account disabled: <name> [id]» / «account enabled: …».
- Biel: **no migration code**: nobody runs older versions. The settings are read only in the format this version
  writes; unknown keys are ignored and loading never rewrites the file. Removed: NCSYNC/SETUP.TXT (import and
  template), 0.2.0 files, the 0.6 profiles → accounts move, the plain-password re-save on load, the 0.8.2 card copy
  read-back (a leftover NCSYNC/CONFIG.JSN is deleted unread). The phone page is the only way to set the app up.
- After the 0.8.3 install Biel's label "Biel" (saved by 0.8.2 at 04:11:37, config.json 1054 bytes) showed as
  "alex" again. Nothing in the 0.8.2/0.8.3 load path drops the label (tests: label saved from the phone survives
  a reload; a current file loads unchanged). The startup log now says whether the encryption key (KEY.BIN) was kept:
  «encryption key NEW» means the app's internal data was wiped (for example uninstall before install).

## 2026-12-06: the APK fits the camera's /data, nothing of the settings on the card (0.8.3)

- Biel's 0.8.2 log: internal memory (/data) **891 KB in all, 1 KB free**; the APK (/data/app, 789 KB) fills it, the
  app's own folder held 47 KB (46 KB of previews). Every KB of APK counts.
- APK 790 KB -> 657 KB: the 113 root files became one ROOTS.BIN (tools/update-roots.ps1 packs it), BouncyCastle's
  PKIX message files are left out, and the BouncyCastle TLS fallback is cut to what it offers (`SlimTlsCrypto`:
  AES-GCM, ChaCha20-Poly1305, ECDHE x25519/P-256/P-384, SHA-1/2; no CBC, CCM, Camellia, ARIA, SEED, SM4, 3DES, DH,
  SRP, KEM). Certificate checks unchanged. Renaming BouncyCastle's classes saved nothing and was not kept.
- The settings never go to the card (0.8.2's NCSYNC/CONFIG.JSN is gone; one left by 0.8.2 is read back inside
  once there is room, then deleted). A save that fails twice keeps the old settings and the phone shows «Memoria
  interna llena: no se ha guardado» (error `internal_full`, HTTP 507).
- Preview cache on the card, NCSYNC/CACHE: 8.3 names ("1A2B3C4D.BIN"), each file holds its photo's key, so a name
  clash is a miss, never another photo's preview. The old cache in /data is deleted at start.
- Free space in /data is logged at start and before each save; below 50 KB the camera shows a warning.

## 2026-12-06: full internal memory, logs, phone page kept open (0.8.2)

- Biel saw "cannot save: write failed: ENOSPC" renaming an account from the phone: the camera's internal memory
  (/data, where config.json lives) was full. Settings are written to a temp file and moved into place, so a failed
  save leaves the old ones intact. If the save fails: the preview cache and leftover temp files are deleted and the
  save is tried again. (0.8.2 then fell back to a sealed copy on the card; removed in 0.8.3.)
- At start the log shows free space inside and on the card, the app's private folder by subfolder and its files of
  64 KB or more; below 2 MB free the preview cache is emptied. Preview cache capped at 300 (about 4 KB each).
- LOG.TXT moves to LOG1.TXT past 1 MB (two files, about 2 MB at most). The heartbeat prints the power dump only
  when something other than voltage, current or temperature changed.
- Phone page: Wi-Fi lock and wake lock held while it is open (before: only during uploads). Status polling still
  does not count as use; the page sends GET /api/ping every 10 s while someone touched it in the last minute, so it
  closes about 2 min after the last touch or camera key. Wi-Fi state changes are logged while it is open, and
  every close says why: «idle», «left the phone screen for HOME, key trash», «app closing», «leaving the app».
- At start, with the card working, logs and reports an early version kept inside (LOG.TXT, STAGE*.TXT, INDEX.JSN,
  SHOT*.PNG...) are deleted; the ten biggest files of the app folder are listed.

## 2026-12-06: two uploads at a time, plugged in by hand (0.8.1)

- After each file Nextcloud took ~5 s to answer the PUT and ~4-4.5 s for the MOVE (0.7.9 "times:" lines). Two
  workers, each with its own keep-alive TLS connection, share the queue (in the chosen order), the counters and
  the ledger; Stop cuts both. `device.parallel` = 1 | 2 (default 2), Opciones → «Subidas en paralelo».
- The camera does not report a USB supply anywhere the app can read (battery broadcast, USB state, kernel, Sony's
  status factors and remaining-time listener: Biel's test, 0.7.9). Opciones → «Enchufada» says it by hand: no
  dimming, no battery limits. Not saved: off at every start. Sony's power API is only probed once at start.

## 2026-12-06: TLS order reversed (0.8.0, Biel's decision)

- **Main path now:** the platform TLS stack (`NativeTlsConnection`, TLS 1.2 forced on) with our own TrustManager:
  same Mozilla roots, `CertificateValidator`, camera clock and hostname check. Measured on the camera (0.7.7 log):
  ARW files sent at 0.39 MB/s, against 0.26-0.29 MB/s with BouncyCastle, whose crypto runs in Dalvik.
- **Fallback:** BouncyCastle, only when the platform cannot negotiate (protocol or cipher failure). A rejected
  certificate never falls back. Network errors (timeout, refused, unknown host) never fall back either.
- `device.tlsMode`: `auto` (default, the order above; installs that had `auto` get it), `native` (platform only),
  `chacha` / `aesgcm` (BouncyCastle only, an explicit choice that is kept). Camera: Opciones → «Cifrado de subida».
- The section below is the stage-0 decision this replaces.

## 2026-12-04: TLS approach (after stage 0)

- **Main path:** the bundled, relocated BouncyCastle client, TLS 1.3/1.2: about 1-2.7 s per handshake on the camera
  (0.0.8, monotonic clock). See `SecureConnections` and `BcTlsConnection`.
- **Fallback:** the platform TLS stack (`SSLSocket`) with TLS 1.2 forced on and our own TrustManager (same roots,
  `CertificateValidator`, camera clock, hostname): 3-7 s. Used only when BouncyCastle cannot negotiate.
  A rejected certificate never falls back.
- An earlier version of this section had it the other way round, based on wall-clock timings that were wrong.
- **Roots:** Mozilla's root store (curl's `cacert.pem`, 113 TLS server roots, since 0.0.6), loaded lazily: only the
  root a chain needs is read. Refresh with `tools/update-roots.ps1`.
  Never the camera's own system store (from 2012, out of date).
- **Later, from config.json:** extra roots or a pinned server key per server (design only for now).

Measurements and the reasons are in [stage0.md](stage0.md).

## 2026-12-04: several servers and accounts (for stage 3, config)

- The config can hold **several Nextcloud servers** (usually one) and **several users per server**.
- An **account** is a server plus a user, with that user's app password.
- Each **rule** points to one account and a target folder on it:
  `{id, account, start_date, end_date (nullable), remote_folder, include: [jpg, arw, video]}`.
- Proposal, to confirm: the ledger records which account (and rule) each file was uploaded to, so the same
  photo can go to two accounts when two rules match it.
- Not implemented yet. More points may be added before stage 3.

## 2026-12-05: 8.3 names on the card (stage 1, found on the camera)

- On the RX100 V the card is mounted through Sony's FUSE layer (`FuFsys` on `/storage/sdcard0`), which only takes
  **8.3 names**: creating `NextcloudSync` or `test-long-name.txt` fails with ENOENT, `NCSYNC` and `TEST.TXT` work
  (0.1.2 and 0.1.3 on the camera). The app has write access (group `sdcard_rw`); it was only the name.
- So every folder and file the app writes on the card has an 8.3 name, in upper case: folder `NCSYNC`, with
  `LOG.TXT`, `STAGE1.TXT` (stage 1 report), `STAGE0.TXT` (TLS probe report) and `URLS.TXT` (probe URLs).
  The ledger and the cached config (later stages) follow the same rule (e.g. `LEDGER.JSN`, `CONFIG.JSN`).
- This replaces `NextcloudSync/...` in CLAUDE.md and in stage0.md (written before this was known).
- Remote paths on Nextcloud are not affected.
- Since 0.1.3 the app also probes at start which folder it can write to (`== Folder probe` on screen and in the
  report) and falls back to its internal storage if the card cannot be written.

## 2026-12-05: credentials through SETUP.TXT until stage 4 (removed in 0.8.4)

Until the stage 4 web UI with a PIN exists, the Nextcloud URL, user and app password reach the camera through `NCSYNC/SETUP.TXT`, which Biel writes on the PC. The app copies it to private storage (`config.json` in getFilesDir()) and deletes the card file. If the delete fails, it rewrites the file without the password. Use a dedicated, revocable app password.

## 2026-12-05: app passwords encrypted at rest (0.5.0)

- App passwords are stored as `v1:` + base64(12-byte random nonce || AES-256-GCM ciphertext and tag), with a
  256-bit random key in `getFilesDir()/KEY.BIN` (`SecretBox`). They are decrypted only in memory, when a
  connection is opened.
- Plain passwords from older versions, or from SETUP.TXT, are encrypted on the next load.
- The phone API never returns a password (`apppassSet: true|false`); `apppass` is write-only.
- A stored password is bound to its server URL and user. If either changes, the password is dropped, so the phone
  page cannot send it to another host (also for "Test connection").
- This protects copies of the settings file. It does **not** protect against someone with root on the camera,
  because the key sits next to it. The guide says so.

## 2026-12-05: energy (Biel's requirement, 0.5.0)

Implemented:

- **Wi-Fi** is on only during an upload, a connection test or while the phone page is open. The phone page closes
  after 2 minutes without requests or key presses; the server stops when leaving that screen. There is no network
  polling, and one keep-alive TLS connection per run.
- **TLS cipher**: option `device.tlsMode` = `auto` (default) | `chacha` | `aesgcm` | `native`. Since 0.8.0 `auto`
  is the platform's TLS 1.2 first, BouncyCastle as fallback (see "TLS order reversed" above).
- **Screen** (0.5.1): during an upload, after `device.dimAfterSeconds` (default 20 s) without a key press, the display
  output is switched off with Sony's DisplayManager (`device.panelOff`, default on since 0.5.1); if that call fails
  the backlight is dimmed to 5 % instead. The first key only wakes the screen. With the panel off the app does not
  redraw at all; while dimmed it redraws every 5 s instead of every 0.5 s.
- **Auto power-off** (0.5.1): the app used to hold the camera on (`APO/NO`) for as long as it was open. Now it sends
  `APO/NO` only while something needs it (reading the card, an upload, paused or not, or the phone page) and
  `APO/NORMAL` otherwise, so an idle app lets the camera power off on its own timer.- **Card index** `NCSYNC/INDEX.JSN`: the EXIF date is cached by path + size + mtime, so a second launch reads no
  EXIF for unchanged files.
- **CPU**: no busy loops; camera UI redraws at most every 500 ms; 64 KB I/O buffers; the phone page polls every 2 s
  only on the Status tab (10 s elsewhere, none while hidden).
- **Battery**: shown in the header; warning below 20 %, confirmation below 10 %, refusal below 5 %. Each run logs
  battery % and elapsed time at start and end, %/100 MB, and the raw level and voltage (more precise than %).

Researched from code (OpenMemories-Framework, PMCADemo, OpenMemories-Tweak, pmcaFilesystemServer, SynologyUploader,
STGUploader, TimeLapse); **not yet verified on the RX100 V**:

- Every uploader turns auto power-off off while transferring (`com.android.server.DAConnectionManagerService.apo`,
  `apo_info` = `APO/NO` | `APO/NORMAL`). None of them turns the screen off or uses a WifiLock.
- Only TimeLapse switches the display off during long work (`DisplayManager.switchDisplayOutputTo(DEVICE_ID_NONE)`,
  back to `DEVICE_ID_PANEL` on a key). That is the evidence for making `panelOff` the default.
- `DisplayManager.setSavingBatteryMode(SAVING_BATTERY_ON|OFF)`, `setOSDOutput`, `controlGraphicsOutputAll` exist
  but no app calls them; their effect is unknown. There is no brightness API.
- `com.sony.scalar.sysutil.didep.Power.setBatteryRemainTimeListener` reports the remaining battery time (a possible
  better measurement than %). `ScalarSystemManager.requestPowerOff(...)` exists, but its arguments are unknown: not
  used.
- No CPU or performance-mode API exists. The image sensor should only run while `CameraEx` is open, which this app
  never does; unverified.
- Whether `WindowManager` brightness dims the RX100 V panel is unknown (no app uses it); it is only the fallback now.
## 2026-12-05: profiles (0.6.0, Biel's request)

- **Profiles** say who is using the camera. Servers and accounts stay global; each **rule belongs to one profile**
  (`rule.profileId`), and only the **active profile's rules** are planned and uploaded.
- At least one profile always exists. Settings from 0.5 get one profile named after the first account's shown name,
  and all existing rules go into it.
- The active profile is a device option saved with the settings in private storage (`device.activeProfile`). A
  settings PUT from the phone never changes it; `POST /api/profile/active {id}` does (refused with `busy` during an
  upload). A deleted active profile falls back to the first one.
- The ledger key is unchanged (account + remote path): a photo uploaded under one profile is not uploaded again to
  the same account and folder under another; another folder or account is a new copy.
- Camera: the header shows the active profile; with more than one profile the app opens on a full-screen picker
  ("Who's uploading?", big tiles, focus on the last profile, plus a "Manage profiles" tile; trash leaves the app),
  as streaming apps do (Biel's request: it must look like a choice, not a decision); MENU > Options > Change profile.
- Phone page: profile pills on Estado and Reglas (only with more than one profile) switch the camera's profile;
  profiles are added, renamed, reordered and deleted (with their rules, after a confirmation) at the bottom of Reglas.

## 2026-12-05: "don't upload" (vetoes, 0.7.0, Biel's request)

- The user can **veto** pending photos so they are never uploaded. Vetoes are kept in the app's **private storage**
  (`vetoes.json`), not on the card: nothing on the card is changed (no Protect flag, no file edits). They apply to
  **every profile**.
- A veto is keyed by card path + size + modification time (the ledger's file identity): a renamed or rewritten file
  is not vetoed.
- **Shots**: a RAW and a JPEG with the same name in the same folder are one shot and are vetoed or allowed together.
- The planner keeps vetoed files apart (`UploadPlan.vetoed`); they are not pending, not uploaded, and stay
  reviewable so they can be allowed again. Status JSON: `pending.vetoed` (shots).
- Previews are the JPEG thumbnail each photo embeds (EXIF IFD1 for JPEG, IFD0/IFD1 for ARW, about 160x120), read
  without decoding the photo, cached in the app's cache dir (at most 600). Videos have none.
- Camera: Home ▼ opens **Review** (a grid of the active profile's pending shots, one day at a time, starting with
  the most recent day). ENTER vetoes/allows, MENU the whole day, trash back.
- Phone page: Estado → "Revisar fotos" (`GET /api/review`, `GET /api/thumb?id=`, `POST /api/veto {ids, veto}`;
  refused with `busy` during an upload).
