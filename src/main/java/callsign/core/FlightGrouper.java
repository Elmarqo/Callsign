package callsign.core;

import callsign.data.AirlineDirectory;
import callsign.source.FlightRecord;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.Function;

/**
 * Groups flights by callsign + other airport (destination, or origin for arrivals) + aircraft type (one type per row, so a callsign flown with
 * A320 and A20N gives two rows) and names the airline from the callsign; rows sorted by
 * count, most frequent first.
 */
public final class FlightGrouper {
    private FlightGrouper() {
    }

    public static List<FlightRow> group(Collection<FlightRecord> flights, AirlineDirectory airlines) {
        return group(flights, airlines, false);
    }

    /** {@code arrivals}: rows keyed and labelled by the origin instead of the destination. */
    public static List<FlightRow> group(Collection<FlightRecord> flights, AirlineDirectory airlines,
            boolean arrivals) {
        Function<FlightRecord, String> other = arrivals ? FlightRecord::origin : FlightRecord::destination;
        Map<List<String>, List<FlightRecord>> groups = new LinkedHashMap<>();
        for (FlightRecord f : flights) {
            groups.computeIfAbsent(Arrays.asList(f.callsign(), other.apply(f), f.typeCode()), k -> new ArrayList<>())
                    .add(f);
        }
        List<FlightRow> rows = new ArrayList<>();
        for (List<FlightRecord> g : groups.values()) {
            g.sort(Comparator.comparing(FlightRecord::departureTime).reversed()); // newest first
            FlightRecord last = g.get(0);
            rows.add(new FlightRow(last.callsign(),
                    airlines.airline(last.callsign()).map(AirlineDirectory.Airline::name).orElse(null),
                    other.apply(last),
                    last.typeCode(), g.size(), medianFlightTime(g), last.departureTime(),
                    g.stream().map(FlightRecord::registration).filter(Objects::nonNull).findFirst().orElse(null)));
        }
        rows.sort(Comparator.comparingInt(FlightRow::count).reversed()
                .thenComparing(FlightRow::lastSeen, Comparator.reverseOrder()));
        return rows;
    }

    /** Median of first-to-last-seen times: one flight cut short by a coverage gap barely moves it. */
    static Duration medianFlightTime(List<FlightRecord> flights) {
        List<Duration> times = flights.stream()
                .filter(f -> f.arrivalTime() != null && f.arrivalTime().isAfter(f.departureTime()))
                .map(f -> Duration.between(f.departureTime(), f.arrivalTime()))
                .sorted()
                .toList();
        int n = times.size();
        if (n == 0) {
            return null;
        }
        return n % 2 == 1 ? times.get(n / 2) : times.get(n / 2 - 1).plus(times.get(n / 2)).dividedBy(2);
    }
}
