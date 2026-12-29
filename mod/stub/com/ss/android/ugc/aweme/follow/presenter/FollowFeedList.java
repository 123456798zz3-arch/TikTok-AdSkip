package com.ss.android.ugc.aweme.follow.presenter;
import java.util.*;
import com.ss.android.ugc.aweme.follow.LastViewData; public class FollowFeedList { public List items; public LastViewData m; public final List getItems(){return items;} public final void setItems(List l){items=l;} public final LastViewData getLastViewData(){return m;} public final void setLastViewData(LastViewData d){m=d;} }