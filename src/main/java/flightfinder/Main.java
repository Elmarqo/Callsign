package flightfinder;

import javafx.application.Application;

/** Launcher kept separate from the Application subclass so a plain classpath run works. */
public class Main {
    public static void main(String[] args) {
        Application.launch(FlightFinderApp.class, args);
    }
}
