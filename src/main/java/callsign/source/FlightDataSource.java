package callsign.source;

import java.io.IOException;
import java.time.Instant;
import java.util.List;

/** The only view of flight data the rest of the app has; sources are interchangeable. */
public interface FlightDataSource {
    // shortcut: no TypeFilter parameter yet, added with TypeFilter in step 4
    List<FlightRecord> departures(String airportIcao, Instant from, Instant to)
            throws IOException, InterruptedException;

    String name();
}
