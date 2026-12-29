package android.telephony;

import java.util.HashMap;
import java.util.Map;

public class TelephonyManager {
    public static TelephonyManager phone;
    public static int asked;
    public final Map<Integer, TelephonyManager> cards = new HashMap<>();
    public String sim, net, simCode, netCode;
    public boolean broken;

    public TelephonyManager(String sim, String net, String simCode, String netCode) {
        this.sim = sim;
        this.net = net;
        this.simCode = simCode;
        this.netCode = netCode;
    }

    public TelephonyManager createForSubscriptionId(int id) {
        return cards.getOrDefault(id, this);
    }

    /** Планшет без связи на новых версиях Android отвечает ошибкой. */
    private String answer(String value) {
        asked++;
        if (broken) throw new UnsupportedOperationException("нет связи");
        return value;
    }

    public String getSimCountryIso() {
        return answer(sim);
    }

    public String getNetworkCountryIso() {
        return answer(net);
    }

    public String getSimOperator() {
        return answer(simCode);
    }

    public String getNetworkOperator() {
        return answer(netCode);
    }
}
