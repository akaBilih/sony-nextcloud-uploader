# Stage 1: Wi-Fi and the DCIM dry run

## What the app does (0.1.0-stage1)

1. Shows the device facts (as in stage 0) and which folder it writes to (`== Folder probe`: `NCSYNC` on the card,
   else internal storage). Since 0.1.4 it does **not** turn Wi-Fi on by itself (Wi-Fi left on after the app broke
   the next install with error 201); ENTER or MENU turns it on. The Wi-Fi status shows at the top. No TLS probe runs
   by itself any more; **ENTER** runs the stage 0 probe (URLs in `NCSYNC/URLS.TXT`).
2. Scans the memory card, **read-only** (lists folders and reads file headers; never writes, renames or deletes):
   `DCIM`, `PRIVATE/M4ROOT/CLIP` (XAVC S), `PRIVATE/AVCHD/BDMV/STREAM` (AVCHD) and `MP_ROOT`.
3. Works out each file's capture date in the camera's local time:
   - **JPG and ARW:** EXIF `DateTimeOriginal`, else EXIF `DateTime` (own small parser, `ExifDate`, no library);
   - **videos (MP4, MTS, M2TS):** the file's modification time, shown in the camera's time zone (`CameraClock`).
4. Shows what **would** be uploaded, grouped by day: JPG / ARW / video counts and size. Nothing is uploaded.
5. Writes `NCSYNC/STAGE1.TXT`: the screen, plus one line per file
   (capture time, kind, size, where the date came from, path).
6. Without a memory card it says so and does not scan.

Buttons: **ENTER** TLS probe, **UP/DOWN** scroll, **MENU** Wi-Fi settings, **TRASH** exit (if the app turned Wi-Fi on, it switches it off and waits until it is off; logged in `LOG.TXT`).

## Checklist on the camera

1. Insert a memory card with a few photos: some JPG, some RAW (ARW) or RAW+JPG, and one short video if you can.
   Ideally from two or three different days.
2. Install 0.1.0-stage1 with RELOADED. If there is any "Dangerous" warning, cancel and send a screenshot.
   If you get "201 SSL error", install with `--cert reloaded-test-cert-geotrust-expired-root.pem` (see README).
3. Open *Nextcloud Sync*. Check:
   - `Card: /storage/sdcard0 (mounted)` (or similar), and the `Folders:` line;
   - `Found N files: … JPG, … ARW, … video`. Does N match what the camera's playback shows?
   - `Dates from: {exif=…, mtime=…}`: photos should all be `exif`, videos `mtime`;
   - `== Would upload, by day`: are the days and counts right? Is a video's day right (time zone)?
   - the scan time (`scan … ms`).
4. Press ENTER: Wi-Fi turns on, and the TLS probe runs once it is connected.
5. Exit with TRASH, then install something with RELOADED or run *Check camera*: it must not fail with 201
   (Wi-Fi was turned off).
6. Send back `NCSYNC/STAGE1.TXT` (and `LOG.TXT` if anything went wrong).

## Still open after this stage

- Whether the app can run, or be woken up, in the background while shooting (expected: no).
- Whether the framework's `MediaManager` sees the same files (not needed: the file system is enough).
