package application;

import javafx.animation.KeyFrame;
import javafx.animation.Timeline;
import javafx.application.Application;
import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.scene.Node;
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
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.List;
import javafx.scene.control.ToggleButton;
import javafx.scene.control.ToggleGroup;
import javafx.stage.Modality;
public class TomasuloApp extends Application {

	public enum SimulationMode {
        TOMASULO, REGULAR_PIPELINE
    }

    private SimulationMode currentMode = SimulationMode.TOMASULO;
    private Stage primaryStage;
    private final AssemblyParser parser = new AssemblyParser();
    private InstructionQueueManager queueManager;
    private ParsedProgram loadedProgram;
    private RegularPipeline pipeline;
    private RegularPipelineSettings pipelineSettings = RegularPipelineSettings.defaults();
    private RegularPipelineView pipelineView;
    private HBox centerLayout;
    private GridPane teammateGrid;
    private List<Node> tomasuloCards;

    // Standalone state for testing before Person 3's clock engine is wired in
    private int currentCycle = 0;
    private final Deque<SimSnapshot> history = new ArrayDeque<>();
    private Timeline autoRunTimeline;
    private boolean isRunning = false;

    // UI Controls
    private InstructionQueuePanel iqPanel;
    private Label cycleLabel;
    private Label pcLabel;
    private Label statusLabel;
    private Button runBtn;

    // Temporary mock dispatcher (replace with Person 2 + 4 on integration day)
    private int mockFpAddSlots = 2;
    private final ExecutionUnitDispatcher mockDispatcher = new ExecutionUnitDispatcher() {
        @Override
        public boolean hasFreeSlot(StationType type) {
            return type != StationType.FP_ADD || mockFpAddSlots > 0;
        }

        @Override
        public String dispatch(Instruction inst, int cycle) {
            if (inst.opcode.getStationType() == StationType.FP_ADD) mockFpAddSlots--;
            return inst.opcode.getStationType().name().substring(0, 1) + (cycle % 3 + 1);
        }
    };

    @Override
    public void start(Stage stage) {
        primaryStage = stage;
        BorderPane root = new BorderPane();

        // --- TOP TOOLBAR ---
        root.setTop(buildTopBar(stage));

        // --- CENTER WORKSPACE ---
        iqPanel = new InstructionQueuePanel();
        iqPanel.setPrefWidth(470);

        // Modular docking grid for teammates' panels (Persons 2, 3, 4, 5, 6)
        teammateGrid = new GridPane();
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

        teammateGrid.add(createPlaceholderCard("RESERVATION STATIONS", "Person 2 — FP Add, FP Mul, Int ALU"), 0, 0);
        teammateGrid.add(createPlaceholderCard("REGISTER FILE (INT & FP)", "Person 5 — Values & Qi Tags"), 1, 0);
        teammateGrid.add(createPlaceholderCard("LOAD / STORE BUFFERS & CACHE", "Person 4 — Memory & Fully Assoc. Cache"), 0, 1);
        teammateGrid.add(createPlaceholderCard("TIMING TABLE & BRANCH PREDICTOR", "Person 3 & 6 — Pipeline Trace"), 1, 1);

        tomasuloCards = List.copyOf(teammateGrid.getChildren());
        pipelineView = new RegularPipelineView();
        for (int i = 0; i < 4; i++) {
            GridPane.setConstraints(pipelineView.cards().get(i + 1), i % 2, i / 2);
        }

        centerLayout = new HBox(12, iqPanel, teammateGrid);
        centerLayout.setPadding(new Insets(14));
        HBox.setHgrow(teammateGrid, Priority.ALWAYS);
        root.setCenter(centerLayout);

        // --- BOTTOM STATUS BAR ---
        statusLabel = new Label("Ready — Load a MIPS64 .txt assembly file to begin.");
        HBox statusBar = new HBox(statusLabel);
        statusBar.getStyleClass().add("status-bar");
        root.setBottom(statusBar);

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
       if (currentMode == SimulationMode.REGULAR_PIPELINE) {
           pipelineSettings.edit(primaryStage, getClass().getResource("theme.css").toExternalForm())
                   .ifPresent(settings -> {
                       pipelineSettings = settings;
                       if (loadedProgram != null) initSimulation();
                       statusLabel.setText("In-Order configuration applied.");
                   });
           return;
       }

       Stage configStage = new Stage();
       configStage.initOwner(primaryStage);
       configStage.initModality(Modality.APPLICATION_MODAL);
       configStage.setTitle("Simulator Configuration");

       // Placeholder container — Person 3 will drop their ConfigPanel here
       VBox content = new VBox(12);
       content.getStyleClass().add("card");
       content.setPadding(new Insets(20));

       Label header = new Label("SIMULATOR CONFIGURATION (PERSON 3)");
       header.getStyleClass().add("card-title");

       Label details = new Label(
               "Integration hook ready for:\n" +
               "• Instruction execution latencies\n" +
               "• Reservation station & buffer sizes\n" +
               "• Cache size, block size, hit latency & miss penalty\n" +
               "• Initial integer & FP register values"
       );
       details.getStyleClass().add("placeholder-label");

       Button closeBtn = new Button("Close");
       closeBtn.getStyleClass().add("btn-primary");
       closeBtn.setOnAction(e -> configStage.close());

       content.getChildren().addAll(header, details, closeBtn);

       Scene dialogScene = new Scene(content, 420, 260);
       dialogScene.getStylesheets().add(getClass().getResource("theme.css").toExternalForm());
       configStage.setScene(dialogScene);
       configStage.showAndWait();
   }

   private void handleModeChange(SimulationMode newMode) {
       if (this.currentMode == newMode) return;
       this.currentMode = newMode;
       if (newMode == SimulationMode.REGULAR_PIPELINE) {
           List<VBox> cards = pipelineView.cards();
           centerLayout.getChildren().set(0, cards.get(0));
           teammateGrid.getChildren().setAll(cards.subList(1, cards.size()));
       } else {
           centerLayout.getChildren().set(0, iqPanel);
           teammateGrid.getChildren().setAll(tomasuloCards);
       }

       // Reset simulation when switching between Tomasulo and Regular Pipeline
       if (loadedProgram != null) {
           initSimulation();
       }

       String modeName = (newMode == SimulationMode.TOMASULO)
               ? "Tomasulo (Out-of-Order)"
               : "Regular Pipeline (In-Order)";
       statusLabel.setText("Switched mode to: " + modeName);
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
        if (currentMode == SimulationMode.REGULAR_PIPELINE) {
            queueManager = null;
            history.clear();
            pipeline = pipelineSettings.create(loadedProgram);
            refreshUI();
            return;
        }
        pipeline = null;
        pipelineView.refresh(null);
        currentCycle = 0;
        mockFpAddSlots = 2;
        history.clear();
        queueManager = new InstructionQueueManager(loadedProgram, 8);
        // Pre-fetch first instruction so user immediately sees it in the queue
        queueManager.fetchNext(null);
        refreshUI();
    }

    private void handleStepForward() {
        if (currentMode == SimulationMode.REGULAR_PIPELINE) {
            if (pipeline == null) {
                statusLabel.setText("Load an assembly file first.");
                return;
            }
            boolean advanced = pipeline.step();
            statusLabel.setText(pipeline.status());
            refreshUI();
            if (!advanced || pipeline.isFinished()) stopAutoRun();
            return;
        }
        if (queueManager == null) {
            statusLabel.setText("Load an assembly file first.");
            return;
        }

        // Save snapshot for Step Back
        history.push(new SimSnapshot(currentCycle, mockFpAddSlots, new InstructionQueueManager(queueManager)));

        currentCycle++;
        IssueResult result = queueManager.issueStep(currentCycle, mockDispatcher);
        queueManager.fetchNext(null); // Fetch next instruction into FIFO queue

        statusLabel.setText("Cycle " + currentCycle + " — " + result.message);
        refreshUI();

        if (queueManager.isProgramFinished()) {
            stopAutoRun();
        }
    }

    private void handleStepBack() {
        stopAutoRun();
        if (currentMode == SimulationMode.REGULAR_PIPELINE) {
            if (pipeline != null && pipeline.stepBack()) {
                statusLabel.setText("Stepped back to Cycle " + pipeline.cycle());
                refreshUI();
            } else {
                statusLabel.setText("Already at Cycle 0.");
            }
            return;
        }
        if (history.isEmpty()) {
            statusLabel.setText("Already at Cycle 0.");
            return;
        }
        SimSnapshot prev = history.pop();
        this.currentCycle = prev.cycle;
        this.mockFpAddSlots = prev.mockFpAddSlots;
        this.queueManager = prev.queueSnapshot;
        statusLabel.setText("Stepped back to Cycle " + currentCycle);
        refreshUI();
    }

    private void handleToggleRun() {
        boolean canRun = currentMode == SimulationMode.REGULAR_PIPELINE
                ? pipeline != null && !pipeline.isFinished() : queueManager != null;
        if (!canRun) return;
        if (isRunning) {
            stopAutoRun();
        } else {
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
            cycleLabel.setText("CYCLE: " + (pipeline == null ? 0 : pipeline.cycle()));
            pcLabel.setText("PC: " + (pipeline == null ? 0 : pipeline.pc()));
            pipelineView.refresh(pipeline);
            return;
        }
        cycleLabel.setText("CYCLE: " + currentCycle);
        pcLabel.setText("PC: " + (queueManager != null ? queueManager.getPC() : 0));
        if (queueManager != null) {
            iqPanel.refresh(queueManager.getQueuedInstructions(), queueManager.isStalled());
        }
    }

    private void showError(String title, String message) {
        Alert alert = new Alert(Alert.AlertType.ERROR);
        alert.setTitle(title);
        alert.setHeaderText(null);
        alert.setContentText(message);
        alert.showAndWait();
    }

    private record SimSnapshot(int cycle, int mockFpAddSlots, InstructionQueueManager queueSnapshot) {}

    public static void main(String[] args) {
        launch(args);
    }
}
