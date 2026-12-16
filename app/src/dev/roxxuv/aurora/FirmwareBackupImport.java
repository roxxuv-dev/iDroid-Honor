// SPDX-License-Identifier: GPL-3.0-or-later

package dev.roxxuv.aurora;

import android.content.Context;
import android.database.Cursor;
import android.net.Uri;
import android.provider.OpenableColumns;
import android.util.Log;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;

/**
 * Imports the prepared root from the user's existing idroid-backup.tar.gz. The source is
 * opened read-only through the document provider; extraction happens in root.new and is
 * published only after fwprep validates the iOS root. The official app's data is never opened.
 */
final class FirmwareBackupImport {
    private static final String TAG = "iDroid";
    static final long MIN_FREE_BYTES = 30_000_000_000L;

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
        status.done = 0;
        status.total = size(context, source);
        status.error = null;
        status.phase = Phase.RUNNING;
        try {
            if (source == null) throw new IOException("No backup file was selected");
            if (device != Device.PHONE) throw new IOException("This backup is for the iPhone device");
            if (root.exists()) throw new IOException("Aurora already has a root folder; it was left untouched");
            if (staging.exists()) throw new IOException("An unfinished root.new exists; clean it before importing");
            long free = Setup.freeStorage(context);
            if (free < MIN_FREE_BYTES)
                throw new IOException("At least 30 GB of free storage is needed to unpack this backup");
            if (!staging.mkdirs()) throw new IOException("Cannot create Aurora's staging folder");

            File log = new File(home, "backup-import.log");
            String executable = context.getApplicationInfo().nativeLibraryDir + "/libfwprep.so";
            ProcessBuilder builder = new ProcessBuilder(executable, "import-root", "-root", staging.getAbsolutePath())
                    .directory(home)
                    .redirectErrorStream(true)
                    .redirectOutput(log);
            process = builder.start();
            if (stopped) process.destroyForcibly();

            InputStream in = context.getContentResolver().openInputStream(source);
            if (in == null) throw new IOException("The selected backup could not be opened");
            input = in;
            try (InputStream archive = in; OutputStream pipe = process.getOutputStream()) {
                byte[] buffer = new byte[1 << 20];
                for (int n; (n = archive.read(buffer)) != -1; ) {
                    if (stopped) throw new IOException("Import cancelled");
                    pipe.write(buffer, 0, n);
                    status.done += n;
                }
                pipe.flush();
            } finally {
                input = null;
            }
            int exit = process.waitFor();
            if (stopped) {
                status.phase = Phase.IDLE;
                return false;
            }
            if (exit != 0) throw new IOException("This is not a compatible iDroid root backup (see backup-import.log)");
            if (!new File(staging, "sbin/launchd").exists())
                throw new IOException("The archive did not contain an iOS root");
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
            if (status.phase != Phase.DONE) FirmwareInstall.deleteTree(staging);
        }
    }
}
