// SPDX-License-Identifier: GPL-3.0-or-later

package dev.roxxuv.aurora;

import android.util.Log;
import java.io.File;
import java.io.FileWriter;
import java.io.IOException;

/** Small timestamped breadcrumbs written before and during each boot. */
final class BootTrace {
    private BootTrace() { }
    static synchronized void note(File home, String message) {
        String line = android.text.format.DateFormat.format("yyyy-MM-dd HH:mm:ss", System.currentTimeMillis())
                + "  " + message + "\n";
        try (FileWriter w = new FileWriter(new File(home, "aurora-boot.log"), true)) {
            w.write(line);
        } catch (IOException e) { Log.w("Aurora", "cannot write boot trace", e); }
        Log.i("AuroraBoot", message);
    }
}
