package com.bytedance.i18n.region.network.model;
import java.util.*;
public class RequestModel {
    public final String carrierRegion, systemLanguage, locale, mccMnc, networkSimRegion, systemRegion, timezone; public final Integer timezoneType; public final AppStoreInfo appStoreInfo; public final VpnProxyInfo vpnProxyInfo;
    public int scene; public String triggerMsgId; public final long timestamp; public LocationSdkRequestModel locationSdkRequestModel; public final List simInfo;
    public RequestModel(String carrierRegion, String systemLanguage, String locale, String mccMnc, String networkSimRegion, String systemRegion, String timezone, Integer timezoneType, AppStoreInfo appStoreInfo, VpnProxyInfo vpnProxyInfo, int scene, String triggerMsgId, long timestamp, LocationSdkRequestModel locationSdkRequestModel, List simInfo) {
        this.carrierRegion=carrierRegion; this.systemLanguage=systemLanguage; this.locale=locale; this.mccMnc=mccMnc; this.networkSimRegion=networkSimRegion; this.systemRegion=systemRegion; this.timezone=timezone; this.timezoneType=timezoneType; this.appStoreInfo=appStoreInfo; this.vpnProxyInfo=vpnProxyInfo; this.scene=scene; this.triggerMsgId=triggerMsgId; this.timestamp=timestamp; this.locationSdkRequestModel=locationSdkRequestModel; this.simInfo=simInfo;
    }
}
