package android.widget;
public class Toast {
    public static final int LENGTH_LONG = 1; public static volatile String last; private String t;
    public static Toast makeText(android.content.Context c, CharSequence t, int l) { Toast x = new Toast(); x.t = t.toString(); return x; }
    public void show() { last = t; }
}
