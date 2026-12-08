package application;

import javafx.animation.KeyFrame;
import javafx.animation.Timeline;
import javafx.application.Application;
import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.scene.Scene;
import javafx.scene.control.Alert;
import javafx.scene.control.Button;
import javafx.scene.control.Label;
import javafx.scene.layout.*;
import javafx.stage.FileChooser;
import javafx.stage.Stage;
import javafx.util.Duration;
import javafx.scene.text.Font;

import java.io.File;
import javafx.scene.control.ToggleButton;
import javafx.scene.control.ToggleGroup;
import javafx.scene.control.Tab;
import javafx.scene.control.TabPane;
public class TomasuloApp extends Application {

	public enum SimulationMode {
        TOMASULO, REGULAR_PIPELINE
    }

    private SimulationMode currentMode = SimulationMode.TOMASULO;
    private Stage primaryStage;
    private final AssemblyParser parser = new AssemblyParser();
    private ParsedProgram loadedProgram;

    // Person 3: the clock and the user's settings. Step Back replays the run (see SimulationSession).
    private SimulationConfig config = SimulationConfig.defaults();
    private SimulationSession session;
    // Person 4: load/store buffers + byte-addressed memory, driven by the Part 3 clock.
    private final MemoryUnit.Factory memoryUnitFactory = LoadStoreMemoryUnit::new;
    private Timeline autoRunTimeline;
    private boolean isRunning = false;

    // UI Controls
    private InstructionQueuePanel iqPanel;
    private RenamingView renamingView;
    private TimingTablePanel timingPanel;
    private BranchPredictorPanel branchPanel;
    private LoadStoreBufferPanel lsPanel;
    // Person 5: the data cache (Tomasulo mode) and the regular pipeline (In-Order mode).
    private CachePanel cachePanel;
    private PipelineView pipelineView;
    private PipelineSession pipelineSession;
    private final java.util.function.Supplier<Memory> pipelineMemory = Memory::new;
    private BorderPane root;
    private HBox tomasuloCenter;
    private VBox pipelineCenter;
    private Label cycleLabel;
    private Label pcLabel;
    private Label statusLabel;
    private Button runBtn;

    @Override
    public void start(Stage stage) {
        primaryStage = stage;
        root = new BorderPane();

        // --- TOP TOOLBAR ---
        root.setTop(buildTopBar(stage));

        // --- CENTER WORKSPACE ---
        iqPanel = new InstructionQueuePanel();
        iqPanel.setPrefWidth(470);

        // Modular docking grid for teammates' panels (Persons 2, 3, 4, 5, 6)
        GridPane teammateGrid = new GridPane();
        teammateGrid.setHgap(12);
        teammateGrid.setVgap(12);

        ColumnConstraints col1 = new ColumnConstraints();
        col1.setPercentWidth(55);
        ColumnConstraints col2 = new ColumnConstraints();
        col2.setPercentWidth(45);
        teammateGrid.getColumnConstraints().addAll(col1, col2);

        RowConstraints row1 = new RowConstraints();
        
        row1.setPercentHeight(50);
        RowConstraints row2 = new RowConstraints();
        row2.setPercentHeight(50);
        teammateGrid.getRowConstraints().addAll(row1, row2);

        renamingView = new RenamingView();
        teammateGrid.add(renamingView.stationsCard(), 0, 0);
        teammateGrid.add(renamingView.registersCard(), 1, 0);
        lsPanel = new LoadStoreBufferPanel();
        cachePanel = new CachePanel();
        TabPane memoryTabs = new TabPane(new Tab("Load/Store & Memory", lsPanel), new Tab("Cache", cachePanel));
        memoryTabs.setTabClosingPolicy(TabPane.TabClosingPolicy.UNAVAILABLE);
        teammateGrid.add(memoryTabs, 0, 1);
        timingPanel = new TimingTablePanel();
        branchPanel = new BranchPredictorPanel();
        TabPane traceTabs = new TabPane(new Tab("Timing & CDB", timingPanel), new Tab("Branch Predictor", branchPanel));
        traceTabs.setTabClosingPolicy(TabPane.TabClosingPolicy.UNAVAILABLE);
        teammateGrid.add(traceTabs, 1, 1);

        HBox centerLayout = new HBox(12, iqPanel, teammateGrid);
        centerLayout.setPadding(new Insets(14));
        HBox.setHgrow(teammateGrid, Priority.ALWAYS);
        tomasuloCenter = centerLayout;
        root.setCenter(centerLayout);

        // In-Order mode replaces the whole centre with the regular-pipeline view (only one mode runs at a time).
        pipelineView = new PipelineView();
        pipelineCenter = new VBox(pipelineView);
        pipelineCenter.setPadding(new Insets(14));
        VBox.setVgrow(pipelineView, Priority.ALWAYS);

        // --- BOTTOM STATUS BAR ---
        statusLabel = new Label("Ready — Load a MIPS64 .txt assembly file to begin.");
        HBox statusBar = new HBox(statusLabel);
        statusBar.getStyleClass().add("status-bar");
        root.setBottom(statusBar);
        refreshUI();

        // Auto-run timer (1 cycle every 600ms)
        autoRunTimeline = new Timeline(new KeyFrame(Duration.millis(600), e -> handleStepForward()));
        autoRunTimeline.setCycleCount(Timeline.INDEFINITE);
     // Load custom Google Fonts (prints exact family name to console so CSS matches 100%)
        Font uiReg  = Font.loadFont(getClass().getResourceAsStream("fonts/SpaceGrotesk-Regular.ttf"), 12);
        Font uiBold = Font.loadFont(getClass().getResourceAsStream("fonts/SpaceGrotesk-Bold.ttf"), 12);
        Font mono   = Font.loadFont(getClass().getResourceAsStream("fonts/JetBrainsMono-Regular.ttf"), 12);
        Font monoB  = Font.loadFont(getClass().getResourceAsStream("fonts/JetBrainsMono-Bold.ttf"), 12);

        System.out.println("Loaded UI font: " + (uiReg != null ? uiReg.getFamily() : "FAILED"));
        System.out.println("Loaded Mono font: " + (mono != null ? mono.getFamily() : "FAILED"));
        
        Scene scene = new Scene(root, 1280, 760);
        scene.getStylesheets().add(getClass().getResource("theme.css").toExternalForm());

        stage.setTitle("TOMASULO // Dynamic Scheduling Simulator");
        stage.setScene(scene);
        stage.show();
    }

   private HBox buildTopBar(Stage stage) {
        Label title = new Label("TOMASULO // SIM");
        title.getStyleClass().add("app-title");

        Button loadBtn = new Button("Load .txt");
        loadBtn.getStyleClass().add("btn-ghost");
        loadBtn.setOnAction(e -> handleLoadFile(stage));

        Button configBtn = new Button("Config");
        configBtn.getStyleClass().add("btn-ghost");
        configBtn.setOnAction(e -> handleOpenConfig());

        // Segmented Mode Toggle (Tomasulo vs. Regular In-Order Pipeline)
        ToggleGroup modeGroup = new ToggleGroup();

        ToggleButton tomasuloToggle = new ToggleButton("Tomasulo");
        tomasuloToggle.setToggleGroup(modeGroup);
        tomasuloToggle.setSelected(true);
        tomasuloToggle.getStyleClass().addAll("mode-toggle", "mode-toggle-left");

        ToggleButton pipelineToggle = new ToggleButton("In-Order");
        pipelineToggle.setToggleGroup(modeGroup);
        pipelineToggle.getStyleClass().addAll("mode-toggle", "mode-toggle-right");

        // Prevent unselecting both buttons
        modeGroup.selectedToggleProperty().addListener((obs, oldToggle, newToggle) -> {
            if (newToggle == null) {
                oldToggle.setSelected(true);
                return;
            }
            SimulationMode chosen = (newToggle == tomasuloToggle)
                    ? SimulationMode.TOMASULO
                    : SimulationMode.REGULAR_PIPELINE;
            handleModeChange(chosen);
        });

        HBox modeSwitcher = new HBox(0, tomasuloToggle, pipelineToggle);
        modeSwitcher.setAlignment(Pos.CENTER);

        Button backBtn = new Button("◀ Step Back");
        backBtn.getStyleClass().add("btn-ghost");
        backBtn.setOnAction(e -> handleStepBack());

        Button stepBtn = new Button("Next Cycle ▶");
        stepBtn.getStyleClass().add("btn-primary");
        stepBtn.setOnAction(e -> handleStepForward());

        runBtn = new Button("Run");
        runBtn.getStyleClass().add("btn-ghost");
        runBtn.setOnAction(e -> handleToggleRun());

        Button resetBtn = new Button("Reset");
        resetBtn.getStyleClass().add("btn-danger");
        resetBtn.setOnAction(e -> handleReset());

        Region spacer = new Region();
        HBox.setHgrow(spacer, Priority.ALWAYS);

        pcLabel = new Label("PC: 0");
        pcLabel.getStyleClass().add("metric-pill");

        cycleLabel = new Label("CYCLE: 0");
        cycleLabel.getStyleClass().add("metric-pill");

        HBox bar = new HBox(10,
                title, loadBtn, configBtn, modeSwitcher,
                backBtn, stepBtn, runBtn, resetBtn,
                spacer, pcLabel, cycleLabel);
        bar.setAlignment(Pos.CENTER_LEFT);
        bar.getStyleClass().add("top-bar");
        return bar;
    }
   
   private void handleOpenConfig() {
       stopAutoRun();
       ConfigDialog.show(primaryStage, config, getClass().getResource("theme.css").toExternalForm())
               .ifPresent(updated -> {
                   config = updated;
                   initSimulation(); // new settings take effect from cycle 0
                   statusLabel.setText("Configuration applied. Simulation restarted at cycle 0.");
               });
   }

   private void handleModeChange(SimulationMode newMode) {
       if (this.currentMode == newMode) return;
       this.currentMode = newMode;
       root.setCenter(newMode == SimulationMode.TOMASULO ? tomasuloCenter : pipelineCenter);

       initSimulation();
       statusLabel.setText(newMode == SimulationMode.TOMASULO
               ? "Tomasulo (out-of-order) mode."
               : "In-Order mode: regular pipeline IF ID EX MEM WB with forwarding.");
   }

   public SimulationMode getCurrentMode() {
       return currentMode;
   }
   
    private VBox createPlaceholderCard(String titleText, String subtitleText) {
        VBox box = new VBox(8);
        box.getStyleClass().add("card");

        Label title = new Label(titleText);
        title.getStyleClass().add("card-title");

        Label sub = new Label(subtitleText);
        sub.getStyleClass().add("placeholder-label");

        StackPane center = new StackPane(sub);
        VBox.setVgrow(center, Priority.ALWAYS);

        box.getChildren().addAll(title, center);
        return box;
    }

    // --- CONTROLLER HANDLERS ---

    private void handleLoadFile(Stage stage) {
        FileChooser chooser = new FileChooser();
        chooser.setTitle("Open MIPS64 Assembly File");
        chooser.getExtensionFilters().add(new FileChooser.ExtensionFilter("Text Files", "*.txt"));
        File file = chooser.showOpenDialog(stage);
        if (file != null) loadProgram(file);
    }

    private void loadProgram(File file) {
        try {
            loadedProgram = parser.parseFile(file.toPath());
            initSimulation();
            statusLabel.setText("Loaded " + file.getName() + " (" + loadedProgram.instructions.size() + " instructions)");
        } catch (Exception ex) {
            showError("Parse Error", ex.getMessage());
        }
    }

    private void initSimulation() {
        stopAutoRun();
        session = null;
        pipelineSession = null;
        if (currentMode == SimulationMode.TOMASULO && loadedProgram != null) {
            try {
                session = new SimulationSession(loadedProgram, config, memoryUnitFactory);
            } catch (IllegalArgumentException ex) {
                showError("Configuration Error", ex.getMessage());
            }
        } else if (currentMode == SimulationMode.REGULAR_PIPELINE && loadedProgram != null) {
            try {
                pipelineSession = new PipelineSession(loadedProgram, config, pipelineMemory);
            } catch (IllegalArgumentException ex) {
                showError("Configuration Error", ex.getMessage());
            }
        }
        refreshUI();
    }

    private void handleStepForward() {
        if (!canStep()) return;
        if (currentMode == SimulationMode.REGULAR_PIPELINE) {
            pipelineSession.stepForward();
            RegularPipeline p = pipelineSession.current();
            statusLabel.setText(p.isFinished() ? p.stopReason()
                    : "Cycle " + p.cycle() + (p.events().isEmpty() ? "" : " | " + String.join(" | ", p.events())));
            refreshUI();
            if (p.isFinished()) stopAutoRun();
            return;
        }
        try {
            TomasuloSimulator.CycleReport report = session.stepForward();
            TomasuloSimulator sim = session.current();
            statusLabel.setText(sim.isFinished() ? report.summary() + " | " + sim.stopReason() : report.summary());
        } catch (RuntimeException ex) {
            stopAutoRun();
            showError("Simulation Error", ex.getMessage());
        }
        refreshUI();

        if (session.current().isFinished()) {
            stopAutoRun();
        }
    }

    private void handleStepBack() {
        stopAutoRun();
        if (currentMode == SimulationMode.REGULAR_PIPELINE) {
            if (pipelineSession == null || !pipelineSession.stepBack()) {
                statusLabel.setText("Already at Cycle 0.");
                return;
            }
            statusLabel.setText("Stepped back to Cycle " + pipelineSession.current().cycle());
            refreshUI();
            return;
        }
        if (session == null || !session.stepBack()) {
            statusLabel.setText("Already at Cycle 0.");
            return;
        }
        statusLabel.setText("Stepped back to Cycle " + session.current().cycle());
        refreshUI();
    }

    private void handleToggleRun() {
        if (isRunning) {
            stopAutoRun();
        } else if (canStep()) {
            isRunning = true;
            runBtn.setText("Pause");
            autoRunTimeline.play();
        }
    }

    private void stopAutoRun() {
        isRunning = false;
        if (runBtn != null) runBtn.setText("Run");
        if (autoRunTimeline != null) autoRunTimeline.stop();
    }

    private void handleReset() {
        if (loadedProgram == null) return;
        initSimulation();
        statusLabel.setText("Simulation reset to Cycle 0.");
    }

    private void refreshUI() {
        if (currentMode == SimulationMode.REGULAR_PIPELINE) {
            if (pipelineSession == null) {
                cycleLabel.setText("CYCLE: 0");
                pcLabel.setText("PC: 0");
                pipelineView.clear();
                return;
            }
            RegularPipeline p = pipelineSession.current();
            cycleLabel.setText("CYCLE: " + p.cycle());
            pcLabel.setText("PC: " + p.pc());
            pipelineView.refresh(p);
            return;
        }
        if (session == null) {
            cycleLabel.setText("CYCLE: 0");
            pcLabel.setText("PC: 0");
            iqPanel.refresh(java.util.List.of(), false);
            renamingView.clear();
            timingPanel.clear();
            branchPanel.clear();
            lsPanel.refresh(null);
            cachePanel.clear();
            return;
        }
        TomasuloSimulator sim = session.current();
        cycleLabel.setText("CYCLE: " + sim.cycle());
        pcLabel.setText("PC: " + sim.queue().getPC());
        iqPanel.refresh(sim.queue().getQueuedInstructions(), sim.queue().isStalled());
        renamingView.refresh(sim.stations(), sim.registers());
        timingPanel.refresh(sim);
        branchPanel.refresh(sim);
        lsPanel.refresh((LoadStoreUnit) sim.memoryUnit());
        if (sim.memoryUnit() instanceof LoadStoreMemoryUnit unit)
            cachePanel.refresh(unit.getCache(), unit.getMemory());
        else
            cachePanel.clear();
    }

    private boolean canStep() {
        if (currentMode == SimulationMode.REGULAR_PIPELINE) {
            if (pipelineSession == null) {
                statusLabel.setText("Load an assembly file first.");
            } else if (pipelineSession.current().isFinished()) {
                statusLabel.setText(pipelineSession.current().stopReason());
            } else {
                return true;
            }
        } else if (session == null) {
            statusLabel.setText("Load an assembly file first.");
        } else if (session.current().isFinished()) {
            statusLabel.setText(session.current().stopReason());
        } else {
            return true;
        }
        return false;
    }

    private void showError(String title, String message) {
        Alert alert = new Alert(Alert.AlertType.ERROR);
        alert.setTitle(title);
        alert.setHeaderText(null);
        alert.setContentText(message);
        alert.showAndWait();
    }

    public static void main(String[] args) {
        launch(args);
    }
}
