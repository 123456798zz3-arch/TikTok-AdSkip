package android.content;
public class Context {
    public static java.io.File cache;
    public Context getApplicationContext() { return this; }
    public java.io.File getCacheDir() { return cache; }
}
