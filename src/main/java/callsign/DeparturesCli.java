package callsign;

import callsign.config.Config;
import callsign.data.AircraftDatabase;
import callsign.source.FlightRecord;
import callsign.source.OpenSkySource;
import java.nio.file.Files;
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

        if (!Files.exists(AircraftDatabase.FILE)) {
            System.out.println("Pobieram bazę samolotów OpenSky (~100 MB)...");
            System.out.println("Pobrano " + AircraftDatabase.download(AircraftDatabase.FILE));
        }
        long t0 = System.nanoTime();
        AircraftDatabase aircraft = AircraftDatabase.load(AircraftDatabase.FILE);
        System.out.printf("Baza samolotów: %d wpisów, wczytana w %d ms%n", aircraft.size(), (System.nanoTime() - t0) / 1_000_000);

        List<FlightRecord> flights = OpenSkySource.fromConfig(Config.load(), aircraft).departures(airport, from, to);
        flights.stream()
                .sorted(Comparator.comparing(FlightRecord::departureTime))
                .forEach(f -> System.out.printf("%s  %-8s  %s  %-4s  %-7s  -> %s%n",
                        f.departureTime(), f.callsign(), f.icao24(), f.typeCode(), f.registration(), f.destination()));
        System.out.printf("%s %s–%s: %d lotów, bez typu: %d%n", airport, from, to, flights.size(),
                flights.stream().filter(f -> f.typeCode() == null).count());
    }
}
