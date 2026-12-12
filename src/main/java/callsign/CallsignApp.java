package callsign;

import javafx.application.Application;
import javafx.scene.Scene;
import javafx.scene.control.Label;
import javafx.scene.layout.StackPane;
import javafx.stage.Stage;

public class CallsignApp extends Application {
    @Override
    public void start(Stage stage) {
        stage.setTitle("Callsign");
        stage.setScene(new Scene(new StackPane(new Label("Callsign — w budowie")), 640, 400));
        stage.show();
    }
}
