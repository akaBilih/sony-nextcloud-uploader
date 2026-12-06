# Stage 2: upload to Nextcloud over WebDAV (0.2.0-stage2)

## What the app does

1. **Settings.**
   - The app reads `NCSYNC/SETUP.TXT` on the card. The format is `key=value` lines, as Notepad writes them; `#` starts a comment.
   - Keys:
     - `url` (default `https://cloud.example.com`). It must be `https://`. A pasted `/remote.php/...` suffix is removed.
     - `user`.
     - `apppass`: a Nextcloud **app password**, never the account password.
     - `folder` (default `/CameraSync-test`).
     - `day` (default `2026-12-05`; empty means every day).
   - If the file has an `apppass`, the settings are saved to `config.json` in the app's private storage and `SETUP.TXT` is **deleted** from the card. If the delete fails, the file is rewritten without the password.
   - With no settings and no `SETUP.TXT`, the app writes a template `SETUP.TXT`.
   - Once settings are saved, a later `SETUP.TXT` may hold only the keys to change. Empty `url`, `user`, `apppass` or `folder` values keep the saved ones.
   - The password never appears on screen, in `LOG.TXT` or in the reports.
2. **Scan.** This is the same dry run as stage 1 (`NCSYNC/STAGE1.TXT`). Then the app loads `NCSYNC/LEDGER.JSN` and shows the plan:
   - the files of the chosen day that are not empty, have a date and are not already in the ledger for this `user@host`;
   - their target, `<folder>/<yyyy-MM-dd>/<file name>`.
   - If two card folders hold the same name on one day, the second file becomes `101MSDCF_DSC00001.JPG`.
3. **ENTER: upload.**
   - The app turns Wi-Fi on, waits up to 60 s for a connection, then connects with BouncyCastle TLS (platform TLS 1.2 only as a fallback, same certificate checks).
   - For each file:
     1. `MKCOL` the missing folders.
     2. `PROPFIND` to see whether the file is already there:
        - **Same size:** the file is recorded in the ledger and nothing is sent.
        - **Different size:** the file is reported and **not overwritten**.
     3. Otherwise a streamed `PUT` with a fixed Content-Length and `X-OC-Mtime`, followed by a `PROPFIND` size check.
     4. A ledger save after every file: `LEDGER.TMP` → `LEDGER.BAK` → `LEDGER.JSN`, all 8.3 names.
   - The status line shows per-file and total progress and MB/s.
   - Each file's line in the log shows the send time and MB/s. It also shows the time including the server's reply and the size check.
   - **Stops the run:**
     - 401 (wrong user or app password);
     - 507 (quota full);
     - a rejected certificate;
     - a ledger that can't be saved;
     - TRASH;
     - three failures in a row.
   - Any other error skips the file, and the next ENTER retries it.
   - Report: `NCSYNC/STAGE2.TXT`.
4. **Clock.** If the camera clock is before the build date, the app refuses to connect and says why.
5. **Exit (TRASH).** If the app turned Wi-Fi on, it switches it off and closes. (Until 0.7.3 it warned to pull the battery before a USB install; error 201 is fixed by installing with `--cert reloaded-test-cert-geotrust-expired-root.pem` instead.)

The TLS probe of stages 0 and 1 no longer has a key: ENTER now uploads. `TlsProbe` is still in `core` and in `LiveProbeTest`.

`CardProbe` now also checks `fsync` and rename on the card, because the ledger needs them. The first lines of the screen and of `LOG.TXT` show the result.

## Manual test checklist

- [ ] First start without `SETUP.TXT`: `NCSYNC/SETUP.TXT` appears on the card and the status says what is missing.
- [ ] The folder probe shows `fsync: OK` and `rename: OK` for NCSYNC.
- [ ] Fill in `user` and `apppass` on the PC and reopen the app.
  - [ ] Check "Deleted .../SETUP.TXT".
  - [ ] Check that the settings line shows "app password set" and not the password.
- [ ] The plan for 2026-12-05 lists the same count as the 2026-12-05 line of `STAGE1.TXT`. The synthetic make-test-card files are dated 2025-10 to 2026-12-02, so they are not included.
- [ ] ENTER: Wi-Fi turns on and the upload starts. The progress and MB/s update.
- [ ] In Nextcloud, `/CameraSync-test/2026-12-05/` has every file with the right size and date.
- [ ] Reopen the app: "already uploaded: 20" and "Nothing to upload".
- [ ] TRASH during an upload stops it. Reopen and press ENTER: it continues where it stopped.
- [ ] TRASH after using Wi-Fi shows the battery warning for 3 s.
- [ ] Search `LOG.TXT` and `STAGE2.TXT` for the app password: it must not appear.
