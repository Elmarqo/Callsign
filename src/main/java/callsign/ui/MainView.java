package callsign.ui;

import static callsign.config.I18n.t;

import callsign.cache.FlightCache;
import callsign.config.Config;
import callsign.config.I18n;
import callsign.core.FlightGrouper;
import callsign.core.FlightRow;
import callsign.core.SimBrief;
import callsign.data.AircraftDatabase;
import callsign.data.AircraftTypeList;
import callsign.data.AirlineDirectory;
import callsign.data.AirportDirectory;
import callsign.source.FlightRecord;
import callsign.source.OpenSkySource;
import callsign.update.Updater;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.time.ZoneId;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Locale;
import java.util.LinkedHashSet;
import java.util.Set;
import java.util.TreeSet;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Function;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import javafx.application.HostServices;
import javafx.application.Platform;
import javafx.beans.property.ReadOnlyObjectWrapper;
import javafx.beans.property.SimpleBooleanProperty;
import javafx.collections.FXCollections;
import javafx.beans.value.ChangeListener;
import javafx.beans.value.ObservableValue;
import javafx.collections.ListChangeListener;
import javafx.collections.ObservableList;
import javafx.collections.transformation.FilteredList;
import javafx.collections.transformation.SortedList;
import javafx.concurrent.Task;
import javafx.geometry.Pos;
import javafx.scene.Node;
import javafx.scene.Parent;
import javafx.scene.control.Alert;
import javafx.scene.control.Button;
import javafx.scene.control.ButtonBar;
import javafx.scene.control.ButtonType;
import javafx.scene.control.CheckBox;
import javafx.scene.control.ComboBox;
import javafx.scene.control.CustomMenuItem;
import javafx.scene.control.Menu;
import javafx.scene.control.MenuBar;
import javafx.scene.control.MenuButton;
import javafx.scene.control.SeparatorMenuItem;
import javafx.scene.control.ContextMenu;
import javafx.scene.control.DatePicker;
import javafx.scene.control.Hyperlink;
import javafx.scene.control.Label;
import javafx.scene.control.MenuItem;
import javafx.scene.control.ProgressBar;
import javafx.scene.control.ProgressIndicator;
import javafx.scene.control.TableCell;
import javafx.scene.control.TableColumn;
import javafx.scene.control.TableRow;
import javafx.scene.control.TableView;
import javafx.scene.control.TextField;
import javafx.scene.control.TextFormatter;
import javafx.scene.control.ToggleButton;
import javafx.scene.control.ToggleGroup;
import javafx.scene.control.Tooltip;
import javafx.scene.input.Clipboard;
import javafx.scene.input.ClipboardContent;
import javafx.scene.input.KeyCode;
import javafx.scene.input.KeyCodeCombination;
import javafx.scene.input.KeyCombination;
import javafx.scene.input.MouseButton;
import javafx.scene.input.MouseEvent;
import javafx.scene.layout.BorderPane;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Pane;
import javafx.scene.layout.Priority;
import javafx.scene.layout.Region;
import javafx.scene.layout.StackPane;
import javafx.scene.layout.VBox;
import javafx.stage.Window;
import javafx.util.Duration;
import javafx.util.converter.LocalDateStringConverter;

/** The single main window: search form, results table, status bar. */
public final class MainView {
    private static final int MAX_DAYS = 14;
    private static final int DEFAULT_DAYS = 3; // period selected at start-up
    private static final int DAILY_CREDITS = 4000; // standard OpenSky account, flights bucket
    private static final int LOW_CREDITS = 500; // credits bar turns red below this
    private static final DateTimeFormatter DAY = DateTimeFormatter.ofPattern("yyyy-MM-dd").withZone(ZoneOffset.UTC);

    private final BorderPane root = new BorderPane();
    private final String allAirlines = t("airlines.all");

    private final TextField airport = new TextField();
    private final MenuButton typeMenu = new MenuButton();
    private final Set<String> selectedTypes = new LinkedHashSet<>();
    private List<AircraftTypeList.Type> typeList = List.of();
    private Set<String> typeCodes = Set.of(); // codes of typeList
    private final ComboBox<String> airlineFilter = new ComboBox<>();
    private final TextField destination = new TextField();
    private final DatePicker fromDate = new DatePicker();
    private final DatePicker toDate = new DatePicker();
    private final ToggleGroup quickRange = new ToggleGroup();
    private final Button search = new Button(t("search"));
    private final Button cancel = new Button(t("cancel"));
    private final ProgressIndicator busy = new ProgressIndicator();
    private final Label formHint = new Label();

    private final TextField filter = new TextField();
    private final Label kpiCredits = new Label("—");
    private final Label kpiCreditsNote = new Label(t("kpi.credits.pending"));
    private final ProgressBar kpiCreditsBar = new ProgressBar(0);
    private final Label kpiFlights = new Label("—"); // table rows: callsign + destination + type
    private final Label kpiAirlines = new Label("—");
    private final Label kpiDestinations = new Label("—"); // other airports: destinations, or origins for arrivals
    private final Label kpiDestinationsCaption = caption(t("kpi.destinations"));
    private TableColumn<FlightRow, String> airportColumn;
    private final TableView<FlightRow> table = new TableView<>();
    private final Label placeholder = new Label(t("placeholder.start"));
    private final ObservableList<FlightRow> rows = FXCollections.observableArrayList();
    private final FilteredList<FlightRow> filtered = new FilteredList<>(rows);

    private final Label status = new Label(t("status.ready"));
    private final Label dbInfo = new Label();
    private final Hyperlink refreshDb = new Hyperlink(t("db.refresh"));
    private final CheckBox forceQuery = new CheckBox(t("force.query")); // unticked after each search
    private FlightCache cache = FlightCache.standard(); // the folder may change in Settings

    private final SimpleBooleanProperty running = new SimpleBooleanProperty(false);
    private final SimpleBooleanProperty dbReady = new SimpleBooleanProperty(false);
    private volatile AircraftDatabase aircraft;
    private final AirlineDirectory airlines = AirlineDirectory.bundled();
    private final AirportDirectory airports = AirportDirectory.bundled();
    private Task<?> currentTask;
    private List<FlightRecord> flights = List.of();
    private String lastAirport; // airport of the last search
    private boolean arrivals; // the last search was for arrivals at lastAirport (departure field filters)
    private boolean arrivalsForm; // the form is in arrivals mode now (see searchingArrivals)
    private final HostServices browser;
    private final Button updateTile = new Button();
    private Updater.Release update; // newer release found on start, or null

    public MainView(HostServices browser) {
        this(browser, null);
    }

    /** {@code previous}: the view this one replaces after a language change; its query and results carry over. */
    private MainView(HostServices browser, MainView previous) {
        this.browser = browser;
        if (previous != null) {
            selectedTypes.addAll(previous.selectedTypes); // before the type menu is built
        }
        VBox top = new VBox(header(), searchBar(), kpis());
        if (System.getProperty("os.name", "").startsWith("Mac")) {
            top.getChildren().add(0, macMenuBar());
        }
        root.setTop(top);
        root.setCenter(results());
        root.setBottom(statusBar());
        wireBehaviour();
        if (previous == null) {
            setRange(DEFAULT_DAYS);
            cache.purge(LocalDate.now());
            loadAircraft(false);
            if (Updater.takeFailure()) {
                whenIdle(() -> setStatus(t("update.failed", t("update.oldKept")), true));
            }
            checkForUpdate();
        } else {
            showUpdate(previous.update);
            takeOver(previous);
        }
        showSavedCredits();
    }

    private void takeOver(MainView p) {
        if (p.currentTask != null) {
            p.currentTask.cancel(); // shortcut: a search or download running during a language change is dropped
        }
        airport.setText(p.airport.getText());
        destination.setText(p.destination.getText());
        fromDate.setValue(p.fromDate.getValue());
        toDate.setValue(p.toDate.getValue());
        filter.setText(p.filter.getText());
        flights = p.flights;
        lastAirport = p.lastAirport;
        arrivals = p.arrivals;
        updateModeLabels();
        regroup();
        int airline = p.airlineFilter.getSelectionModel().getSelectedIndex(); // 0 = "all", named differently now
        if (airline > 0 && airline < airlineFilter.getItems().size()) {
            airlineFilter.getSelectionModel().select(airline);
        }
        if (lastAirport != null) {
            placeholder.setText(t("placeholder.none"));
        }
        if (p.aircraft != null && p.dbReady.get()) {
            aircraft = p.aircraft;
            dbInfo.setText(dbSize());
            dbReady.set(true);
        } else {
            loadAircraft(false);
        }
    }

    public Parent root() {
        return root;
    }

    public Node initialFocus() {
        return airport;
    }

    // ---------------------------------------------------------------- layout

    private Node header() {
        Label title = new Label("Callsign");
        title.getStyleClass().add("app-title");
        Label subtitle = new Label(t("app.subtitle"));
        subtitle.getStyleClass().add("app-subtitle");
        Button settings = new Button(t("settings"));
        settings.setOnAction(e -> openSettings());
        updateTile.getStyleClass().add("update-tile");
        updateTile.setVisible(false);
        updateTile.managedProperty().bind(updateTile.visibleProperty());
        updateTile.setOnAction(e -> startUpdate());
        HBox box = new HBox(title, subtitle, spacer(), updateTile, settings);
        box.setAlignment(Pos.BASELINE_LEFT);
        box.getStyleClass().add("header");
        return box;
    }

    /** macOS: Options > Settings… in the system menu bar at the top of the screen (takes no space in the window). */
    private Node macMenuBar() {
        MenuItem settings = new MenuItem(t("settings") + "\u2026");
        settings.setAccelerator(new KeyCodeCombination(KeyCode.COMMA, KeyCombination.SHORTCUT_DOWN));
        settings.setOnAction(e -> openSettings());
        MenuBar bar = new MenuBar(new Menu(t("menu.options"), null, settings));
        bar.setUseSystemMenuBar(true);
        return bar;
    }

    private Node searchBar() {
        airport.setPromptText("EPWR");
        airport.setPrefColumnCount(5);
        airport.setTextFormatter(icaoFormatter());
        airport.setTooltip(new Tooltip(t("airport.tooltip")));

        buildTypeMenu();

        HBox segmented = new HBox();
        segmented.getStyleClass().add("segmented");
        for (int days : new int[] {1, 3, 7}) {
            ToggleButton b = new ToggleButton(t("range." + days));
            b.setUserData(days);
            b.setToggleGroup(quickRange);
            b.setOnAction(e -> {
                setRange(days);
                b.setSelected(true); // clicking the active segment must not leave none selected
            });
            segmented.getChildren().add(b);
        }
        segmented.getChildren().get(0).getStyleClass().add("first");
        segmented.getChildren().get(2).getStyleClass().add("last");

        for (DatePicker d : List.of(fromDate, toDate)) {
            d.setConverter(new LocalDateStringConverter(
                    DateTimeFormatter.ISO_LOCAL_DATE, DateTimeFormatter.ISO_LOCAL_DATE)); // same in every language
        }
        Label dash = new Label("–");
        HBox dates = new HBox(8, fromDate, dash, toDate);
        dates.setAlignment(Pos.CENTER_LEFT);
        HBox period = new HBox(12, segmented, dates);
        period.setAlignment(Pos.CENTER_LEFT);

        search.getStyleClass().add("primary");
        search.setDefaultButton(true);
        cancel.setCancelButton(true);
        busy.setPrefSize(20, 20);
        busy.setMinSize(20, 20);
        busy.setMaxSize(20, 20);
        // Search and Cancel share one slot, so starting a search does not move anything in the bar
        search.setPrefWidth(112);
        cancel.setPrefWidth(112);
        HBox actions = new HBox(10, new StackPane(search, cancel), busy);
        actions.setAlignment(Pos.CENTER_LEFT);
        formHint.getStyleClass().add("hint");
        // a Pane does not grow with its child: a long hint overflows to the empty right side instead of
        // widening the column
        Pane hintSlot = new Pane(formHint);
        hintSlot.setPrefSize(0, 16);

        destination.setPromptText("YSSY");
        destination.setPrefColumnCount(7);
        destination.setTextFormatter(icaoFormatter());
        destination.setTooltip(new Tooltip(t("destination.tooltip")));

        HBox bar = new HBox(
                field(t("field.airport"), airport),
                field(t("field.destination"), destination),
                field(t("field.type"), typeMenu),
                field(t("field.period"), period),
                new VBox(6, hintSlot, actions));
        bar.getStyleClass().add("search-bar");
        bar.setAlignment(Pos.BOTTOM_LEFT);
        bar.getChildren().forEach(n -> ((Region) n).setMinWidth(Region.USE_PREF_SIZE)); // never squeeze fields
        return bar;
    }

    private Node results() {
        filter.setPromptText(t("filter.prompt"));
        filter.getStyleClass().add("filter-field");
        Label hidden = new Label(t("hidden.hint"));
        hidden.getStyleClass().add("hint");
        airlineFilter.getItems().setAll(allAirlines);
        airlineFilter.setValue(allAirlines);
        airlineFilter.setPrefWidth(260);
        airlineFilter.setVisibleRowCount(16);
        airlineFilter.setTooltip(new Tooltip(t("airlines.tooltip")));
        airlineFilter.setDisable(true); // only "all airlines" until there are results
        HBox toolbar = new HBox(filter, airlineFilter, spacer(), hidden);
        toolbar.getStyleClass().add("results-toolbar");
        toolbar.setAlignment(Pos.CENTER_LEFT);

        buildTable();
        VBox box = new VBox(toolbar, table);
        VBox.setVgrow(table, Priority.ALWAYS);
        box.getStyleClass().add("results");
        return box;
    }

    private void buildTable() {
        table.getColumns().addAll(List.of(
                column(t("col.callsign"), FlightRow::callsign, s -> s, 110, "strong", "mono", "c-callsign"),
                column(t("col.airline"), FlightRow::airline, s -> s, 200),
                airportColumn = column(t("col.destination"), FlightRow::airport, s -> s, airports::describe, 110,
                        "mono"),
                column(t("col.type"), FlightRow::typeCode, s -> s, 120, "mono", "c-type"),
                column(t("col.time"), FlightRow::flightTime,
                        d -> d.toHours() + ":" + String.format("%02d", d.toMinutesPart()), 110, "mono"),
                column(t("col.last"), FlightRow::lastSeen, DAY::format, 110, "mono"),
                column(t("col.registration"), FlightRow::registration, s -> s, 120, "mono"),
                simBriefColumn()));
        table.setColumnResizePolicy(TableView.CONSTRAINED_RESIZE_POLICY_FLEX_LAST_COLUMN);

        SortedList<FlightRow> sorted = new SortedList<>(filtered); // unsorted = grouper order (most seen first)
        sorted.comparatorProperty().bind(table.comparatorProperty());
        table.setItems(sorted);
        placeholder.getStyleClass().add("placeholder");
        placeholder.setWrapText(true);
        table.setPlaceholder(placeholder);

        MenuItem copy = new MenuItem(t("copy.callsign"));
        copy.setAccelerator(new KeyCodeCombination(KeyCode.C, KeyCombination.SHORTCUT_DOWN));
        copy.setOnAction(e -> copySelectedCallsign());
        table.setContextMenu(new ContextMenu(copy));
        table.setRowFactory(tv -> {
            TableRow<FlightRow> row = new TableRow<>();
            // a single click on the selected row deselects it; the second press of a double-click does not
            row.addEventFilter(MouseEvent.MOUSE_PRESSED, e -> {
                if (e.getButton() == MouseButton.PRIMARY && e.getClickCount() == 1 && !row.isEmpty()
                        && row.isSelected()) {
                    table.getSelectionModel().clearSelection();
                    e.consume();
                }
            });
            row.setOnMouseClicked(e -> {
                if (e.getButton() == MouseButton.PRIMARY && e.getClickCount() == 2 && !row.isEmpty()) {
                    copySelectedCallsign();
                }
            });
            return row;
        });
        table.setOnKeyPressed(e -> {
            if (copy.getAccelerator().match(e)) {
                copySelectedCallsign();
            }
        });
    }

    private Node statusBar() {
        status.setMinWidth(0); // a long message is cut short instead of pushing the right side out
        Label source = new Label(t("status.source"));
        source.setMinWidth(Region.USE_PREF_SIZE);
        dbInfo.setMinWidth(Region.USE_PREF_SIZE);
        refreshDb.setMinWidth(Region.USE_PREF_SIZE);
        forceQuery.setMinWidth(Region.USE_PREF_SIZE);
        forceQuery.disableProperty().bind(running);
        HBox bar = new HBox(status, separator(), source, separator(), forceQuery, spacer(), dbInfo, refreshDb);
        bar.getStyleClass().add("status-bar");
        bar.setAlignment(Pos.CENTER_LEFT);
        refreshDb.setTooltip(new Tooltip(t("db.refresh.tooltip")));
        refreshDb.setOnAction(e -> loadAircraft(true));
        return bar;
    }

    // ---------------------------------------------------------------- behaviour

    private void wireBehaviour() {
        search.setOnAction(e -> search());
        cancel.setOnAction(e -> {
            if (currentTask != null) {
                currentTask.cancel();
            }
        });
        cancel.visibleProperty().bind(running);
        search.visibleProperty().bind(running.not());
        busy.visibleProperty().bind(running);
        refreshDb.disableProperty().bind(running.or(dbReady.not()));

        airport.textProperty().addListener((o, a, b) -> {
            onModeChanged();
            validate();
            applyFilters();
        });
        destination.textProperty().addListener((o, a, b) -> {
            onModeChanged();
            validate();
        });
        fromDate.valueProperty().addListener((o, a, b) -> onDatesChanged());
        toDate.valueProperty().addListener((o, a, b) -> onDatesChanged());
        running.addListener((o, a, b) -> validate());
        dbReady.addListener((o, a, b) -> validate());

        airlineFilter.valueProperty().addListener((o, a, b) -> applyFilters());
        filter.textProperty().addListener((o, a, b) -> applyFilters());
        destination.textProperty().addListener((o, a, b) -> applyFilters());
        filtered.addListener((ListChangeListener<FlightRow>) c -> updateKpis());
        updateKpis();
    }

    /** Last day of the quick 1/3/7-day ranges: yesterday for arrivals (OpenSky has them up to yesterday only). */
    private LocalDate rangeEnd() {
        LocalDate today = LocalDate.now(ZoneOffset.UTC);
        return searchingArrivals() ? today.minusDays(1) : today;
    }

    private void setRange(int days) {
        LocalDate end = rangeEnd();
        toDate.setValue(end);
        fromDate.setValue(end.minusDays(days - 1));
    }

    /** Switching between departures and arrivals moves a selected quick range to the new end day. */
    private void onModeChanged() {
        if (searchingArrivals() == arrivalsForm) {
            return;
        }
        arrivalsForm = !arrivalsForm;
        if (quickRange.getSelectedToggle() != null) {
            setRange((Integer) quickRange.getSelectedToggle().getUserData());
        }
    }

    private void onDatesChanged() {
        LocalDate from = fromDate.getValue();
        LocalDate to = toDate.getValue();
        int days = from == null || to == null ? -1 : (int) ChronoUnit.DAYS.between(from, to) + 1;
        boolean endsAtRangeEnd = rangeEnd().equals(to);
        quickRange.getToggles().forEach(t -> t.setSelected(endsAtRangeEnd && t.getUserData().equals(days)));
        validate();
    }

    /** Enables Search only for a complete, valid query and says why not otherwise. */
    private void validate() {
        String problem = null;
        LocalDate from = fromDate.getValue();
        LocalDate to = toDate.getValue();
        if (!searchingArrivals() && airport.getText().length() != 4) {
            problem = ""; // the disabled button says enough while the code is being typed
        } else if (from == null || to == null) {
            problem = t("form.period");
        } else if (from.isAfter(to)) {
            problem = t("form.order");
        } else if (to.isAfter(LocalDate.now(ZoneOffset.UTC))) {
            problem = t("form.future");
        } else if (ChronoUnit.DAYS.between(from, to) + 1 > MAX_DAYS) {
            problem = t("form.maxDays", MAX_DAYS);
        } else if (!dbReady.get()) {
            problem = t("form.waitDb");
        }
        search.setDisable(problem != null || running.get());
        formHint.setText(running.get() || problem == null ? "" : problem);
        formHint.getStyleClass().remove("error");
        if (problem != null && !problem.isEmpty() && dbReady.get()) {
            formHint.getStyleClass().add("error");
        }
    }

    /**
     * Empty departure field + full ICAO code in the destination field: search arrivals at that airport,
     * the departure field then filters by origin. Otherwise departures, as before.
     */
    private boolean searchingArrivals() {
        return airport.getText().isEmpty() && destination.getText().length() == 4;
    }

    private void search() {
        boolean arr = searchingArrivals();
        String apt = arr ? destination.getText() : airport.getText();
        LocalDate fromDay = fromDate.getValue();
        LocalDate toDay = toDate.getValue();
        Instant from = fromDay.atStartOfDay(ZoneOffset.UTC).toInstant();
        Instant dayAfter = toDay.plusDays(1).atStartOfDay(ZoneOffset.UTC).toInstant();
        // arrivals come from a nightly batch: nothing for today yet, so do not pay credits for it
        Instant limit = arr ? Instant.now().truncatedTo(ChronoUnit.DAYS) : Instant.now();
        Instant to = dayAfter.isAfter(limit) ? limit : dayAfter;
        AircraftDatabase db = aircraft;
        // periods over the cache's 7 days always go to OpenSky and leave the cache file alone
        boolean useCache = ChronoUnit.DAYS.between(fromDay, toDay) + 1 <= FlightCache.FRESH_DAYS;
        boolean force = forceQuery.isSelected();
        FlightCache history = cache; // the field may be replaced from Settings while the task runs

        AtomicReference<OpenSkySource> source = new AtomicReference<>();
        Task<List<FlightRecord>> task = new Task<>() {
            @Override
            protected List<FlightRecord> call() throws Exception {
                source.set(OpenSkySource.fromConfig(Config.load(), db));
                if (useCache) {
                    return source.get().cached(history, arr, apt, from, to, force);
                }
                return arr ? source.get().arrivals(apt, from, to) : source.get().departures(apt, from, to);
            }
        };
        task.setOnSucceeded(e -> {
            flights = task.getValue();
            forceQuery.setSelected(false);
            lastAirport = apt;
            arrivals = arr;
            updateModeLabels();
            regroup();
            placeholder.setText(t("placeholder.none"));
            setStatus(summary(), false);
            showCredits(source.get());
            finish();
        });
        task.setOnFailed(e -> {
            setStatus(errorText(task.getException()), true);
            showCredits(source.get());
            if (rows.isEmpty()) {
                placeholder.setText(status.getText());
                placeholder.getStyleClass().add("error");
            }
            finish();
        });
        task.setOnCancelled(e -> {
            setStatus(t("status.cancelled"), false);
            if (rows.isEmpty()) {
                placeholder.setText(t("placeholder.cancelled"));
            }
            finish();
        });

        placeholder.getStyleClass().remove("error");
        placeholder.setText(t(arr ? "placeholder.loadingArrivals" : "placeholder.loading", apt));
        setStatus(t("status.fetching"), false);
        start(task, "opensky-search");
    }

    private void regroup() {
        // only types from the list file are ever shown; no ticks = every type on the list
        Set<String> allowed = selectedTypes.isEmpty() ? typeCodes : selectedTypes;
        List<FlightRecord> selected = flights.stream()
                .filter(this::listable)
                .filter(f -> allowed.contains(f.typeCode()))
                .toList();
        rows.setAll(FlightGrouper.group(selected, airlines, arrivals));
        updateAirlineChoices();
        if (!flights.isEmpty()) {
            setStatus(summary(), false);
        }
    }

    /** Airline choices = airlines present in the current rows; keeps the choice while still present. */
    private void updateAirlineChoices() {
        String current = airlineFilter.getValue();
        TreeSet<String> names = rows.stream().map(FlightRow::airline).filter(Objects::nonNull)
                .collect(Collectors.toCollection(TreeSet::new));
        airlineFilter.getItems().setAll(allAirlines);
        airlineFilter.getItems().addAll(names);
        airlineFilter.setValue(current != null && names.contains(current) ? current : allAirlines);
        airlineFilter.setDisable(names.isEmpty());
    }

    private void buildTypeMenu() {
        typeMenu.setPrefWidth(220);
        typeMenu.getStyleClass().add("type-menu");
        typeMenu.setTooltip(new Tooltip(t("types.tooltip", AircraftTypeList.FILE)));
        loadTypeList();
    }

    /** (Re)reads ~/.callsign/aircraft-types.txt, creating it from the default list on first run. */
    private void loadTypeList() {
        String problem = null;
        List<AircraftTypeList.Type> types;
        try {
            AircraftTypeList.ensureExists(AircraftTypeList.FILE);
            AircraftTypeList.Loaded loaded = AircraftTypeList.load(AircraftTypeList.FILE);
            types = loaded.types();
            if (loaded.skipped() > 0) {
                problem = t("types.badLines", loaded.skipped(), AircraftTypeList.FILE);
            }
        } catch (Exception e) {
            types = List.of();
            problem = t("types.loadFailed", e.getMessage());
        }
        if (types.isEmpty()) { // an empty list would hide every flight
            types = AircraftTypeList.defaults();
            problem = t("types.defaultUsed", problem == null ? t("types.empty") : problem);
        }
        typeList = types;
        typeCodes = types.stream().map(AircraftTypeList.Type::code).collect(Collectors.toSet());
        selectedTypes.retainAll(typeCodes);
        rebuildTypeMenu();
        regroup();
        if (problem != null) {
            setStatus(problem, true);
        }
    }

    private void rebuildTypeMenu() {
        typeMenu.getItems().clear();
        List<CheckBox> boxes = new ArrayList<>();
        for (AircraftTypeList.Type t : typeList) {
            CheckBox box = new CheckBox(t.name().isEmpty() ? t.code() : t.code() + "   " + t.name());
            box.getStyleClass().add("type-check");
            box.setSelected(selectedTypes.contains(t.code()));
            box.selectedProperty().addListener((o, was, on) -> {
                if (on) {
                    selectedTypes.add(t.code());
                } else {
                    selectedTypes.remove(t.code());
                }
                updateTypeMenuText();
                regroup();
            });
            boxes.add(box);
            CustomMenuItem item = new CustomMenuItem(box);
            item.setHideOnClick(false); // tick several types without reopening the menu
            typeMenu.getItems().add(item);
        }
        Button clear = new Button(t("types.clear"));
        clear.getStyleClass().add("link-button");
        clear.setOnAction(e -> boxes.forEach(b -> b.setSelected(false)));
        CustomMenuItem clearItem = new CustomMenuItem(clear);
        clearItem.setHideOnClick(false);
        MenuItem edit = new MenuItem(t("types.edit"));
        edit.setOnAction(e -> openTypeFile());
        MenuItem reload = new MenuItem(t("types.reload"));
        reload.setOnAction(e -> {
            loadTypeList();
            if (!status.getStyleClass().contains("error")) {
                setStatus(t("types.reloaded", typeList.size()), false);
            }
        });
        typeMenu.getItems().addAll(new SeparatorMenuItem(), clearItem, new SeparatorMenuItem(), edit, reload);
        updateTypeMenuText();
    }

    private void openTypeFile() {
        try {
            AircraftTypeList.ensureExists(AircraftTypeList.FILE);
            browser.showDocument(AircraftTypeList.FILE.toUri().toString()); // opens in the system text editor
            setStatus(t("types.afterEdit"), false);
        } catch (Exception e) {
            setStatus(t("types.openFailed", e.getMessage()), true);
        }
    }

    private void updateTypeMenuText() {
        typeMenu.setText(selectedTypes.isEmpty() ? t("types.all") : String.join(", ", selectedTypes));
    }

    private void applyFilters() {
        String q = filter.getText().trim().toLowerCase(Locale.ROOT);
        // the field the last search did not use filters the other end of the flight
        String other = (arrivals ? airport : destination).getText();
        String airline = airlineFilter.getValue();
        boolean anyAirline = airline == null || allAirlines.equals(airline);
        filtered.setPredicate(r -> (other.isEmpty() || (r.airport() != null && r.airport().startsWith(other)))
                && (anyAirline || airline.equals(r.airline()))
                && (q.isEmpty() || Stream.of(
                        r.callsign(), r.airline(), r.airport(), r.typeCode(), r.registration())
                .anyMatch(v -> v != null && v.toLowerCase(Locale.ROOT).contains(q))));
    }

    private void updateKpis() {
        boolean any = !flights.isEmpty();
        kpiFlights.setText(any ? I18n.number(filtered.size()) : "—");
        kpiAirlines.setText(any ? I18n.number(filtered.stream().map(FlightRow::airline).filter(Objects::nonNull)
                .distinct().count()) : "—");
        kpiDestinations.setText(any ? I18n.number(filtered.stream().map(FlightRow::airport)
                .filter(Objects::nonNull).distinct().count()) : "—");
    }

    /** Column and tile name the other airport: destinations for departures, origins for arrivals. */
    private void updateModeLabels() {
        airportColumn.setText(t(arrivals ? "col.origin" : "col.destination"));
        kpiDestinationsCaption.setText(t(arrivals ? "kpi.origins" : "kpi.destinations"));
    }

    /** Shown at all: known type from the list file, a known other airport and a recognised airline. */
    private boolean listable(FlightRecord f) {
        String other = arrivals ? f.origin() : f.destination();
        return f.typeCode() != null && other != null && typeCodes.contains(f.typeCode())
                && airlines.airline(f.callsign()).isPresent();
    }

    private String summary() {
        return t("status.summary", I18n.number(flights.size()));
    }

    private void copySelectedCallsign() {
        FlightRow row = table.getSelectionModel().getSelectedItem();
        if (row == null || row.callsign() == null) {
            return;
        }
        ClipboardContent content = new ClipboardContent();
        content.putString(row.callsign());
        Clipboard.getSystemClipboard().setContent(content);
        setStatus(t("copied", row.callsign()), false);
    }

    private void loadAircraft(boolean download) {
        dbReady.set(false);
        Task<AircraftDatabase> task = new Task<>() {
            @Override
            protected AircraftDatabase call() throws Exception {
                if (download || !Files.exists(AircraftDatabase.FILE)) {
                    updateMessage(t("db.downloading"));
                    AircraftDatabase.download(AircraftDatabase.FILE);
                }
                updateMessage(t("db.loading"));
                return AircraftDatabase.load();
            }
        };
        dbInfo.textProperty().bind(task.messageProperty());
        task.setOnSucceeded(e -> {
            aircraft = task.getValue();
            aircraftDone(dbSize());
        });
        task.setOnFailed(e -> {
            setStatus(t("db.error", task.getException().getMessage()), true);
            aircraftDone(t("db.unavailable"));
        });
        task.setOnCancelled(e -> {
            setStatus(t("db.stopped"), false);
            aircraftDone(aircraft != null && aircraft.size() > 0 ? dbSize() : t("db.unavailable"));
        });
        start(task, "aircraft-db");
    }

    /** Ends an aircraft database load: without a database the app still works, just without types. */
    private void aircraftDone(String info) {
        if (aircraft == null) {
            aircraft = AircraftDatabase.empty();
        }
        dbInfo.textProperty().unbind();
        dbInfo.setText(info);
        dbReady.set(true);
        finish();
    }

    private String dbSize() {
        return t("db.size", I18n.number(aircraft.size()));
    }

    private static String errorText(Throwable e) {
        return e.getMessage() == null ? e.toString() : e.getMessage();
    }

    private void start(Task<?> task, String name) {
        currentTask = task;
        running.set(true);
        Thread t = new Thread(task, name);
        t.setDaemon(true);
        t.start();
    }

    private void finish() {
        currentTask = null;
        running.set(false);
    }

    /**
     * OpenSky reports credits only in the response to a paid request (min. 30 credits), so on start we
     * show the last value seen, with its time.
     */
    private void showSavedCredits() {
        try {
            var state = Config.read(Config.STATE);
            String credits = state.getProperty("opensky.credits");
            String at = state.getProperty("opensky.creditsAt");
            if (credits != null && at != null) {
                setCredits(Long.parseLong(credits), Instant.parse(at));
            }
        } catch (Exception e) {
            // no or unreadable state: the tile keeps its placeholder
        }
    }

    /** "Refresh" in the credits tile: one paid request (30 credits), only for the credits count. */
    private void refreshCredits() {
        AtomicReference<OpenSkySource> source = new AtomicReference<>();
        Task<Void> task = new Task<>() {
            @Override
            protected Void call() throws Exception {
                source.set(OpenSkySource.fromConfig(Config.load(), AircraftDatabase.empty()));
                source.get().checkCredits();
                return null;
            }
        };
        task.setOnSucceeded(e -> {
            showCredits(source.get());
            finish();
        });
        task.setOnFailed(e -> {
            setStatus(errorText(task.getException()), true);
            showCredits(source.get());
            finish();
        });
        task.setOnCancelled(e -> finish());
        start(task, "opensky-credits");
    }

    private void showCredits(OpenSkySource source) {
        if (source != null) {
            source.remainingCredits().ifPresent(c -> {
                Instant now = Instant.now();
                setCredits(c, now);
                try {
                    Config.write(Config.STATE, Map.of(
                            "opensky.credits", Long.toString(c), "opensky.creditsAt", now.toString()));
                } catch (Exception e) {
                    // not critical: only the start-up value is lost
                }
            });
        }
    }

    private void setCredits(long c, Instant at) {
        var local = at.atZone(ZoneId.systemDefault());
        boolean today = local.toLocalDate().equals(LocalDate.now());
        String when = today ? DateTimeFormatter.ofPattern("HH:mm").format(local)
                : DateTimeFormatter.ofPattern("d.MM HH:mm").format(local);
        kpiCredits.setText(I18n.number(c));
        kpiCreditsNote.setText(t("kpi.credits.note", I18n.number(DAILY_CREDITS), when));
        kpiCreditsBar.setProgress(Math.min(1, c / (double) DAILY_CREDITS));
        kpiCreditsBar.getStyleClass().remove("low");
        if (c < LOW_CREDITS) {
            kpiCreditsBar.getStyleClass().add("low");
        }
    }

    private void setStatus(String text, boolean error) {
        status.setText(text);
        status.getStyleClass().remove("error");
        if (error) {
            status.getStyleClass().add("error");
        }
    }

    // ---------------------------------------------------------------- updates

    /** On start, in the background: a newer release on GitHub shows the update tile; offline shows nothing. */
    private void checkForUpdate() {
        // shortcut: an answer arriving after a language change reaches the old view, shown again on next start
        Thread t = new Thread(() -> Updater.check().ifPresent(r -> Platform.runLater(() -> showUpdate(r))),
                "update-check");
        t.setDaemon(true);
        t.start();
    }

    private void showUpdate(Updater.Release release) {
        update = release;
        if (release != null) {
            updateTile.setText(t("update.tile", release.version()));
            whenIdle(() -> updateTile.setVisible(true)); // not before the start-up loading has ended
        }
    }

    /** Update tile: download and install after a question; portable or no file for this system: the release page. */
    private void startUpdate() {
        Updater.Release release = update;
        if (release.installer() == null || !Updater.canInstall()) {
            if (release.page() != null) {
                browser.showDocument(release.page().toString());
            }
            return;
        }
        // own buttons: JavaFX labels YES/NO in the system language, and has no Polish or Czech
        ButtonType yes = new ButtonType(t("yes"), ButtonBar.ButtonData.YES);
        ButtonType no = new ButtonType(t("no"), ButtonBar.ButtonData.NO);
        Alert ask = new Alert(Alert.AlertType.CONFIRMATION, t("update.ask", release.version()), yes, no);
        ask.initOwner(root.getScene().getWindow());
        ask.setTitle(t("update.title"));
        ask.setHeaderText(null);
        ask.getDialogPane().getStylesheets().addAll(root.getScene().getStylesheets());
        if (ask.showAndWait().orElse(no) != yes) {
            return;
        }
        if (currentTask != null) {
            currentTask.cancel(); // a search or database download: the app closes for the update anyway
        }
        updateTile.setDisable(true); // one download at a time
        Task<Path> task = new Task<>() {
            @Override
            protected Path call() throws Exception {
                return Updater.download(release, p ->
                        updateMessage(t("update.downloading", p < 0 ? "" : (int) (p * 100) + " %")));
            }
        };
        task.messageProperty().addListener((o, was, now) -> setStatus(now, false));
        task.setOnSucceeded(e -> {
            try {
                Updater.install(release, task.getValue());
                Platform.exit(); // the install script waits for this process to end
            } catch (Exception ex) {
                setStatus(t("update.failed", errorText(ex)), true);
                updateTile.setDisable(false);
                finish();
            }
        });
        task.setOnFailed(e -> {
            setStatus(t("update.failed", errorText(task.getException())), true);
            updateTile.setDisable(false);
            finish();
        });
        task.setOnCancelled(e -> {
            setStatus(t("status.cancelled"), false);
            updateTile.setDisable(false);
            finish();
        });
        start(task, "update-download");
    }

    /** Runs {@code action} now if no task is running, else once the running one has ended. */
    private void whenIdle(Runnable action) {
        if (!running.get()) {
            action.run();
            return;
        }
        running.addListener(new ChangeListener<>() {
            @Override
            public void changed(ObservableValue<? extends Boolean> o, Boolean was, Boolean now) {
                if (!now) {
                    running.removeListener(this);
                    action.run();
                }
            }
        });
    }

    private void openSettings() {
        Window owner = root.getScene().getWindow();
        String language = I18n.code();
        boolean saved = SettingsDialog.show(owner, browser);
        if (!language.equals(I18n.code())) { // rebuild the window in the new language, keeping the results
            root.getScene().setRoot(new MainView(browser, this).root()); // the new view re-reads the type list
            return;
        }
        loadTypeList(); // the list file may have been edited from the settings
        cache = FlightCache.standard(); // the history folder may have been changed
        if (saved) {
            setStatus(t("settings.saved"), false);
        }
    }

    // ---------------------------------------------------------------- helpers

    private TableColumn<FlightRow, FlightRow> simBriefColumn() {
        TableColumn<FlightRow, FlightRow> col = new TableColumn<>(t("col.plan"));
        col.setSortable(false);
        col.setPrefWidth(120);
        col.setCellValueFactory(cd -> new ReadOnlyObjectWrapper<>(cd.getValue()));
        col.setCellFactory(c -> new TableCell<>() {
            private final Button open = new Button("SimBrief");

            {
                open.getStyleClass().add("simbrief");
                open.setTooltip(new Tooltip(t("simbrief.tooltip")));
                open.setOnAction(e -> openSimBrief(getItem()));
            }

            @Override
            protected void updateItem(FlightRow row, boolean empty) {
                super.updateItem(row, empty);
                setGraphic(empty || row == null ? null : open);
            }
        });
        return col;
    }

    private void openSimBrief(FlightRow row) {
        if (row == null || lastAirport == null || row.typeCode() == null) {
            return;
        }
        String orig = arrivals ? row.airport() : lastAirport;
        String dest = arrivals ? lastAirport : row.airport();
        browser.showDocument(SimBrief.url(orig, dest, row, row.typeCode()));
        setStatus(t("simbrief.opening", row.callsign(), orig, dest), false);
    }

    private static <T> TableColumn<FlightRow, T> column(String title, Function<FlightRow, T> value,
            Function<T, String> format, double width, String... cellClasses) {
        return column(title, value, format, null, width, cellClasses);
    }

    /** {@code tooltip}: hover text for a cell's value, or null for none. */
    private static <T> TableColumn<FlightRow, T> column(String title, Function<FlightRow, T> value,
            Function<T, String> format, Function<T, String> tooltip, double width, String... cellClasses) {
        TableColumn<FlightRow, T> col = new TableColumn<>(title);
        col.setCellValueFactory(cd -> new ReadOnlyObjectWrapper<>(value.apply(cd.getValue())));
        col.setCellFactory(c -> new TableCell<>() {
            private final Tooltip tip = tooltip == null ? null : new Tooltip();

            {
                getStyleClass().addAll(cellClasses);
                if (tip != null) { // quicker and longer than the JavaFX default (1 s, 5 s): read while scanning rows
                    tip.setShowDelay(Duration.millis(500));
                    tip.setShowDuration(Duration.seconds(10));
                }
            }

            @Override
            protected void updateItem(T item, boolean empty) {
                super.updateItem(item, empty);
                getStyleClass().remove("missing");
                setTooltip(null);
                if (empty) {
                    setText(null);
                } else if (item == null) {
                    setText("—");
                    getStyleClass().add("missing");
                } else {
                    setText(format.apply(item));
                    if (tip != null) {
                        tip.setText(tooltip.apply(item));
                        setTooltip(tip);
                    }
                }
            }
        });
        col.setPrefWidth(width);
        return col;
    }

    private Node kpis() {
        kpiCreditsBar.setMaxWidth(Double.MAX_VALUE);
        Button refresh = new Button(t("kpi.credits.refresh"));
        refresh.getStyleClass().add("kpi-refresh");
        refresh.setMinWidth(Region.USE_PREF_SIZE);
        refresh.setTooltip(new Tooltip(t("kpi.credits.refresh.tip")));
        refresh.disableProperty().bind(running);
        refresh.setOnAction(e -> refreshCredits());
        HBox creditsTop = new HBox(8, caption(t("kpi.credits")), spacer(), refresh);
        creditsTop.setAlignment(Pos.CENTER_LEFT);
        kpiCreditsNote.getStyleClass().add("kpi-note");
        VBox creditsNote = new VBox(6, kpiCreditsBar, kpiCreditsNote);
        creditsNote.getStyleClass().add("kpi-note");
        HBox box = new HBox(
                kpi("kpi-purple", creditsTop, kpiCredits, creditsNote),
                kpi("kpi-blue", caption(t("kpi.flights")), kpiFlights, null),
                kpi("kpi-green", caption(t("kpi.airlines")), kpiAirlines, null),
                kpi("kpi-violet", kpiDestinationsCaption, kpiDestinations, null));
        box.getStyleClass().add("kpi-strip");
        box.getChildren().forEach(n -> HBox.setHgrow(n, Priority.ALWAYS));
        return box;
    }

    private static Label caption(String text) {
        Label c = new Label(text);
        c.getStyleClass().add("kpi-caption");
        return c;
    }

    /** {@code top}: the caption, with any controls beside it; {@code note}: optional, under the value. */
    private static VBox kpi(String colorClass, Node top, Label value, Node note) {
        value.getStyleClass().add("kpi-value");
        VBox tile = new VBox(2, top, value);
        if (note != null) {
            tile.getChildren().add(note);
        }
        tile.getStyleClass().addAll("kpi", colorClass);
        tile.setMaxWidth(Double.MAX_VALUE);
        tile.setPrefWidth(0); // equal pref widths → HBox shares space equally, whatever the content
        return tile;
    }

    private static TextFormatter<String> icaoFormatter() {
        return new TextFormatter<>(c -> {
            c.setText(c.getText().toUpperCase(Locale.ROOT).replaceAll("[^A-Z0-9]", ""));
            return c.getControlNewText().length() <= 4 ? c : null;
        });
    }

    private static Node field(String label, Node control) {
        Label l = new Label(label);
        l.getStyleClass().add("field-label");
        return new VBox(6, l, control);
    }

    private static Region spacer() {
        Region r = new Region();
        HBox.setHgrow(r, Priority.ALWAYS);
        return r;
    }

    private static Region separator() {
        Region r = new Region();
        r.getStyleClass().add("status-sep");
        return r;
    }
}
