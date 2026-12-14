# Callsign

Desktop app for virtual pilots (VATSIM, MSFS): which real flights depart from airport X with aircraft type Y, where to and under which callsign. Use the result to plan realistic flights in the simulator.

## Installation (Windows)

1. Download `Callsign-Setup-<version>.exe` from [Releases](https://github.com/Elmarqo/Callsign/releases).
2. The installer is not signed, so Windows SmartScreen may warn you: click **More info** → **Run anyway**.
3. Accept the license agreement. Callsign installs for the current user (no administrator rights needed).

## OpenSky API keys (free)

1. Create a free account at [opensky-network.org](https://opensky-network.org).
2. In your account, create an API client and copy the client ID and secret.
3. In Callsign, open Settings and paste both keys.

A free account has 4000 API credits a day; a 7-day search costs about 120.

## Build from source

Java 21 and Maven: `mvn javafx:run` (run), `mvn clean verify` (build and tests), `pwsh -File build-installer.ps1` (Windows installer and zip, needs WiX Toolset 3.14), `pwsh -File build-installer.ps1 -Portable` (runnable folder for testing, no install).

## Data sources and licenses

- Flight data and aircraft database: **The OpenSky Network, https://opensky-network.org**, read with each user's own account. Each user accepts the [OpenSky Acceptable Use Policy and Data License Agreement](https://opensky-network.org/about/terms-of-use) (non-profit research and education; no redistribution of the data). No OpenSky data is included in Callsign; the test files in `src/test/resources` contain made-up identifiers.
  Citation: Matthias Schäfer, Martin Strohmeier, Vincent Lenders, Ivan Martinovic, Matthias Wilhelm. *Bringing up OpenSky: A large-scale ADS-B sensor network for research.* ACM/IEEE IPSN, April 2014.
- `airports.csv` (airport names): derived from [OurAirports](https://ourairports.com/data/), public domain.
- `airlines.csv`: derived from [OpenFlights](https://openflights.org/data), Open Database License (ODbL) 1.0.
- Code: MIT License. Full terms, including third-party components, in [LICENSE.txt](LICENSE.txt).

Callsign is an independent project, not affiliated with OpenSky Network, VATSIM, SimBrief, Navigraph or Microsoft. For flight simulation only.
