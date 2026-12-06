package application;

import java.nio.ByteBuffer;
import java.util.HexFormat;
import java.util.List;
import java.util.function.Function;
import java.util.stream.IntStream;

import javafx.beans.property.ReadOnlyStringWrapper;
import javafx.scene.control.Button;
import javafx.scene.control.Label;
import javafx.scene.control.TableCell;
import javafx.scene.control.TableColumn;
import javafx.scene.control.TableView;
import javafx.scene.control.Tooltip;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.VBox;

/** In-Order content for the existing left panel and four grid slots. */
final class RegularPipelineView {
    private static final int CYCLES_PER_PAGE = 3;

    private final TableView<RegularPipeline.TimingRow> trace = table("Advance one cycle to see the trace.");
    private final TableView<RegularPipeline.TimingRow> stages = table("No active instructions.");
    private final TableView<String[]> registers = table("Load an assembly file.");
    private final TableView<DataCache.Line> cache = table("Cache is empty.");
    private final TableView<String[]> memory = table("Load an assembly file.");
    private final Label counts = new Label();
    private final Button earlier = new Button("Earlier");
    private final Button later = new Button("Later");
    private final List<VBox> cards;
    private RegularPipeline pipeline;
    private int page;
    private int latestPage;

    RegularPipelineView() {
        trace.setId("pipeline-trace");
        trace.getColumns().add(column("Instruction", 152, RegularPipelineView::instruction));
        for (int i = 0; i < CYCLES_PER_PAGE; i++) {
            int index = i;
            trace.getColumns().add(column("", 82,
                    row -> index < row.stages().size() ? row.stages().get(index) : "", true));
        }
        earlier.getStyleClass().add("btn-ghost");
        later.getStyleClass().add("btn-ghost");
        earlier.setOnAction(event -> showPage(page - 1));
        later.setOnAction(event -> showPage(page + 1));

        stages.getColumns().add(column("Instruction", 160, RegularPipelineView::instruction));
        stages.getColumns().add(column("Stage / Stall", 150, row -> row.stages().get(0), true));
        registers.getColumns().add(column("Integer", 70, row -> row[0]));
        registers.getColumns().add(column("Value", 80, row -> row[1]));
        registers.getColumns().add(column("FP", 55, row -> row[2]));
        registers.getColumns().add(column("Value", 90, row -> row[3]));
        cache.getColumns().add(column("Block address", 100, line -> Long.toString(line.blockStart())));
        cache.getColumns().add(column("Bytes (hex)", 235, line -> {
            byte[] bytes = new byte[line.bytes().size()];
            for (int i = 0; i < bytes.length; i++) {
                bytes[i] = line.bytes().get(i);
            }
            return HexFormat.of().formatHex(bytes);
        }));
        counts.setId("pipeline-cache-counts");
        memory.getColumns().add(column("Byte address", 85, row -> row[0]));
        memory.getColumns().add(column("Bytes (hex)", 140, row -> row[1]));
        memory.getColumns().add(column("Value", 75, row -> row[2]));

        VBox timingCard = card("PIPELINE TIMING", trace);
        timingCard.setPrefWidth(470);
        timingCard.getChildren().add(1, new HBox(8, earlier, later));
        VBox cacheCard = card("DATA CACHE", cache);
        cacheCard.getChildren().add(1, counts);
        cards = List.of(timingCard, card("PIPELINE STAGES", stages),
                card("REGISTER FILE (INT & FP)", registers), cacheCard, card("MEMORY", memory));
        refresh(null);
    }

    List<VBox> cards() {
        return cards;
    }

    void refresh(RegularPipeline next) {
        boolean follow = next != pipeline || page == latestPage;
        pipeline = next;
        latestPage = pipeline == null ? 0 : Math.max(0, (pipeline.cycle() - 1) / CYCLES_PER_PAGE);
        showPage(follow ? latestPage : Math.min(page, latestPage));
        if (pipeline == null) {
            stages.getItems().clear();
            registers.getItems().clear();
            cache.getItems().clear();
            memory.getItems().clear();
            counts.setText("Hits 0  |  Misses 0");
            return;
        }

        stages.getItems().setAll(rows(pipeline.cycle(), pipeline.cycle()));
        registers.getItems().setAll(IntStream.range(0, 32).mapToObj(i -> new String[]{
                "R" + i, Long.toString(pipeline.integerRegister(i)),
                "F" + i, Double.toString(pipeline.floatingRegister(i))}).toList());
        DataCache data = pipeline.cache();
        counts.setText("Hits " + data.hits() + "  |  Misses " + data.misses());
        cache.getItems().setAll(data.lines());
        HexFormat hex = HexFormat.of();
        int integerStart = pipeline.memorySize() / 2;
        int doubleCount = integerStart / Double.BYTES;
        int wordCount = (pipeline.memorySize() - integerStart) / Integer.BYTES;
        memory.getItems().setAll(IntStream.range(0, doubleCount + wordCount).mapToObj(i -> {
                boolean floating = i < doubleCount;
                int address = floating ? i * Double.BYTES : integerStart + (i - doubleCount) * Integer.BYTES;
                byte[] bytes = pipeline.memoryBytes(address, floating ? Double.BYTES : Integer.BYTES);
                ByteBuffer value = ByteBuffer.wrap(bytes);
                return new String[]{Integer.toString(address), hex.formatHex(bytes),
                        floating ? Double.toString(value.getDouble()) : Integer.toString(value.getInt())};
            }).toList());
    }

    private void showPage(int selected) {
        page = selected;
        earlier.setDisable(page == 0);
        later.setDisable(page == latestPage);
        int start = page * CYCLES_PER_PAGE + 1;
        for (int i = 0; i < CYCLES_PER_PAGE; i++) {
            trace.getColumns().get(i + 1).setText("Cycle " + (start + i));
        }
        trace.getItems().setAll(rows(start, start + CYCLES_PER_PAGE - 1));
    }

    private List<RegularPipeline.TimingRow> rows(int firstCycle, int lastCycle) {
        if (pipeline == null || pipeline.cycle() == 0) {
            return List.of();
        }
        return pipeline.timingRows(firstCycle, Math.min(lastCycle, pipeline.cycle())).stream()
                .filter(row -> row.stages().stream().anyMatch(stage -> !stage.isEmpty())).toList();
    }

    private static String instruction(RegularPipeline.TimingRow row) {
        return row.id() + "  " + row.instruction();
    }

    private static VBox card(String title, TableView<?> table) {
        Label header = new Label(title);
        header.getStyleClass().add("card-title");
        VBox box = new VBox(8, header, table);
        box.getStyleClass().add("card");
        VBox.setVgrow(table, Priority.ALWAYS);
        return box;
    }

    private static <T> TableView<T> table(String emptyText) {
        TableView<T> table = new TableView<>();
        table.setPlaceholder(new Label(emptyText));
        table.setColumnResizePolicy(TableView.CONSTRAINED_RESIZE_POLICY_FLEX_LAST_COLUMN);
        return table;
    }

    private static <T> TableColumn<T, String> column(String name, int width, Function<T, String> value) {
        return column(name, width, value, false);
    }

    private static <T> TableColumn<T, String> column(String name, int width,
            Function<T, String> value, boolean wrap) {
        TableColumn<T, String> column = new TableColumn<>(name);
        column.setPrefWidth(width);
        column.setSortable(false);
        column.setReorderable(false);
        column.setCellValueFactory(cell -> new ReadOnlyStringWrapper(value.apply(cell.getValue())));
        column.setCellFactory(ignored -> new TableCell<>() {
            {
                setWrapText(wrap);
            }

            @Override
            protected void updateItem(String text, boolean empty) {
                super.updateItem(text, empty);
                setText(empty ? null : text);
                setTooltip(empty || text == null || text.isBlank() ? null : new Tooltip(text));
            }
        });
        return column;
    }
}
