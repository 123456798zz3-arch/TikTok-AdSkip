package android.app;
public class Activity extends android.content.Context {
    public android.content.Intent opened;
    public String[] asked;
    public void startActivity(android.content.Intent i) { opened = i; }
    public void requestPermissions(String[] what, int code) { asked = what; }
}
