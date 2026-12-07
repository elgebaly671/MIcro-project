package application;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.function.IntConsumer;
import java.util.function.IntSupplier;

import javafx.event.ActionEvent;
import javafx.geometry.Insets;
import javafx.scene.Node;
import javafx.scene.control.Alert;
import javafx.scene.control.Button;
import javafx.scene.control.ButtonBar;
import javafx.scene.control.ButtonType;
import javafx.scene.control.ComboBox;
import javafx.scene.control.Dialog;
import javafx.scene.control.Label;
import javafx.scene.control.ScrollPane;
import javafx.scene.control.TextArea;
import javafx.scene.control.TextField;
import javafx.scene.layout.GridPane;
import javafx.scene.layout.VBox;
import javafx.stage.Window;

/**
 * Person 3: the configuration screen. Edits a copy of the config; nothing changes unless the user
 * presses Apply and every value is valid (otherwise the dialog stays open and lists the problems).
 */
final class ConfigDialog {

	private record IntField(String label, TextField input, IntConsumer setter) {
	}

	private ConfigDialog() {
	}

	static Optional<SimulationConfig> show(Window owner, SimulationConfig current, String stylesheet) {
		SimulationConfig draft = current.copy();
		List<IntField> fields = new ArrayList<>();

		GridPane latencies = grid();
		add(latencies, fields, "FP add / sub", () -> draft.fpAddLatency, v -> draft.fpAddLatency = v);
		add(latencies, fields, "FP multiply", () -> draft.fpMulLatency, v -> draft.fpMulLatency = v);
		add(latencies, fields, "FP divide", () -> draft.fpDivLatency, v -> draft.fpDivLatency = v);
		add(latencies, fields, "Integer ALU (ADDI, SUBI…)", () -> draft.intAluLatency, v -> draft.intAluLatency = v);
		add(latencies, fields, "Branch (BNE, BEQ…)", () -> draft.branchLatency, v -> draft.branchLatency = v);

		GridPane sizes = grid();
		add(sizes, fields, "FP add/sub stations", () -> draft.fpAddStations, v -> draft.fpAddStations = v);
		add(sizes, fields, "FP mul/div stations", () -> draft.fpMulStations, v -> draft.fpMulStations = v);
		add(sizes, fields, "Integer stations", () -> draft.intStations, v -> draft.intStations = v);
		add(sizes, fields, "Load buffers", () -> draft.loadBuffers, v -> draft.loadBuffers = v);
		add(sizes, fields, "Store buffers", () -> draft.storeBuffers, v -> draft.storeBuffers = v);
		add(sizes, fields, "Instruction queue", () -> draft.queueSize, v -> draft.queueSize = v);

		GridPane cache = grid();
		add(cache, fields, "Cache size (bytes)", () -> draft.cacheSizeBytes, v -> draft.cacheSizeBytes = v);
		add(cache, fields, "Block size (bytes)", () -> draft.blockSizeBytes, v -> draft.blockSizeBytes = v);
		add(cache, fields, "Hit latency (cycles)", () -> draft.cacheHitLatency, v -> draft.cacheHitLatency = v);
		add(cache, fields, "Miss penalty (cycles)", () -> draft.cacheMissPenalty, v -> draft.cacheMissPenalty = v);

		GridPane clock = grid();
		ComboBox<SimulationConfig.CdbPolicy> policy = new ComboBox<>();
		policy.getItems().setAll(SimulationConfig.CdbPolicy.values());
		policy.setValue(draft.cdbPolicy);
		clock.addRow(0, new Label("CDB conflict rule"), policy);
		add(clock, fields, "Max cycles (safety stop)", () -> draft.maxCycles, v -> draft.maxCycles = v);

		TextArea registers = new TextArea(draft.initialRegistersAsText());
		registers.setPromptText("One per line, e.g.\nR1 = 80\nF2 = 1.33");
		registers.setPrefRowCount(6);

		VBox content = new VBox(10,
				section("EXECUTION LATENCY (CYCLES)"), latencies,
				note("Loads and stores take the cache time: hit latency, plus the miss penalty on a miss."),
				section("STATIONS & BUFFERS"), sizes,
				section("DATA CACHE (FULLY ASSOCIATIVE)"), cache,
				section("CLOCK & CDB"), clock,
				section("STARTING REGISTER VALUES"),
				note("Registers not listed start at 0. R0 is always 0. Integer registers take whole numbers."),
				registers);
		content.setPadding(new Insets(16));
		ScrollPane scroll = new ScrollPane(content);
		scroll.setFitToWidth(true);
		scroll.setPrefSize(460, 620);

		Dialog<SimulationConfig> dialog = new Dialog<>();
		dialog.initOwner(owner);
		dialog.setTitle("Simulator Configuration");
		ButtonType apply = new ButtonType("Apply", ButtonBar.ButtonData.OK_DONE);
		dialog.getDialogPane().getButtonTypes().addAll(apply, ButtonType.CANCEL);
		dialog.getDialogPane().setContent(scroll);
		if (stylesheet != null)
			dialog.getDialogPane().getStylesheets().add(stylesheet);

		// Validate before closing: on any error, show it and keep the dialog open.
		Button applyButton = (Button) dialog.getDialogPane().lookupButton(apply);
		applyButton.addEventFilter(ActionEvent.ACTION, event -> {
			List<String> errors = new ArrayList<>();
			for (IntField f : fields) {
				try {
					f.setter().accept(Integer.parseInt(f.input().getText().trim()));
				} catch (NumberFormatException e) {
					errors.add(f.label() + ": '" + f.input().getText() + "' is not a whole number");
				}
			}
			draft.cdbPolicy = policy.getValue();
			try {
				draft.setInitialRegisters(registers.getText());
			} catch (IllegalArgumentException e) {
				errors.add("Registers: " + e.getMessage());
			}
			if (errors.isEmpty())
				errors.addAll(draft.validate());
			if (!errors.isEmpty()) {
				Alert alert = new Alert(Alert.AlertType.ERROR, String.join("\n", errors));
				alert.initOwner(dialog.getDialogPane().getScene().getWindow());
				alert.setHeaderText("Please fix these values");
				alert.showAndWait();
				event.consume();
			}
		});
		dialog.setResultConverter(button -> button == apply ? draft : null);
		return dialog.showAndWait();
	}

	private static GridPane grid() {
		GridPane grid = new GridPane();
		grid.setHgap(12);
		grid.setVgap(6);
		return grid;
	}

	private static void add(GridPane grid, List<IntField> fields, String label, IntSupplier value, IntConsumer setter) {
		TextField input = new TextField(String.valueOf(value.getAsInt()));
		input.setPrefColumnCount(6);
		grid.addRow(grid.getRowCount(), new Label(label), input);
		fields.add(new IntField(label, input, setter));
	}

	private static Node section(String text) {
		Label label = new Label(text);
		label.getStyleClass().add("card-title");
		return label;
	}

	private static Node note(String text) {
		Label label = new Label(text);
		label.setWrapText(true);
		label.getStyleClass().add("placeholder-label");
		return label;
	}
}
