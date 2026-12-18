package callsign.source;

import java.io.IOException;
import java.time.Instant;
import java.util.List;

/** The only view of flight data the rest of the app has; sources are interchangeable. */
public interface FlightDataSource {
    // no type filter here: OpenSky cannot filter by type, so the UI filters by the user's type list
    List<FlightRecord> departures(String airportIcao, Instant from, Instant to)
            throws IOException, InterruptedException;

    /** Flights that landed at the airport; origin is the other airport, destination the given one. */
    List<FlightRecord> arrivals(String airportIcao, Instant from, Instant to)
            throws IOException, InterruptedException;

    String name();
}
