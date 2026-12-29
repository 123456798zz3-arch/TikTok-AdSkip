package android.text;
public class SpannableString implements Spanned {
    private final String s; public Object span;
    public SpannableString(CharSequence t) { s = t.toString(); }
    public void setSpan(Object what, int from, int to, int flags) { if (from != 0 || to != s.length()) throw new IndexOutOfBoundsException(); span = what; }
    public int length() { return s.length(); }
    public char charAt(int i) { return s.charAt(i); }
    public CharSequence subSequence(int a, int b) { return s.substring(a, b); }
    public String toString() { return s; }
}
