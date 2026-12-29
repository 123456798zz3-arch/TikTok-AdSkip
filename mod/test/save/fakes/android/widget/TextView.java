package android.widget;
public class TextView extends android.view.View {
    public CharSequence text; public int gravity = 1;
    public void setText(CharSequence t) { text = t; }
    public int getGravity() { return gravity; }
    public android.text.TextPaint getPaint() { return new android.text.TextPaint(); }
}
