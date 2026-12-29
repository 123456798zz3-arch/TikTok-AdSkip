package com.ss.android.ugc.aweme.feed.model.friends;
import java.util.*;
import com.ss.android.ugc.aweme.feed.model.Aweme; public final class FriendsFeed { public final int feedType; public Aweme a; public FriendsFeed(int t,Aweme a){feedType=t;this.a=a;} public final Aweme getAweme(){return a;} public final int getFeedType(){return feedType;} }