package callsign.core;

import callsign.data.AirlineDirectory;
import callsign.source.FlightRecord;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.stream.Collectors;

/**
 * Groups flights by callsign + destination and names the airline from the callsign; rows sorted by
 * count, most frequent first.
 */
public final class FlightGrouper {
    private FlightGrouper() {
    }

    public static List<FlightRow> group(Collection<FlightRecord> flights, AirlineDirectory airlines) {
        Map<List<String>, List<FlightRecord>> groups = new LinkedHashMap<>();
        for (FlightRecord f : flights) {
            groups.computeIfAbsent(java.util.Arrays.asList(f.callsign(), f.destination()), k -> new ArrayList<>())
                    .add(f);
        }
        List<FlightRow> rows = new ArrayList<>();
        for (List<FlightRecord> g : groups.values()) {
            g.sort(Comparator.comparing(FlightRecord::departureTime).reversed()); // newest first
            FlightRecord last = g.get(0);
            // distinct types, most recent first: a route may alternate e.g. A321 and A21N
            String types = g.stream().map(FlightRecord::typeCode).filter(Objects::nonNull)
                    .collect(Collectors.toCollection(LinkedHashSet::new)).stream()
                    .collect(Collectors.joining(", "));
            rows.add(new FlightRow(last.callsign(), airlines.flightNumber(last.callsign()),
                    airlines.airline(last.callsign()).map(AirlineDirectory.Airline::name).orElse(null),
                    last.destination(),
                    types.isEmpty() ? null : types, g.size(), last.departureTime(),
                    g.stream().map(FlightRecord::registration).filter(Objects::nonNull).findFirst().orElse(null)));
        }
        rows.sort(Comparator.comparingInt(FlightRow::count).reversed()
                .thenComparing(FlightRow::lastSeen, Comparator.reverseOrder()));
        return rows;
    }
}
