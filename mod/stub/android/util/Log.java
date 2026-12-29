package android.util;
import java.util.*;
public final class Log { public static final List<String> all=new ArrayList<>(); public static int i(String t,String m){all.add(m);return 0;} public static int w(String t,String m){all.add(m);return 0;} }