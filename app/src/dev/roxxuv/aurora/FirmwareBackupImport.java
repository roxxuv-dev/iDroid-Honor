// SPDX-License-Identifier: GPL-3.0-or-later

package dev.roxxuv.aurora;

import android.content.Context;
import android.database.Cursor;
import android.net.Uri;
import android.provider.OpenableColumns;
import android.util.Log;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.RandomAccessFile;
import java.nio.charset.StandardCharsets;

/**
 * Imports the prepared root from the user's existing idroid-backup.tar.gz. The source is
 * opened read-only through the document provider; extraction happens in root.new and is
 * published only after fwprep validates the iOS root. The official app's data is never opened.
 */
final class FirmwareBackupImport {
    private static final String TAG = "Aurora";
    // Space for the compressed input archive as well as the expanded iOS root.
    static final long MIN_FREE_BYTES = 45_000_000_000L;

    enum Phase { IDLE, RUNNING, DONE, FAILED }

    static final class Status {
        volatile Phase phase = Phase.IDLE;
        volatile long done;
        volatile long total = -1;
        volatile String error;
    }

    static final Status status = new Status();

    private final Context context;
    private final Uri source;
    private volatile Process process;
    private volatile InputStream input;
    private volatile boolean stopped;

    FirmwareBackupImport(Context c, Uri source) {
        context = c.getApplicationContext();
        this.source = source;
    }

    static long size(Context c, Uri uri) {
        try (Cursor cursor = c.getContentResolver().query(uri,
                new String[] {OpenableColumns.SIZE}, null, null, null)) {
            if (cursor != null && cursor.moveToFirst() && !cursor.isNull(0))
                return cursor.getLong(0);
        } catch (RuntimeException e) {
            Log.w(TAG, "cannot read backup size", e);
        }
        return -1;
    }

    void stop() {
        stopped = true;
        InputStream in = input;
        if (in != null) {
            try { in.close(); } catch (IOException ignored) { }
        }
        Process p = process;
        if (p != null) p.destroyForcibly();
    }

    boolean run() {
        Device device = Device.current(context);
        File home = Kernel.home(context);
        File staging = FirmwareStaging.dir(home);
        File root = new File(home, "root");
        File archiveFile = new File(home, "backup-import.input.tar.gz");
        File log = new File(home, "backup-import.log");
        status.done = 0;
        status.total = size(context, source);
        status.error = null;
        status.phase = Phase.RUNNING;
        try {
            if (source == null) throw new IOException("No backup file was selected");
            if (device != Device.PHONE) throw new IOException("This backup is for the iPhone device");
            if (root.exists()) throw new IOException("Aurora already has a root folder; it was left untouched");
            if (staging.exists()) throw new IOException("An unfinished root.new exists; clean it before importing");
            if (archiveFile.exists()) throw new IOException("A previous temporary import archive exists; it was left untouched");
            long free = Setup.freeStorage(context);
            if (free < MIN_FREE_BYTES)
                throw new IOException("At least 45 GB of free storage is needed to safely import this backup");
            if (!staging.mkdirs()) throw new IOException("Cannot create Aurora's staging folder");

            // Stage the SAF stream as a regular file first. Feeding a large archive through
            // Process.getOutputStream() can throw EPIPE when the native reader exits early,
            // hiding its real parser/restore error behind a broken-pipe exception.
            InputStream in = context.getContentResolver().openInputStream(source);
            if (in == null) throw new IOException("The selected backup could not be opened");
            input = in;
            try (InputStream archive = new BufferedInputStream(in);
                 BufferedOutputStream out = new BufferedOutputStream(new FileOutputStream(archiveFile))) {
                byte[] buffer = new byte[1 << 20];
                for (int n; (n = archive.read(buffer)) != -1; ) {
                    if (stopped) throw new IOException("Import cancelled");
                    out.write(buffer, 0, n);
                    status.done += n;
                }
                out.flush();
            } finally {
                input = null;
            }
            if (stopped) {
                status.phase = Phase.IDLE;
                return false;
            }
            if (status.total > 0 && archiveFile.length() != status.total)
                throw new IOException("The backup copy is incomplete; the original file was not changed");

            String executable = context.getApplicationInfo().nativeLibraryDir + "/libfwprep.so";
            ProcessBuilder builder = new ProcessBuilder(executable, "import-root", "-root", staging.getAbsolutePath())
                    .directory(home)
                    .redirectInput(archiveFile)
                    .redirectErrorStream(true)
                    .redirectOutput(log);
            process = builder.start();
            int exit = process.waitFor();
            if (stopped) {
                status.phase = Phase.IDLE;
                return false;
            }
            if (exit != 0) {
                String detail = readLogTail(log);
                throw new IOException(detail.isEmpty()
                        ? "Backup extraction failed (exit " + exit + "; see backup-import.log)"
                        : "Backup extraction failed: " + detail);
            }
            if (!new File(staging, "sbin/launchd").exists())
                throw new IOException("The archive did not contain an iOS root");

            // Restore-time data is not part of the backup. Prepare it before publishing the
            // root, so a failed setup can never appear as a ready firmware installation.
            String ikernel = context.getApplicationInfo().nativeLibraryDir + "/libikernel.so";
            if (!new File(ikernel).isFile())
                throw new IOException("Aurora's iOS kernel executable is missing");
            File dataLog = new File(home, "data-setup.log");
            Log.i(TAG, "preparing the iOS data volume and APFS disk");
            ProcessBuilder dataBuilder = new ProcessBuilder(executable, "data", "-root",
                    staging.getAbsolutePath(), "-ikernel", ikernel)
                    .directory(home)
                    .redirectErrorStream(true)
                    .redirectOutput(dataLog);
            process = dataBuilder.start();
            int dataExit = process.waitFor();
            if (stopped) {
                status.phase = Phase.IDLE;
                return false;
            }
            if (dataExit != 0) {
                String detail = readLogTail(dataLog);
                throw new IOException(detail.isEmpty()
                        ? "iOS data setup failed (exit " + dataExit + "; see data-setup.log)"
                        : "iOS data setup failed: " + detail);
            }
            if (!hasValidDataDisk(new File(home, "disks/disk0s1")))
                throw new IOException("iOS data setup finished without a valid 128 GB APFS disk (see data-setup.log)");
            if (root.exists()) throw new IOException("Aurora's root appeared during import; it was left untouched");
            if (!staging.renameTo(root)) throw new IOException("Could not publish Aurora's imported root");
            status.phase = Phase.DONE;
            status.done = status.total > 0 ? status.total : status.done;
            Log.i(TAG, "existing iDroid root imported into Aurora");
            return true;
        } catch (IOException | InterruptedException | RuntimeException e) {
            if (e instanceof InterruptedException) Thread.currentThread().interrupt();
            Log.e(TAG, "firmware backup import failed", e);
            status.error = stopped ? null : String.valueOf(e.getMessage());
            status.phase = stopped ? Phase.IDLE : Phase.FAILED;
            return false;
        } finally {
            Process p = process;
            if (p != null && p.isAlive()) {
                p.destroyForcibly();
                try { p.waitFor(); } catch (InterruptedException e) { Thread.currentThread().interrupt(); }
            }
            process = null;
            input = null;
            if (archiveFile.exists() && !archiveFile.delete())
                Log.w(TAG, "could not remove temporary backup archive");
            if (status.phase != Phase.DONE) FirmwareInstall.deleteTree(staging);
        }
    }

    private static boolean hasValidDataDisk(File image) {
        if (!image.isFile() || image.length() != (128L << 30)) return false;
        try (RandomAccessFile disk = new RandomAccessFile(image, "r")) {
            byte[] magic = new byte[4];
            disk.seek(32);
            disk.readFully(magic);
            return magic[0] == 'N' && magic[1] == 'X' && magic[2] == 'S' && magic[3] == 'B';
        } catch (IOException e) {
            return false;
        }
    }

    private static String readLogTail(File log) {
        if (!log.isFile()) return "";
        try (RandomAccessFile file = new RandomAccessFile(log, "r")) {
            long length = file.length();
            int count = (int) Math.min(length, 16 * 1024);
            byte[] bytes = new byte[count];
            file.seek(length - count);
            file.readFully(bytes);
            return new String(bytes, StandardCharsets.UTF_8).trim();
        } catch (IOException e) {
            Log.w(TAG, "could not read backup importer log", e);
            return "";
        }
    }
}
