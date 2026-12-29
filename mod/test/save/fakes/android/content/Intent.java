package android.content;
public class Intent {
    public static final String ACTION_VIEW = "view";
    public static final int FLAG_GRANT_READ_URI_PERMISSION = 1;
    public android.net.Uri data; public String type;
    public Intent(String action) {}
    public Intent setDataAndType(android.net.Uri u, String t) { data = u; type = t; return this; }
    public Intent addFlags(int f) { return this; }
}
