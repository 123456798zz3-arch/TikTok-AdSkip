package android.view;
public class View {
    public ViewGroup.LayoutParams size; public ViewParent parent;
    public ViewGroup.LayoutParams getLayoutParams() { return size; }
    public ViewParent getParent() { return parent; }
    public int getPaddingLeft() { return 0; }
    public int getPaddingRight() { return 0; }
}
