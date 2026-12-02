// LD_PRELOAD shim for run.py: when the benchmark process exits, appends its own VmHWM (peak RSS, kB) from
// /proc/self/status to the file named by $VMHWM_OUT. Reading it in-process avoids counting the runner's
// memory, which ru_maxrss inherits across fork + exec.
#include <stdio.h>
#include <stdlib.h>
#include <string.h>

static const char VMHWM_KEY[] = "VmHWM:";

__attribute__((destructor)) static void vmhwm_report(void) {
    const char *out = getenv("VMHWM_OUT");
    if (!out) return;
    FILE *status = fopen("/proc/self/status", "r");
    if (!status) return;
    char line[256];
    while (fgets(line, sizeof line, status)) {
        if (strncmp(line, VMHWM_KEY, sizeof VMHWM_KEY - 1) == 0) {
            FILE *f = fopen(out, "a");
            if (f) { fputs(line + sizeof VMHWM_KEY - 1, f); fclose(f); }
            break;
        }
    }
    fclose(status);
}
