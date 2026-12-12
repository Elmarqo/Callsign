package callsign;

import callsign.config.Config;
import callsign.source.FlightRecord;
import callsign.source.OpenSkySource;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.Comparator;
import java.util.List;

/** Console check of the OpenSky pipeline: departures from AIRPORT over the last DAYS full UTC days. */
public final class DeparturesCli {
    public static void main(String[] args) throws Exception {
        if (args.length < 1) {
            System.err.println("Użycie: DeparturesCli LOTNISKO [DNI=1]");
            System.exit(2);
        }
        String airport = args[0].toUpperCase();
        int days = args.length > 1 ? Integer.parseInt(args[1]) : 1;
        Instant to = LocalDate.now(ZoneOffset.UTC).atStartOfDay(ZoneOffset.UTC).toInstant();
        Instant from = to.minusSeconds(days * 86_400L);

        List<FlightRecord> flights = OpenSkySource.fromConfig(Config.load()).departures(airport, from, to);
        flights.stream()
                .sorted(Comparator.comparing(FlightRecord::departureTime))
                .forEach(f -> System.out.printf("%s  %-8s  %s  -> %s%n",
                        f.departureTime(), f.callsign(), f.icao24(), f.destination()));
        System.out.printf("%s %s–%s: %d lotów%n", airport, from, to, flights.size());
    }
}
