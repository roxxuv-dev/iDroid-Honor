// SPDX-License-Identifier: GPL-3.0-or-later

package dev.roxxuv.aurora;

/** Root files in files/ that the shared log archive carries (LogShare). */
final class LogFiles {
    /** Logs read as their last LOG_TAIL bytes. */
    static final String[] LOGS = {
            "ikernel.log", "aurora-boot.log", "perf.log", "gpu-host.log", "gpu-probe.log",
            "fwprep.log", "fwprep-job.log", "fwprep-registry.log", "fwprep-locale.log",
            "fwprep-camera.log", "backup-import.log", "data-setup.log",
    };

    /** Small argument and state files beside the guest root. */
    static final String[] STATE = {
            "ikernel.args", "ikernel.run", "gpu-host.args", "gpu-driver", "display-mode",
    };

    private LogFiles() {}
}
