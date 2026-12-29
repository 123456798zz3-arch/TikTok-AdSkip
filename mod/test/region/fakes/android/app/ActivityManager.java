package android.app;

import java.util.Arrays;
import java.util.List;

public class ActivityManager {
    public static class RunningAppProcessInfo {
        public int pid, uid;

        RunningAppProcessInfo(int pid, int uid) {
            this.pid = pid;
            this.uid = uid;
        }
    }

    public List<RunningAppProcessInfo> getRunningAppProcesses() {
        return Arrays.asList(new RunningAppProcessInfo(1, 10), new RunningAppProcessInfo(2, 10), new RunningAppProcessInfo(3, 99), new RunningAppProcessInfo(4, 10));
    }
}
