package com.github.akabilih.ncupload.web;

import com.github.akabilih.ncupload.config.AppConfig;
import com.github.akabilih.ncupload.config.SyncConfig;
import com.github.akabilih.ncupload.status.SyncStatus;
import com.github.akabilih.ncupload.sync.Review;

import java.io.File;
import java.io.IOException;
import java.util.List;
import java.util.Map;

/** What the phone web UI can see and do; implemented by the app (SyncEngine), faked in tests. */
public interface Api {
    SyncStatus status();

    /** The current settings (with sealed passwords and the key). */
    AppConfig config();

    /** Saves and applies new settings (the pending list is recomputed). */
    void saveConfig(AppConfig c) throws IOException;

    /**
     * Opens a connection with these settings and does one PROPFIND on the user's folder. Blocks (seconds). Returns
     * {@code {"ok":true,"tls":"TLSv1.3 ...","ms":1234,"status":207}} or {@code {"ok":false,"error":"..."}}.
     */
    Map<String, Object> testConnection(SyncConfig connection);

    /** Why an action was refused: a stable {@code code} for the UI to translate, and English text. */
    final class Refusal {
        public final String code;
        public final String message;

        public Refusal(String code, String message) {
            this.code = code;
            this.message = message;
        }
    }

    /**
     * Starts an upload of everything pending (turning Wi-Fi on if needed).
     *
     * @param force start even with a low battery (the user confirmed)
     * @return null if started, else why not: codes {@code busy}, {@code not_configured}, {@code nothing_to_do},
     * {@code battery_low} (retry with force), {@code battery_critical}, {@code clock_wrong}, {@code no_card}
     */
    Refusal startUpload(boolean force);

    void stopUpload();

    /** @return null if done, else why not ({@code not_running}) */
    Refusal pauseUpload(boolean pause);

    /**
     * Makes profile {@code id} the one in use: only its rules are planned and uploaded. Saved with the settings.
     *
     * @return null if done, else why not: {@code busy} (an upload is running), {@code unknown_profile}
     */
    Refusal setActiveProfile(String id);

    /** The pending photos of the active profile, grouped in shots, or null before the first scan. */
    Review review();

    /** The embedded preview (JPEG) of a shot of {@link #review()}, or null if it has none. */
    byte[] thumbnail(String shotId);

    /**
     * Vetoes ("never upload") or allows again every file of these shots. Saved at once; the pending list is
     * recomputed.
     *
     * @return null if done, else why not: {@code busy} (an upload is running)
     */
    Refusal setVeto(List<String> shotIds, boolean veto);

    List<String> log(int lines);

    /** A line for the camera's LOG.TXT (what the phone changed, why a request failed). Never holds a password. */
    void note(String line);

    /** One of the report files on the card (LOG.TXT, ...) or null if there is no such file. */
    File reportFile(String name);
}
