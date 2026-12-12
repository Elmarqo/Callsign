package callsign;

import callsign.config.Config;
import callsign.config.I18n;
import callsign.ui.MainView;
import callsign.ui.Theme;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.List;
import javafx.application.Application;
import javafx.scene.Scene;
import javafx.scene.image.Image;
import javafx.scene.text.Font;
import javafx.stage.Stage;

public class CallsignApp extends Application {
    // first installed wins; JavaFX CSS has no font fallback list (Consolas: Windows, Menlo: macOS)
    private static final List<String> MONO_FONTS =
            List.of("JetBrains Mono", "Cascadia Mono", "Consolas", "SF Mono", "Menlo", "Monospaced");

    @Override
    public void start(Stage stage) {
        I18n.useSaved();
        MainView view = new MainView(getHostServices());
        Scene scene = new Scene(view.root(), 1200, 760);
        scene.getStylesheets().addAll(
                CallsignApp.class.getResource("/callsign/ui/app.css").toExternalForm(),
                monoStylesheet());
        try {
            Theme.apply(scene.getStylesheets(), Theme.isNight(Config.load()));
        } catch (Exception e) {
            // unreadable settings: stay with the day theme
        }
        stage.setTitle("Callsign");
        // window and taskbar icon; the system picks the best-fitting size
        for (int size : new int[] {16, 24, 32, 48, 64, 128, 256}) {
            stage.getIcons().add(new Image(CallsignApp.class.getResource(
                    "/callsign/ui/icons/icon-" + size + ".png").toExternalForm()));
        }
        stage.setMinWidth(1200);
        stage.setMinHeight(560);
        stage.setScene(scene);
        stage.show();
        view.initialFocus().requestFocus();
    }

    private static String monoStylesheet() {
        String family = MONO_FONTS.stream().filter(Font.getFamilies()::contains).findFirst().orElse("Monospaced");
        String css = ".mono { -fx-font-family: \"" + family + "\"; }";
        return "data:text/css," + URLEncoder.encode(css, StandardCharsets.UTF_8).replace("+", "%20");
    }
}
