package callsign.core;

import callsign.data.AirlineDirectory;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.regex.Matcher;

/** Link that opens SimBrief's flight planning page prefilled with a route from the results. */
public final class SimBrief {
    // shortcut: undocumented prefill URL (see CLAUDE.md, "SimBrief"); switch to the official API if it breaks
    private static final String DISPATCH = "https://dispatch.simbrief.com/options/custom";

    private SimBrief() {
    }

    /** {@code type} is the ICAO type to plan with; airline and fltnum only for airline callsigns (AAL1614). */
    public static String url(String origin, String destination, FlightRow row, String type) {
        Map<String, String> p = new LinkedHashMap<>();
        p.put("orig", origin);
        p.put("dest", destination);
        p.put("type", type);
        if (row.callsign() != null) {
            Matcher m = AirlineDirectory.CALLSIGN.matcher(row.callsign());
            if (m.matches()) {
                p.put("airline", m.group(1));
                p.put("fltnum", m.group(2));
            }
        }
        p.put("callsign", row.callsign());
        p.put("reg", row.registration());

        StringBuilder url = new StringBuilder(DISPATCH);
        char sep = '?';
        for (var e : p.entrySet()) {
            if (e.getValue() != null) {
                url.append(sep).append(e.getKey()).append('=')
                        .append(URLEncoder.encode(e.getValue(), StandardCharsets.UTF_8));
                sep = '&';
            }
        }
        return url.toString();
    }
}
