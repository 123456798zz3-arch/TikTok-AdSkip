package com.ss.android.ugc.aweme.utils;
public final class ActivityStack {
    public static volatile boolean away; public static volatile android.app.Activity top = new android.app.Activity();
    public static boolean isAppBackGround() { return away; }
    public static android.app.Activity getTopActivity() { return top; }
}
