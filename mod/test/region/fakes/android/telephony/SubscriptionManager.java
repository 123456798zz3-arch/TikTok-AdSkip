package android.telephony;

public class SubscriptionManager {
    public static final int INVALID_SUBSCRIPTION_ID = -1;
    public static int data = -1, voice = -1, sms = -1;

    public static int getDefaultDataSubscriptionId() {
        return data;
    }

    public static int getDefaultVoiceSubscriptionId() {
        return voice;
    }

    public static int getDefaultSmsSubscriptionId() {
        return sms;
    }
}
