package com.ss.android.ugc.aweme.feed.model;
public final class BitRate {
    public int codec, hdr, size; public boolean dash; public com.ss.android.ugc.aweme.base.model.UrlModel addr;
    public int isBytevc1() { return codec; }
    public boolean isDash() { return dash; }
    public int getHdrBit() { return hdr; }
    public int getSize() { return size; }
    public com.ss.android.ugc.aweme.base.model.UrlModel getPlayAddr() { return addr; }
}
