package com.ss.android.ugc.aweme.feed.model;
public class Aweme {
    public int type; public String id; public boolean paid; public Video video; public PhotoModeImageInfo album; public Aweme inside;
    public int getAwemeType() { return type; }
    public String getAid() { return id; }
    public Video getVideo() { return video; }
    public Aweme getForwardItem() { return inside; }
    public PhotoModeImageInfo getPhotoModeImageInfo() { return album; }
    public boolean isPaidContent() { return paid; }
    public boolean isSubOnlyVideo() { return false; }
}
