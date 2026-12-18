// SPDX-License-Identifier: GPL-3.0-or-later

package dev.roxxuv.aurora;

public class LogFilesTest {
    private static void check(String name) {
        int found = 0;
        for (String n : LogFiles.LOGS) if (n.equals(name)) found++;
        for (String n : LogFiles.STATE) if (n.equals(name)) found++;
        if (found != 1) throw new AssertionError(name + " appears " + found + " times");
    }

    public static void main(String[] args) {
        for (String name : new String[]{
                "ikernel.log", "aurora-boot.log", "perf.log", "gpu-host.log", "gpu-probe.log",
                "fwprep.log", "fwprep-job.log", "fwprep-registry.log", "fwprep-locale.log",
                "fwprep-camera.log", "backup-import.log", "data-setup.log",
                "ikernel.args", "ikernel.run", "gpu-host.args", "gpu-driver", "display-mode"}) {
            check(name);
        }
        String[] all = new String[LogFiles.LOGS.length + LogFiles.STATE.length];
        System.arraycopy(LogFiles.LOGS, 0, all, 0, LogFiles.LOGS.length);
        System.arraycopy(LogFiles.STATE, 0, all, LogFiles.LOGS.length, LogFiles.STATE.length);
        for (int i = 0; i < all.length; i++) {
            if (all[i].isEmpty() || all[i].contains("/")) throw new AssertionError(all[i]);
            for (int j = 0; j < i; j++) if (all[i].equals(all[j])) throw new AssertionError("duplicate " + all[i]);
        }
        System.out.println("LogFilesTest passed");
    }
}
