package flightfinder;

import javafx.application.Application;
import javafx.scene.Scene;
import javafx.scene.control.Label;
import javafx.scene.layout.StackPane;
import javafx.stage.Stage;

public class FlightFinderApp extends Application {
    @Override
    public void start(Stage stage) {
        stage.setTitle("FlightFinder");
        stage.setScene(new Scene(new StackPane(new Label("FlightFinder — w budowie")), 640, 400));
        stage.show();
    }
}
