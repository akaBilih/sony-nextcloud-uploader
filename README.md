# Sony Nextcloud Uploader

A PlayMemories Camera App (PMCA) for the Sony RX100 V (DSC-RX100M5) that uploads photos to Nextcloud
by date-range rules. See [CLAUDE.md](CLAUDE.md) for the full brief and the stage plan.

**Current state: stage 0 (feasibility spike).** The app only reports facts about the camera and tests
TLS connections. It reads nothing from your photos and uploads nothing.

## Layout

| Module | What it is |
|---|---|
| `bc/`   | BouncyCastle (`*-jdk15to18`, crypto + PKIX + TLS) repackaged to `com.github.akabilih.ncupload.bc` so the camera's old built-in copy can't shadow it |
| `core/` | Plain Java, runs on a desktop JVM too: BouncyCastle TLS connection, certificate validation, a tiny HTTP/1.1 client, the TLS probe |
| `app/`  | The Android app for the camera |

No OpenMemories: Framework dependency yet: stage 0 calls the two Sony classes it needs by reflection,
and copies the button scan codes from the framework's stubs.

## Build

Needs JDK 17–21 (Gradle 8.14 does not run on JDK 25) and the Android SDK with platform 35 and build-tools 36.0.0.

```sh
./tools/make-keystore.sh          # once: creates the release key + keystore.properties (never commit them)
./gradlew :app:assembleRelease    # prints APK size, dex method count and whether a v1 signature is present
pmca-console install --apk app/build/outputs/apk/release/app-release.apk
```

Without `keystore.properties` the release APK is unsigned. Don't install a debug-signed build with
RELOADED: it pins the first certificate it sees, and later release builds would be refused.

Desktop-only checks (no Android SDK needed):

```sh
./gradlew -PnoAndroid :core:test                 # unit tests + live probe against valid-isrgrootx1.letsencrypt.org
NCUPLOAD_TEST_URL=https://your.nextcloud/remote.php/dav/ ./gradlew -PnoAndroid :core:test
```

## Stage 0 on the camera

See [docs/stage0.md](docs/stage0.md) for what the app does and the test checklist.

## License

GPL-3.0-or-later, see [LICENSE](LICENSE). The bundled BouncyCastle (relocated under `com.github.akabilih.ncupload.bc`) keeps its own MIT-style licence, which is compatible with the GPL.

The app icon is a simplified rendition of the Nextcloud logo, used only to show what the app connects to.
Nextcloud and its logo are trademarks of Nextcloud GmbH; this is an unofficial app, not affiliated with or
endorsed by Nextcloud. Check Nextcloud's trademark guidelines before publishing it (pmca-source / GitHub).

## Install with PMCA-RE RELOADED (app source)

This repository is a RELOADED app source: [pmca-source.yaml](pmca-source.yaml) at the root describes the app,
and [releases/releases.yaml](releases/releases.yaml) lists the published versions, newest first. The APKs are
stored in `releases/`. Nothing is published yet: the stage builds are for testing only.

The source only works from the public GitHub mirror (RELOADED reads sources from GitHub). The mirror must carry
the topic `pmca-source`. In RELOADED: *Settings → App and plugin sources → add* `owner/repository`, or
`pmca-console sources add owner/repository`. RELOADED remembers the signing certificate from the first download
and checks it against `cert_sha256`; every version must be signed with the same key.

To publish a version: copy the signed `app-release.apk` to `releases/nextcloud-sync-<version>.apk`, add an entry
at the top of `releases/releases.yaml`, commit, and let the mirror sync.
