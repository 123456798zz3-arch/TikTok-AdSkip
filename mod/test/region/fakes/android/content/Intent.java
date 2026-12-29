package android.content;

public class Intent {
    public boolean fresh;

    public static Intent makeRestartActivityTask(ComponentName main) {
        Intent i = new Intent();
        i.fresh = main != null;
        return i;
    }

    public ComponentName getComponent() {
        return new ComponentName();
    }
}
