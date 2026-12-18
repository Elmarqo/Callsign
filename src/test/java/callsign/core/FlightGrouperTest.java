package callsign.core;

import static org.junit.jupiter.api.Assertions.assertEquals;

import callsign.data.AirlineDirectory;
import callsign.source.FlightRecord;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.Test;

class FlightGrouperTest {
    private static final AirlineDirectory AIRLINES = AirlineDirectory.bundled();

    private static FlightRecord f(String callsign, String dest, String type, String reg, long t) {
        return new FlightRecord(callsign, "abc123", type, reg, "KPHX", dest, Instant.ofEpochSecond(t),
                Instant.ofEpochSecond(t + 3600));
    }

    @Test
    void groupsByCallsignDestinationAndTypeMostFrequentFirst() {
        List<FlightRow> rows = FlightGrouper.group(List.of(
                f("SWA1", "KLAX", "B737", "N1", 100),
                f("AAL1", "KORD", "A321", "N2", 200),
                f("AAL1", "KORD", "A21N", "N3", 300),
                f("AAL1", "KDFW", "A321", "N4", 400), // same callsign, other destination: own row
                f("AAL1", "KORD", null, null, 250),
                f("AAL1", "KORD", "A321", "N5", 150)), AIRLINES); // same route, other type: own row

        assertEquals(List.of(
                new FlightRow("AAL1", "American Airlines", "KORD", "A321", 2, Duration.ofHours(1), Instant.ofEpochSecond(200), "N2"),
                new FlightRow("AAL1", "American Airlines", "KDFW", "A321", 1, Duration.ofHours(1), Instant.ofEpochSecond(400), "N4"),
                new FlightRow("AAL1", "American Airlines", "KORD", "A21N", 1, Duration.ofHours(1), Instant.ofEpochSecond(300), "N3"),
                new FlightRow("AAL1", "American Airlines", "KORD", null, 1, Duration.ofHours(1), Instant.ofEpochSecond(250), null),
                new FlightRow("SWA1", "Southwest Airlines", "KLAX", "B737", 1, Duration.ofHours(1), Instant.ofEpochSecond(100), "N1")),
                rows);
    }

    @Test
    void arrivalsGroupByOrigin() {
        Instant t = Instant.ofEpochSecond(100);
        FlightRecord fromOrd = new FlightRecord("AAL1", "a", "A321", "N1", "KORD", "KPHX", t, t.plusSeconds(3600));
        FlightRecord fromDfw = new FlightRecord("AAL1", "b", "A321", "N2", "KDFW", "KPHX", t, t.plusSeconds(3600));
        List<FlightRow> rows = FlightGrouper.group(List.of(fromOrd, fromDfw, fromOrd), AIRLINES, true);
        assertEquals(List.of("KORD", "KDFW"), rows.stream().map(FlightRow::airport).toList());
        assertEquals(2, rows.get(0).count());
    }

    @Test
    void flightTimeIsTheMedianOfKnownTimes() {
        Instant t = Instant.EPOCH;
        FlightRecord a = new FlightRecord("X", "a", "A320", null, "KPHX", "KORD", t, t.plusSeconds(100));
        FlightRecord b = new FlightRecord("X", "a", "A320", null, "KPHX", "KORD", t, t.plusSeconds(300));
        FlightRecord c = new FlightRecord("X", "a", "A320", null, "KPHX", "KORD", t, t.plusSeconds(10_000));
        FlightRecord unknown = new FlightRecord("X", "a", "A320", null, "KPHX", "KORD", t, null);
        assertEquals(Duration.ofSeconds(300), FlightGrouper.medianFlightTime(List.of(c, a, b, unknown)));
        assertEquals(Duration.ofSeconds(200), FlightGrouper.medianFlightTime(List.of(a, b)));
        assertEquals(null, FlightGrouper.medianFlightTime(List.of(unknown)));
    }

    @Test
    void keepsFlightsWithoutCallsignTypeOrDestination() {
        List<FlightRow> rows = FlightGrouper.group(List.of(f(null, null, null, null, 1), f(null, null, null, null, 2)), AIRLINES);
        assertEquals(List.of(new FlightRow(null, null, null, null, 2, Duration.ofHours(1), Instant.ofEpochSecond(2), null)), rows);
    }
}
