package callsign.core;

import callsign.data.AirlineDirectory;
import callsign.source.FlightRecord;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.LinkedHashMap;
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
            // a route may alternate types (A321 / A21N): most frequent first, ties by most recent
            Map<String, Long> typeCounts = g.stream().map(FlightRecord::typeCode).filter(Objects::nonNull)
                    .collect(Collectors.groupingBy(t -> t, LinkedHashMap::new, Collectors.counting()));
            String types = typeCounts.entrySet().stream()
                    .sorted(Map.Entry.<String, Long>comparingByValue().reversed()) // stable: keeps recency on ties
                    .map(Map.Entry::getKey)
                    .collect(Collectors.joining(", "));
            rows.add(new FlightRow(last.callsign(),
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
