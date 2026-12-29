package android.os;

public class Process {
    public static final int THREAD_PRIORITY_DEFAULT = 0;

    public static void setThreadPriority(int value) {}

    public static int myPid() {
        return 1;
    }

    public static int myUid() {
        return 10;
    }

    public static void killProcess(int pid) {
        android.app.Activity.done.add("закрыт " + pid);
    }
}
