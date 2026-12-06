# Changelog

## 1.0.0 — 2026-12-06

First public version. Tested on a Sony RX100 V (DSC-RX100M5, firmware 2.00).

- **Rules:** every photo or video whose capture date falls in a rule's date range goes to that rule's Nextcloud
  folder (`{yyyy}`, `{yyyy-MM-dd}`… in the path). Open-ended ranges keep catching new photos. Each account (person)
  has its own rules; accounts can be switched off without deleting them.
- **Setup from the phone:** the camera shows a QR code and a PIN; the phone page (same Wi-Fi) sets servers,
  accounts (Nextcloud app passwords) and rules, and can review and exclude shots before uploading.
- **Upload:** streamed WebDAV PUT under a temporary hidden name, then renamed (nothing half-uploaded ever has the
  final name); never overwrites a different file on the server; a ledger on the card avoids uploading twice.
  Two files at a time by default. Survives Wi-Fi drops (waits up to 60 s and sends the file again). Stop is
  immediate and stays in the app.
- **TLS:** the camera's own TLS 1.2 with the app's own certificate checks (Mozilla roots, camera clock, hostname);
  bundled BouncyCastle (TLS 1.3/1.2) as fallback. A rejected certificate always stops the upload.
- **Options on the camera:** upload order (by date, or JPG first then RAW), uploads at a time, encryption,
  screen size, screen off while uploading, "plugged in", Wi-Fi speed test, log.
- **Small footprint:** a 655 KB APK, because the camera has less than 1 MB of app storage; settings and app
  passwords (encrypted) stay in internal memory, the preview cache goes on the card.
- **The camera's photos are only read**, never changed or deleted.

Known limits:

- Speed depends on the camera's small Wi-Fi antenna: about 0.2–0.4 MB/s straight to a home router, about 1.3 MB/s
  with a phone hotspot next to the camera.
- The camera does not tell apps when it is on a USB supply: set Options → "Plugged in" by hand.
- The app only runs while it is open (PMCA apps cannot run in the background).
