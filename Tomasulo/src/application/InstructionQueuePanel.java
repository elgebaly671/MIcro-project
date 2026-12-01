package application;

import javafx.beans.property.SimpleStringProperty;
import javafx.collections.FXCollections;
import javafx.geometry.Pos;
import javafx.scene.control.*;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.Region;
import javafx.scene.layout.VBox;

import java.util.List;

public class InstructionQueuePanel extends VBox {
    private final TableView<Instruction> table;
    private final Label badgeLabel;
    private boolean currentlyStalled = false;

    public InstructionQueuePanel() {
        getStyleClass().add("card");
        setSpacing(10);

        // Header Row
        Label title = new Label("INSTRUCTION QUEUE (FIFO)");
        title.getStyleClass().add("card-title");

        Region spacer = new Region();
        HBox.setHgrow(spacer, Priority.ALWAYS);

        badgeLabel = new Label("IDLE");
        badgeLabel.setStyle("-fx-font-size: 11px; -fx-font-weight: bold; -fx-text-fill: #64748B;");

        HBox header = new HBox(8, title, spacer, badgeLabel);
        header.setAlignment(Pos.CENTER_LEFT);

        // Table Setup
        table = new TableView<>();
        table.setColumnResizePolicy(TableView.CONSTRAINED_RESIZE_POLICY_FLEX_LAST_COLUMN);
        table.setPlaceholder(new Label("Load a .txt assembly file to populate the queue"));
        VBox.setVgrow(table, Priority.ALWAYS);

        TableColumn<Instruction, String> idCol = new TableColumn<>("#");
        idCol.setCellValueFactory(c -> new SimpleStringProperty(String.valueOf(c.getValue().id)));
        idCol.setMaxWidth(45);
        idCol.setMinWidth(40);

        TableColumn<Instruction, String> pcCol = new TableColumn<>("PC");
        pcCol.setCellValueFactory(c -> new SimpleStringProperty(String.valueOf(c.getValue().pcIndex)));
        pcCol.setMaxWidth(45);
        pcCol.setMinWidth(40);

        TableColumn<Instruction, String> instCol = new TableColumn<>("INSTRUCTION");
        instCol.setCellValueFactory(c -> new SimpleStringProperty(c.getValue().rawText));
        instCol.setMinWidth(155);
        TableColumn<Instruction, String> unitCol = new TableColumn<>("UNIT");
        unitCol.setCellValueFactory(c -> new SimpleStringProperty(c.getValue().opcode.getStationType().name()));
        unitCol.setMaxWidth(95);
        unitCol.setMinWidth(85);

        TableColumn<Instruction, String> stateCol = new TableColumn<>("STATE");
        stateCol.setCellValueFactory(c -> {
            int idx = table.getItems().indexOf(c.getValue());
            if (idx == 0) {
                return new SimpleStringProperty(currentlyStalled ? "STALLED" : "HEAD");
            }
            return new SimpleStringProperty("QUEUED");
        });
        stateCol.setMaxWidth(90);
        stateCol.setMinWidth(80);

        table.getColumns().addAll(idCol, pcCol, instCol, unitCol, stateCol);

        // Highlight the head row (cyan = ready, amber = stalled)
        table.setRowFactory(tv -> new TableRow<>() {
            @Override
            protected void updateItem(Instruction item, boolean empty) {
                super.updateItem(item, empty);
                getStyleClass().removeAll("row-head", "row-stalled");
                if (!empty && item != null && getIndex() == 0) {
                    getStyleClass().add(currentlyStalled ? "row-stalled" : "row-head");
                }
            }
        });

        getChildren().addAll(header, table);
    }

    public void refresh(List<Instruction> queuedInstructions, boolean isStalled) {
        this.currentlyStalled = isStalled;
        table.setItems(FXCollections.observableArrayList(queuedInstructions));
        table.refresh();

        if (queuedInstructions.isEmpty()) {
            badgeLabel.setText("EMPTY");
            badgeLabel.setStyle("-fx-font-size: 11px; -fx-font-weight: bold; -fx-text-fill: #9E7676;");
        } else if (isStalled) {
            badgeLabel.setText("STALLED");
            badgeLabel.setStyle("-fx-font-size: 11px; -fx-font-weight: bold; -fx-text-fill: #9E3A3A;");
        } else {
            badgeLabel.setText(queuedInstructions.size() + " QUEUED");
            badgeLabel.setStyle("-fx-font-size: 11px; -fx-font-weight: bold; -fx-text-fill: #594545;");
        }
    }
}