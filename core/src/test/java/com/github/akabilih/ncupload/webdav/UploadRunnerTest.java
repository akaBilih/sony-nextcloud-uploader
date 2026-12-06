package com.github.akabilih.ncupload.webdav;

import com.github.akabilih.ncupload.config.AppConfig;
import com.github.akabilih.ncupload.ledger.Ledger;
import com.github.akabilih.ncupload.net.HttpClient;
import com.github.akabilih.ncupload.sync.UploadPlan;
import com.github.akabilih.ncupload.sync.UploadRunner;

import org.junit.After;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.Socket;
import java.util.ArrayList;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/** Day filter, ledger skips, upload, "already there" and "never overwrite", against the fake Nextcloud. */
public class UploadRunnerTest {
    private static final String ACCOUNT = "biel@cloud.test";
    private static final String ROOT = "/remote.php/dav/files/biel/";

    @Rule
    public TemporaryFolder tmp = new TemporaryFolder();
    private WebDavClientTest.FakeDav server;

    @Before
    public void start() throws IOException {
        server = new WebDavClientTest.FakeDav();
    }

    @After
    public void stop() throws IOException {
        server.close();
    }

    /** One server and account; one rule for 2026-12-05 into CameraSync-test/{yyyy-MM-dd} (what 0.2.0 did). */
    static AppConfig config(String day) {
        AppConfig c = new AppConfig();
        c.servers.add(new AppConfig.Server("s1", "test", "https://cloud.test"));
        c.accounts.add(new AppConfig.Account("a1", "s1", "biel", "secret"));
        c.rules.add(new AppConfig.Rule("r1", "test", day, day, "a1", "/CameraSync-test/{yyyy-MM-dd}"));
        return c;
    }

    @Test
    public void pauseWaitsBeforeTheNextFileAndCancelEndsIt() throws Exception {
        Ledger ledger = Ledger.load(new File(tmp.getRoot(), "NCSYNC/LEDGER.JSN"));
        List<UploadPlan.Candidate> files = new ArrayList<UploadPlan.Candidate>();
        files.add(card("DCIM/100MSDCF/DSC00001.JPG", 100, "2026-12-05"));
        files.add(card("DCIM/100MSDCF/DSC00002.JPG", 100, "2026-12-05"));
        final List<String> events = new ArrayList<String>();
        final UploadRunner[] holder = new UploadRunner[1];
        final java.util.concurrent.CountDownLatch waiting = new java.util.concurrent.CountDownLatch(1);
        final UploadRunner r = new UploadRunner(client(), ledger, new UploadRunner.Listener() {
            public void fileDone(int index, UploadPlan.Upload u, UploadRunner.Outcome o) {
                synchronized (events) {
                    events.add("done" + index);
                }
                if (index == 0)
                    holder[0].pause(true);
            }

            public void paused(boolean w) {
                synchronized (events) {
                    events.add(w ? "paused" : "resumed");
                }
                if (w)
                    waiting.countDown();
            }
        });
        holder[0] = r;
        final UploadPlan p = UploadPlan.build(files, config("2026-12-05"), ledger);
        final UploadRunner.Summary[] out = new UploadRunner.Summary[1];
        Thread th = new Thread(new Runnable() {
            public void run() {
                out[0] = r.run(p.uploads, "t");
            }
        });
        th.start();
        assertTrue(waiting.await(10, java.util.concurrent.TimeUnit.SECONDS));
        assertTrue(r.isPaused());
        Thread.sleep(100);
        synchronized (events) {
            assertEquals("[done0, paused]", events.toString());
        }
        r.cancel();
        th.join(10000);
        assertEquals("cancelled", out[0].stoppedBecause);
        assertEquals(1, out[0].uploaded);
    }

    @Test
    public void planFiltersByDaySkipsEmptyUnknownAndLedger() throws IOException {
        Ledger ledger = Ledger.load(new File(tmp.getRoot(), "NCSYNC/LEDGER.JSN"));
        List<UploadPlan.Candidate> files = new ArrayList<UploadPlan.Candidate>();
        files.add(card("DCIM/100MSDCF/DSC00001.JPG", 100, "2026-12-05"));
        files.add(card("DCIM/100MSDCF/DSC00001.ARW", 300, "2026-12-05"));
        files.add(card("DCIM/100MSDCF/DSC00002.JPG", 100, "2026-12-04"));
        files.add(card("DCIM/100MSDCF/DSC00003.JPG", 0, "2026-12-05"));
        files.add(card("DCIM/100MSDCF/DSC00004.JPG", 100, null));
        files.add(card("DCIM/101MSDCF/DSC00001.JPG", 120, "2026-12-05")); // same name, other folder
        UploadPlan.Candidate done = card("DCIM/100MSDCF/DSC00005.JPG", 50, "2026-12-05");
        files.add(done);
        ledger.add(new Ledger.Entry(done.cardPath, done.size, done.mtimeMs, ACCOUNT, "CameraSync-test/2026-12-05/DSC00005.JPG", "t"));

        UploadPlan p = UploadPlan.build(files, config("2026-12-05"), ledger);
        assertEquals(3, p.uploads.size());
        assertEquals("CameraSync-test/2026-12-05/DSC00001.JPG", p.uploads.get(0).remote);
        assertEquals("CameraSync-test/2026-12-05/DSC00001.ARW", p.uploads.get(1).remote);
        assertEquals("CameraSync-test/2026-12-05/101MSDCF_DSC00001.JPG", p.uploads.get(2).remote);
        assertEquals(1, p.noRule);
        assertEquals(1, p.empty);
        assertEquals(1, p.unknownDate);
        assertEquals(1, p.alreadyUploaded);
        assertEquals(520, p.bytes);
        assertEquals(3, p.byRule.get("r1").files);
        assertEquals(1, p.byDay.size());

        // Every day: 7 files minus the empty one and the undated one; the ledgered one is still done
        assertEquals(4, UploadPlan.build(files, config(""), ledger).uploads.size());
        // Another account has uploaded nothing yet
        AppConfig other = config("");
        other.accounts.get(0).user = "other";
        assertEquals(5, UploadPlan.build(files, other, ledger).uploads.size());
    }

    @Test
    public void uploadsRecordsAndNeverOverwrites() throws Exception {
        File ledgerFile = new File(tmp.getRoot(), "NCSYNC/LEDGER.JSN");
        Ledger ledger = Ledger.load(ledgerFile);
        List<UploadPlan.Candidate> files = new ArrayList<UploadPlan.Candidate>();
        files.add(card("DCIM/100MSDCF/DSC00001.JPG", 100000, "2026-12-05"));
        files.add(card("DCIM/100MSDCF/DSC00002.JPG", 200, "2026-12-05"));
        files.add(card("DCIM/100MSDCF/DSC00003.JPG", 300, "2026-12-05"));
        // Already on the server: DSC00002 with the same size, DSC00003 with another size
        server.folders.add(ROOT + "CameraSync-test/");
        server.folders.add(ROOT + "CameraSync-test/2026-12-05/");
        server.files.put(ROOT + "CameraSync-test/2026-12-05/DSC00002.JPG", new byte[200]);
        server.files.put(ROOT + "CameraSync-test/2026-12-05/DSC00003.JPG", new byte[7]);

        final List<String> lines = new ArrayList<String>();
        final long[] lastProgress = new long[1];
        UploadRunner r = new UploadRunner(client(), ledger, new UploadRunner.Listener() {
            public void line(String s) {
                lines.add(s);
            }

            public void progress(int index, int count, UploadPlan.Upload u, long sent, long elapsedMs, long doneBytes, long totalBytes) {
                lastProgress[0] = sent;
            }
        });
        UploadPlan p = UploadPlan.build(files, config("2026-12-05"), ledger);
        UploadRunner.Summary s = r.run(p.uploads, "2026-12-05 18:00:00");

        assertNull(s.stoppedBecause);
        assertEquals(1, s.uploaded);
        assertEquals(1, s.alreadyOnServer);
        assertEquals(1, s.conflicts);
        assertEquals(100000, lastProgress[0]);
        assertEquals(100000, server.files.get(ROOT + "CameraSync-test/2026-12-05/DSC00001.JPG").length);
        assertEquals(7, server.files.get(ROOT + "CameraSync-test/2026-12-05/DSC00003.JPG").length); // untouched
        assertTrue(lines.toString(), lines.get(lines.size() - 1).contains("NOT overwritten"));

        // The ledger on the card has the two good ones; a second run uploads nothing
        Ledger again = Ledger.load(ledgerFile);
        assertEquals(2, again.size());
        UploadPlan p2 = UploadPlan.build(files, config("2026-12-05"), again);
        assertEquals(1, p2.uploads.size()); // only the conflict is left
        assertEquals(2, p2.alreadyUploaded);
    }

    @Test
    public void wrongPasswordStopsTheRun() throws Exception {
        Ledger ledger = Ledger.load(new File(tmp.getRoot(), "LEDGER.JSN"));
        List<UploadPlan.Candidate> files = new ArrayList<UploadPlan.Candidate>();
        files.add(card("DCIM/100MSDCF/DSC00001.JPG", 10, "2026-12-05"));
        files.add(card("DCIM/100MSDCF/DSC00002.JPG", 10, "2026-12-05"));
        UploadRunner r = new UploadRunner(client("wrong"), ledger, null);
        UploadRunner.Summary s = r.run(UploadPlan.build(files, config(""), ledger).uploads, "t");
        assertTrue(s.stoppedBecause, s.stoppedBecause.contains("401"));
        assertEquals(0, s.uploaded);
        assertEquals(0, ledger.size());
    }

    @Test
    public void cancelStopsBeforeTheNextFile() throws Exception {
        Ledger ledger = Ledger.load(new File(tmp.getRoot(), "LEDGER.JSN"));
        List<UploadPlan.Candidate> files = new ArrayList<UploadPlan.Candidate>();
        files.add(card("DCIM/100MSDCF/DSC00001.JPG", 10, "2026-12-05"));
        UploadRunner r = new UploadRunner(client(), ledger, null);
        r.cancel();
        UploadRunner.Summary s = r.run(UploadPlan.build(files, config(""), ledger).uploads, "t");
        assertEquals("cancelled", s.stoppedBecause);
        assertTrue(server.files.isEmpty());
    }

    /** Wi-Fi drops twice before the first file: the run waits, sends the same file again and nothing fails. */
    @Test
    public void aDroppedNetworkIsWaitedForAndTheFileSentAgain() throws IOException {
        Ledger ledger = Ledger.load(new File(tmp.getRoot(), "NCSYNC/LEDGER.JSN"));
        List<UploadPlan.Candidate> files = new ArrayList<UploadPlan.Candidate>();
        files.add(card("DCIM/100MSDCF/DSC00001.JPG", 100, "2026-12-05"));
        files.add(card("DCIM/100MSDCF/DSC00002.JPG", 100, "2026-12-05"));
        final WebDavClient dav = client();
        final int[] drops = {2};
        final int[] waits = {0};
        UploadRunner r = new UploadRunner(new UploadRunner.Clients() {
            public WebDavClient get(String accountId) throws IOException {
                if (drops[0]-- > 0)
                    throw new java.net.UnknownHostException("cloud.test");
                return dav;
            }
        }, ledger, null);
        r.setNetwork(new UploadRunner.Network() {
            public boolean awaitBack(long maxMs, UploadRunner runner) {
                waits[0]++;
                return true;
            }

            public boolean isDown() {
                return false;
            }
        });
        UploadRunner.Summary s = r.run(UploadPlan.build(files, config("2026-12-05"), ledger).uploads, "t");
        assertNull(s.stoppedBecause);
        assertEquals(2, s.uploaded);
        assertEquals(0, s.failed);
        assertEquals(2, waits[0]);
    }

    /** Wi-Fi does not come back: the run stops with "Wi-Fi lost", and no file is counted as failed. */
    @Test
    public void aNetworkThatDoesNotComeBackStopsTheRun() throws IOException {
        Ledger ledger = Ledger.load(new File(tmp.getRoot(), "NCSYNC/LEDGER.JSN"));
        List<UploadPlan.Candidate> files = new ArrayList<UploadPlan.Candidate>();
        files.add(card("DCIM/100MSDCF/DSC00001.JPG", 100, "2026-12-05"));
        UploadRunner r = new UploadRunner(new UploadRunner.Clients() {
            public WebDavClient get(String accountId) throws IOException {
                throw new java.net.UnknownHostException("cloud.test");
            }
        }, ledger, null);
        r.setNetwork(new UploadRunner.Network() {
            public boolean awaitBack(long maxMs, UploadRunner runner) {
                return false;
            }

            public boolean isDown() {
                return true;
            }
        });
        UploadRunner.Summary s = r.run(UploadPlan.build(files, config("2026-12-05"), ledger).uploads, "t");
        assertEquals("Wi-Fi lost: not back within 60 s", s.stoppedBecause);
        assertEquals(0, s.failed);
        assertTrue(UploadRunner.isNetworkError(new java.net.ConnectException("x")));
        assertTrue(!UploadRunner.isNetworkError(new IOException("disk")));
    }

    /** Any I/O error (here an EOF, as a TLS link cut mid-PUT may give) counts as the network's while Wi-Fi is down. */
    @Test
    public void anyErrorWhileTheNetworkIsDownIsWaitedFor() throws IOException {
        Ledger ledger = Ledger.load(new File(tmp.getRoot(), "NCSYNC/LEDGER.JSN"));
        List<UploadPlan.Candidate> files = new ArrayList<UploadPlan.Candidate>();
        files.add(card("DCIM/100MSDCF/DSC00001.JPG", 100, "2026-12-05"));
        final WebDavClient dav = client();
        final boolean[] down = {true};
        UploadRunner r = new UploadRunner(new UploadRunner.Clients() {
            public WebDavClient get(String accountId) throws IOException {
                if (down[0])
                    throw new java.io.EOFException("connection closed");
                return dav;
            }
        }, ledger, null);
        r.setNetwork(new UploadRunner.Network() {
            public boolean awaitBack(long maxMs, UploadRunner runner) {
                down[0] = false;
                return true;
            }

            public boolean isDown() {
                return down[0];
            }
        });
        UploadRunner.Summary s = r.run(UploadPlan.build(files, config("2026-12-05"), ledger).uploads, "t");
        assertNull(s.stoppedBecause);
        assertEquals(1, s.uploaded);
        assertEquals(0, s.failed);
    }

    /**
     * Uploads go to a hidden temporary name and are renamed: no temporary file is left. A file locked in Nextcloud
     * (423) goes to the end of the queue and is tried again after the others; locked every time, it is left for
     * the next upload, neither failed nor in the ledger.
     */
    @Test
    public void lockedFilesAreTriedAgainAfterTheOthersThenLeftForLater() throws IOException {
        Ledger ledger = Ledger.load(new File(tmp.getRoot(), "NCSYNC/LEDGER.JSN"));
        List<UploadPlan.Candidate> files = new ArrayList<UploadPlan.Candidate>();
        files.add(card("DCIM/100MSDCF/DSC00001.ARW", 300, "2026-12-05"));
        files.add(card("DCIM/100MSDCF/DSC00002.JPG", 100, "2026-12-05"));
        files.add(card("DCIM/100MSDCF/DSC00003.JPG", 100, "2026-12-05"));
        server.lockedMoves.put(ROOT + "CameraSync-test/2026-12-05/DSC00001.ARW", 1); // locked once
        server.lockedMoves.put(ROOT + "CameraSync-test/2026-12-05/DSC00003.JPG", 9); // locked every time
        final List<String> lines = new ArrayList<String>();
        UploadRunner r = new UploadRunner(client(), ledger, new UploadRunner.Listener() {
            public void line(String s) {
                lines.add(s);
            }
        });
        r.setLockWaitMs(10);
        UploadRunner.Summary s = r.run(UploadPlan.build(files, config("2026-12-05"), ledger).uploads, "t");
        assertNull(s.stoppedBecause);
        assertEquals(2, s.uploaded);
        assertEquals(0, s.failed);
        assertEquals(1, s.locked);
        assertTrue(lines.toString(), lines.get(lines.size() - 1).contains("DSC00003.JPG: still locked"));
        assertTrue(server.files.containsKey(ROOT + "CameraSync-test/2026-12-05/DSC00001.ARW"));
        assertTrue(!server.files.containsKey(ROOT + "CameraSync-test/2026-12-05/DSC00003.JPG"));
        assertEquals(2, ledger.size());
        for (String k : server.files.keySet())
            assertTrue(k, !k.contains(".upload-"));
    }

    private UploadPlan.Candidate card(String path, int size, String day) throws IOException {
        File f = new File(tmp.getRoot(), "card/" + path);
        f.getParentFile().mkdirs();
        FileOutputStream out = new FileOutputStream(f);
        byte[] data = new byte[size];
        for (int i = 0; i < size; i++)
            data[i] = (byte) (i * 7);
        out.write(data);
        out.close();
        return new UploadPlan.Candidate(f, path, size, 1796400000000L, day, path.endsWith(".ARW") ? "ARW" : "JPG");
    }

    private WebDavClient client() {
        return client("secret");
    }

    @Test
    public void jpgFirstSendsJpgThenArwThenVideoEachInDateOrder() throws Exception {
        List<UploadPlan.Candidate> files = new ArrayList<UploadPlan.Candidate>();
        files.add(card("DCIM/100MSDCF/DSC00001.ARW", 10, "2026-12-05"));
        files.add(card("DCIM/100MSDCF/DSC00001.JPG", 10, "2026-12-05"));
        UploadPlan.Candidate mp4 = card("DCIM/100MSDCF/C0001.JPG", 10, "2026-12-05");
        files.add(new UploadPlan.Candidate(mp4.file, "PRIVATE/M4ROOT/CLIP/C0001.MP4", 10, mp4.mtimeMs, "2026-12-05", "VIDEO"));
        files.add(card("DCIM/100MSDCF/DSC00002.ARW", 10, "2026-12-05"));
        files.add(card("DCIM/100MSDCF/DSC00002.JPG", 10, "2026-12-05"));
        UploadPlan p = UploadPlan.build(files, config("2026-12-05"), null);
        assertEquals("[DSC00001.ARW, DSC00001.JPG, C0001.MP4, DSC00002.ARW, DSC00002.JPG]",
                cardNames(UploadPlan.ordered(p.uploads, "date")));
        assertEquals("[DSC00001.JPG, DSC00002.JPG, DSC00001.ARW, DSC00002.ARW, C0001.MP4]",
                cardNames(UploadPlan.ordered(p.uploads, "jpgFirst")));
    }

    /** 0.8.0: a temporary upload left by a stopped run is deleted at the next run's first file in that folder. */
    @Test
    public void leftoversOfAnEarlierRunAreDeleted() throws Exception {
        String folder = ROOT + "CameraSync-test/2026-12-05/";
        server.folders.add(ROOT + "CameraSync-test/");
        server.folders.add(folder);
        server.files.put(folder + ".DSC00009.ARW.upload-1a2b3c", new byte[5]);
        server.files.put(folder + "DSC00008.JPG", new byte[5]);
        server.files.put(folder + ".hidden-but-not-ours", new byte[5]);
        Ledger ledger = Ledger.load(new File(tmp.getRoot(), "NCSYNC/LEDGER.JSN"));
        List<UploadPlan.Candidate> files = new ArrayList<UploadPlan.Candidate>();
        files.add(card("DCIM/100MSDCF/DSC00001.JPG", 100, "2026-12-05"));
        final List<String> lines = new ArrayList<String>();
        UploadRunner r = new UploadRunner(client(), ledger, new UploadRunner.Listener() {
            public void line(String s) {
                lines.add(s);
            }
        });
        UploadRunner.Summary s = r.run(UploadPlan.build(files, config("2026-12-05"), ledger).uploads, "t");
        assertEquals(1, s.uploaded);
        assertTrue(lines.toString(), lines.get(0).contains("Removed 1 unfinished upload(s)"));
        assertNull(server.files.get(folder + ".DSC00009.ARW.upload-1a2b3c"));
        assertEquals(5, server.files.get(folder + "DSC00008.JPG").length);
        assertEquals(5, server.files.get(folder + ".hidden-but-not-ours").length);
        assertEquals(100, server.files.get(folder + "DSC00001.JPG").length);
    }

    /** 0.8.1: two workers, each with its own connection, share the queue; every file once, all in the ledger. */
    @Test
    public void twoWorkersSendEveryFileOnce() throws Exception {
        File ledgerFile = new File(tmp.getRoot(), "NCSYNC/LEDGER.JSN");
        Ledger ledger = Ledger.load(ledgerFile);
        List<UploadPlan.Candidate> files = new ArrayList<UploadPlan.Candidate>();
        for (int i = 1; i <= 7; i++)
            files.add(card("DCIM/100MSDCF/DSC0000" + i + ".JPG", 50000 + i, "2026-12-05"));
        final java.util.Set<String> threads = java.util.Collections.synchronizedSet(new java.util.HashSet<String>());
        final java.util.concurrent.atomic.AtomicInteger inFlight = new java.util.concurrent.atomic.AtomicInteger();
        final java.util.concurrent.atomic.AtomicInteger most = new java.util.concurrent.atomic.AtomicInteger();
        final WebDavClient c1 = client(), c2 = client();
        List<UploadRunner.Clients> workers = new ArrayList<UploadRunner.Clients>();
        workers.add(new UploadRunner.Clients() {
            public WebDavClient get(String a) {
                return c1;
            }
        });
        workers.add(new UploadRunner.Clients() {
            public WebDavClient get(String a) {
                return c2;
            }
        });
        UploadRunner r = new UploadRunner(workers, ledger, new UploadRunner.Listener() {
            public void fileStarted(int index, int count, UploadPlan.Upload u) {
                threads.add(Thread.currentThread().getName());
                int n = inFlight.incrementAndGet();
                synchronized (most) {
                    most.set(Math.max(most.get(), n));
                }
                try {
                    Thread.sleep(30); // let the other worker start its file
                } catch (InterruptedException e) {
                    // ignore
                }
            }

            public void fileDone(int index, UploadPlan.Upload u, UploadRunner.Outcome o) {
                inFlight.decrementAndGet();
            }
        });
        UploadRunner.Summary s = r.run(UploadPlan.build(files, config("2026-12-05"), ledger).uploads, "t");
        assertNull(s.stoppedBecause);
        assertEquals(7, s.uploaded);
        assertEquals(2, threads.size());
        assertEquals(2, most.get());
        for (int i = 1; i <= 7; i++)
            assertEquals(50000 + i, server.files.get(ROOT + "CameraSync-test/2026-12-05/DSC0000" + i + ".JPG").length);
        assertEquals(7, Ledger.load(ledgerFile).size());
    }

    private static String cardNames(List<UploadPlan.Upload> us) {
        List<String> n = new ArrayList<String>();
        for (UploadPlan.Upload u : us)
            n.add(u.source.cardPath.substring(u.source.cardPath.lastIndexOf('/') + 1));
        return n.toString();
    }

    /** Stop (0.7.9): a PUT stuck in a socket write ends at once, not when the network moves again. */
    @Test
    public void cancelCutsAStuckUploadAtOnce() throws Exception {
        Ledger ledger = Ledger.load(new File(tmp.getRoot(), "NCSYNC/LEDGER.JSN"));
        List<UploadPlan.Candidate> files = new ArrayList<UploadPlan.Candidate>();
        files.add(card("DCIM/100MSDCF/DSC00001.ARW", 2000000, "2026-12-05"));
        final java.util.concurrent.CountDownLatch stuck = new java.util.concurrent.CountDownLatch(1);
        WebDavClient dav = new WebDavClient(new WebDavClient.Opener() {
            public HttpClient.Transport open() throws IOException {
                final Socket s = new Socket(InetAddress.getLoopbackAddress(), server.port());
                final java.util.concurrent.CountDownLatch closed = new java.util.concurrent.CountDownLatch(1);
                return new HttpClient.Transport() {
                    long written;

                    public InputStream getInputStream() throws IOException {
                        return s.getInputStream();
                    }

                    public OutputStream getOutputStream() throws IOException {
                        final OutputStream o = s.getOutputStream();
                        return new OutputStream() {
                            public void write(int b) throws IOException {
                                write(new byte[]{(byte) b}, 0, 1);
                            }

                            public void write(byte[] b, int off, int len) throws IOException {
                                written += len;
                                if (written > 300000) { // the network stops taking bytes
                                    stuck.countDown();
                                    try {
                                        closed.await(30, java.util.concurrent.TimeUnit.SECONDS);
                                    } catch (InterruptedException e) {
                                        // ignore
                                    }
                                    throw new java.net.SocketException("Socket closed");
                                }
                                o.write(b, off, len);
                            }
                        };
                    }

                    public void close() {
                        closed.countDown();
                        try {
                            s.close();
                        } catch (IOException e) {
                            // ignore
                        }
                    }
                };
            }
        }, "cloud.test", "", "biel", "secret");
        final UploadRunner r = new UploadRunner(dav, ledger, new UploadRunner.Listener() {
        });
        r.setNetwork(new UploadRunner.Network() { // would wait for Wi-Fi if the cut looked like a network error
            public boolean isDown() {
                return false;
            }

            public boolean awaitBack(long maxMs, UploadRunner runner) {
                return true;
            }
        });
        final UploadPlan p = UploadPlan.build(files, config("2026-12-05"), ledger);
        final UploadRunner.Summary[] out = new UploadRunner.Summary[1];
        Thread th = new Thread(new Runnable() {
            public void run() {
                out[0] = r.run(p.uploads, "t");
            }
        });
        th.start();
        assertTrue(stuck.await(10, java.util.concurrent.TimeUnit.SECONDS));
        long t0 = System.nanoTime();
        r.cancel();
        th.join(5000);
        long ms = (System.nanoTime() - t0) / 1000000L;
        assertTrue("stopped after " + ms + " ms", ms < 2000);
        assertEquals("cancelled", out[0].stoppedBecause);
        assertEquals(0, out[0].uploaded);
    }

    private WebDavClient client(String password) {
        return new WebDavClient(new WebDavClient.Opener() {
            public HttpClient.Transport open() throws IOException {
                final Socket s = new Socket(InetAddress.getLoopbackAddress(), server.port());
                s.setSoTimeout(5000);
                return new HttpClient.Transport() {
                    public InputStream getInputStream() throws IOException {
                        return s.getInputStream();
                    }

                    public OutputStream getOutputStream() throws IOException {
                        return s.getOutputStream();
                    }

                    public void close() {
                        try {
                            s.close();
                        } catch (IOException e) {
                            // ignore
                        }
                    }
                };
            }
        }, "cloud.test", "", "biel", password);
    }
}
