package application;

import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.function.Function;
import java.util.stream.Collectors;

import javafx.event.ActionEvent;
import javafx.geometry.Insets;
import javafx.scene.control.ButtonType;
import javafx.scene.control.Dialog;
import javafx.scene.control.Label;
import javafx.scene.control.TextField;
import javafx.scene.layout.GridPane;
import javafx.stage.Window;

record RegularPipelineSettings(DataCache.Config cache, Map<Opcode, Integer> latencies,
        Map<String, Long> integers, Map<String, Double> floats) {
    static RegularPipelineSettings defaults() {
        return new RegularPipelineSettings(new DataCache.Config(64, 16, 1, 6),
                Map.of(), Map.of(), Map.of());
    }

    RegularPipeline create(ParsedProgram program) {
        return new RegularPipeline(program, cache, latencies, integers, floats);
    }

    Optional<RegularPipelineSettings> edit(Window owner, String stylesheet) {
        Dialog<RegularPipelineSettings> dialog = new Dialog<>();
        dialog.initOwner(owner);
        dialog.setTitle("Simulator Configuration");
        dialog.setHeaderText("In-Order settings · Applying restarts the current program");
        dialog.getDialogPane().getStylesheets().add(stylesheet);
        dialog.getDialogPane().getButtonTypes().addAll(ButtonType.APPLY, ButtonType.CANCEL);

        GridPane form = new GridPane();
        form.setPadding(new Insets(12));
        form.setHgap(12);
        form.setVgap(8);
        TextField cacheSize = field(form, "Cache size (bytes)", cache.sizeBytes(), "");
        TextField blockSize = field(form, "Block size (bytes)", cache.blockBytes(), "");
        TextField hitLatency = field(form, "Hit latency (cycles)", cache.hitLatency(), "");
        TextField missPenalty = field(form, "Miss penalty (cycles)", cache.missPenalty(), "");
        TextField execution = field(form, "EX latencies (cycles)", format(latencies), "ADD.D=2, DIV.D=8");
        TextField initialInt = field(form, "Initial integer registers", format(integers), "R1=8, R2=32");
        TextField initialFp = field(form, "Initial FP registers", format(floats), "F4=2.0, F6=1.0");
        Label error = new Label();
        error.setWrapText(true);
        error.setMaxWidth(420);
        form.add(error, 0, form.getRowCount(), 2, 1);
        dialog.getDialogPane().setContent(form);

        RegularPipelineSettings[] settings = new RegularPipelineSettings[1];
        dialog.getDialogPane().lookupButton(ButtonType.APPLY).addEventFilter(ActionEvent.ACTION, event -> {
            try {
                DataCache.Config config = new DataCache.Config(number(cacheSize), number(blockSize),
                        number(hitLatency), number(missPenalty));
                if (config.blockBytes() > RegularPipeline.MEMORY_SIZE) {
                    throw new IllegalArgumentException("Block size must fit within the 1024-byte memory.");
                }
                settings[0] = new RegularPipelineSettings(config,
                        assignments(execution, key -> Opcode.valueOf(key.replace('.', '_')), value -> {
                            int cycles = Integer.parseInt(value);
                            if (cycles < 1) {
                                throw new IllegalArgumentException();
                            }
                            return cycles;
                        }),
                        assignments(initialInt, key -> register(key, "R"), Long::parseLong),
                        assignments(initialFp, key -> register(key, "F"), Double::parseDouble));
            } catch (IllegalArgumentException invalid) {
                error.setText(invalid.getMessage());
                dialog.getDialogPane().getScene().getWindow().sizeToScene();
                event.consume();
            }
        });
        dialog.setResultConverter(button -> button == ButtonType.APPLY ? settings[0] : null);
        return dialog.showAndWait();
    }

    private static TextField field(GridPane form, String name, Object value, String prompt) {
        TextField text = new TextField(value.toString());
        text.setPromptText(prompt);
        text.setPrefColumnCount(24);
        text.setAccessibleText(name);
        Label label = new Label(name);
        label.setLabelFor(text);
        form.addRow(form.getRowCount(), label, text);
        return text;
    }

    private static int number(TextField field) {
        try {
            return Integer.parseInt(field.getText().trim());
        } catch (NumberFormatException invalid) {
            throw new IllegalArgumentException(field.getAccessibleText() + " requires a whole number.");
        }
    }

    private static String register(String name, String prefix) {
        if (!name.matches(prefix + "([0-9]|[12][0-9]|3[01])") || name.equals("R0")) {
            throw new IllegalArgumentException();
        }
        return name;
    }

    private static <K, V> Map<K, V> assignments(TextField field, Function<String, K> readKey,
            Function<String, V> readValue) {
        if (field.getText().isBlank()) {
            return Map.of();
        }
        Map<K, V> values = new LinkedHashMap<>();
        for (String entry : field.getText().split(",", -1)) {
            String[] parts = entry.split("=", -1);
            try {
                if (parts.length != 2 || values.putIfAbsent(
                        readKey.apply(parts[0].trim().toUpperCase(Locale.ROOT)),
                        readValue.apply(parts[1].trim())) != null) {
                    throw new IllegalArgumentException();
                }
            } catch (IllegalArgumentException invalid) {
                throw new IllegalArgumentException(
                        "Check " + field.getAccessibleText() + ". Example: " + field.getPromptText());
            }
        }
        return values;
    }

    private static String format(Map<?, ?> values) {
        return values.entrySet().stream().map(entry ->
                entry.getKey().toString().replace('_', '.') + "=" + entry.getValue())
                .collect(Collectors.joining(", "));
    }
}
