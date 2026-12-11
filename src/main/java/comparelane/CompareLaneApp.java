package comparelane;

import java.io.File;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Set;
import java.util.concurrent.Callable;
import java.util.function.BiConsumer;
import java.util.function.Consumer;
import java.util.function.Function;

import javafx.application.Application;
import javafx.beans.property.ReadOnlyStringWrapper;
import javafx.concurrent.Task;

import javafx.scene.Node;
import javafx.scene.Scene;
import javafx.scene.control.Alert;
import javafx.scene.control.Button;
import javafx.scene.control.Label;
import javafx.scene.control.MenuButton;
import javafx.scene.control.MenuItem;
import javafx.scene.control.Tab;
import javafx.scene.control.TabPane;
import javafx.scene.control.TableCell;
import javafx.scene.control.TableColumn;
import javafx.scene.control.TableRow;
import javafx.scene.control.TableView;
import javafx.scene.control.TextField;
import javafx.scene.control.Tooltip;
import javafx.scene.input.DragEvent;
import javafx.scene.input.KeyCode;
import javafx.scene.input.TransferMode;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.VBox;
import javafx.stage.DirectoryChooser;
import javafx.stage.FileChooser;

import javafx.stage.Stage;

public final class CompareLaneApp extends Application {
    private static final Set<String> ARCHIVES = Set.of("jar", "zip", "rar", "7z");
    private final TextField leftPath = new TextField();
    private final TextField rightPath = new TextField();
    private final TableView<FolderComparison.Row> folders = table();
    private final Label status = new Label("Drop a file or folder into either side to begin.");
    private final Button compare = new Button("Compare folders");
    private final Button open = new Button("Compare selected files");
    private final Button compareFiles = new Button("Compare two files…");
    private final TabPane sessions = new TabPane();
    private final Tab folderSession = new Tab("Folders");
    private Stage stage;

    @Override
    public void start(Stage primaryStage) {
        stage = primaryStage;
        stage.setTitle("Compare Lane");
        Label title = new Label("Compare Lane");
        title.getStyleClass().add("app-title");

        folders.getColumns().add(column("Left entry", 270, row -> entryLabel(row, row.left())));
        folders.getColumns().add(column("Status", 145, row -> row.status().label));
        folders.getColumns().add(column("Right entry", 270, row -> entryLabel(row, row.right())));
        folders.setPlaceholder(new Label("No entries to display"));
        folders.setRowFactory(table -> new TableRow<>() {
            {
                setOnMouseClicked(event -> {
                    if (event.getClickCount() == 2 && !isEmpty()) {
                        openSelected();
                    }
                });
            }

            @Override
            protected void updateItem(FolderComparison.Row row, boolean empty) {
                super.updateItem(row, empty);
                styleRow(this, empty || row == null ? "" : switch (row.status()) {
                    case IDENTICAL -> "";
                    case DIFFERENT -> "different";
                    case LEFT_ONLY, RIGHT_ONLY -> "missing";
                    case ERROR -> "error";
                });
                setTooltip(empty || row == null || row.detail().isEmpty()
                        ? null : new Tooltip(row.detail()));
            }
        });
        folders.getSelectionModel().selectedItemProperty().addListener((observable, old, row) ->
                open.setDisable(row == null || !row.canOpen() || compare.isDisabled()));
        folders.setOnKeyPressed(event -> {
            if (event.getCode() == KeyCode.ENTER) {
                openSelected();
            }
        });

        compare.getStyleClass().add("primary");
        compare.setOnAction(event -> compareFolders());
        leftPath.setOnAction(event -> compareInputs());
        rightPath.setOnAction(event -> compareInputs());
        leftPath.textProperty().addListener((observable, previous, current) -> clearFolderResults());
        rightPath.textProperty().addListener((observable, previous, current) -> clearFolderResults());
        acceptDrop(folders, event -> columnSide(folders, event, 1, 2), this::dropInput);
        open.setDisable(true);
        open.setOnAction(event -> openSelected());
        compareFiles.setOnAction(event -> chooseFiles());

        VBox content = comparisonPane(new HBox(8, compare, open, compareFiles),
                paired(sideInput("Left", leftPath, true), sideInput("Right", rightPath, false)),
                folders, status);
        folderSession.setClosable(false);
        folderSession.setContent(content);
        sessions.getTabs().add(folderSession);
        sessions.setTabClosingPolicy(TabPane.TabClosingPolicy.ALL_TABS);
        VBox root = new VBox(title, sessions);
        VBox.setVgrow(sessions, Priority.ALWAYS);
        stage.setScene(scene(root, 1100, 720));
        stage.setMinWidth(690);
        stage.setMinHeight(390);
        stage.show();
    }

    private VBox sideInput(String name, TextField field, boolean left) {
        Label label = new Label(name);
        label.setLabelFor(field);
        field.setPromptText("Drop a file or folder, or enter a path");
        MenuItem browseFile = new MenuItem("File…");
        browseFile.setOnAction(event -> {
            FileChooser chooser = new FileChooser();
            chooser.setTitle("Select " + name + " file");
            File selected = chooser.showOpenDialog(stage);
            if (selected != null) {
                dropInput(left, selected.toPath());
            }
        });
        MenuItem browseFolder = new MenuItem("Folder…");
        MenuButton browse = new MenuButton("Browse", null, browseFile, browseFolder);
        browse.setAccessibleText("Browse for " + name.toLowerCase(java.util.Locale.ROOT));
        browseFolder.setOnAction(event -> {
            DirectoryChooser chooser = new DirectoryChooser();
            chooser.setTitle("Select " + name + " folder");
            File selected = chooser.showDialog(stage);
            if (selected != null) {
                dropInput(left, selected.toPath());
            }
        });
        HBox.setHgrow(field, Priority.ALWAYS);
        VBox group = new VBox(5, label, new HBox(8, field, browse));
        group.getStyleClass().add("side-card");
        HBox.setHgrow(group, Priority.ALWAYS);
        group.disableProperty().bind(compare.disableProperty());
        acceptDrop(group, event -> left, this::dropInput);
        return group;
    }

    private void clearFolderResults() {
        if (!folders.getItems().isEmpty()) {
            folders.getItems().clear();
            status.setText("Inputs changed. Compare again to refresh the results.");
        }
    }

    private void acceptDrop(Node target, Function<DragEvent, Boolean> side,
                            BiConsumer<Boolean, Path> onDrop) {
        target.addEventFilter(DragEvent.DRAG_OVER, event -> {
            if (!compare.isDisabled() && event.getDragboard().hasFiles()
                    && event.getDragboard().getFiles().size() == 1 && side.apply(event) != null) {
                event.acceptTransferModes(TransferMode.COPY);
                event.consume();
            }
        });
        target.addEventFilter(DragEvent.DRAG_DROPPED, event -> {
            Boolean left = side.apply(event);
            if (!compare.isDisabled() && left != null && event.getDragboard().hasFiles()
                    && event.getDragboard().getFiles().size() == 1) {
                onDrop.accept(left, event.getDragboard().getFiles().getFirst().toPath());
                event.setDropCompleted(true);
                event.consume();
            }
        });
    }

    private static Boolean columnSide(TableView<?> table, DragEvent event, int leftColumns, int rightStart) {
        for (Node node = event.getPickResult().getIntersectedNode(); node != null && node != table;
             node = node.getParent()) {
            if (node instanceof TableCell<?, ?> cell) {
                int index = table.getVisibleLeafColumns().indexOf(cell.getTableColumn());
                if (index >= 0) {
                    return index < leftColumns ? Boolean.TRUE : index >= rightStart ? Boolean.FALSE : null;
                }
            }
        }
        // Rows and placeholders may have no individual cells under the pointer.
        return table.sceneToLocal(event.getSceneX(), event.getSceneY()).getX() < table.getWidth() / 2;
    }

    void dropInput(boolean left, Path path) {
        if (!Files.isRegularFile(path) && !Files.isDirectory(path)) {
            status.setText("Choose an existing file or folder.");
            return;
        }
        TextField opposite = left ? rightPath : leftPath;
        FolderComparison.Row selected = folders.getSelectionModel().getSelectedItem();
        if (Files.isRegularFile(path) && selected != null) {
            FolderComparison.Entry entry = left ? selected.right() : selected.left();
            if (entry != null && entry.kind() == FolderComparison.Kind.FILE) {
                opposite.setText(entry.path().toString());
            }
        }
        (left ? leftPath : rightPath).setText(path.toAbsolutePath().toString());
        compareInputs();
    }

    private void compareInputs() {
        if (compare.isDisabled()) {
            return;
        }
        if (leftPath.getText().isBlank() || rightPath.getText().isBlank()) {
            status.setText(leftPath.getText().isBlank()
                    ? "Choose or drop an item on the left." : "Choose or drop an item on the right.");
            return;
        }
        Path left;
        Path right;
        try {
            left = inputPath(leftPath.getText());
            right = inputPath(rightPath.getText());
        } catch (IllegalArgumentException error) {
            status.setText("Enter a valid path on each side.");
            return;
        }
        if (Files.isDirectory(left) && Files.isDirectory(right)) {
            compareFolders(left, right);
        } else if (Files.isRegularFile(left) && Files.isRegularFile(right)) {
            comparePair(left, right);
        } else if (!Files.exists(left) || !Files.exists(right)) {
            status.setText("Choose an existing item on each side.");
        } else {
            status.setText("Choose two folders or two files of compatible types.");
        }
    }

    private void compareFolders() {
        Path left;
        Path right;
        try {
            left = inputPath(leftPath.getText());
            right = inputPath(rightPath.getText());
        } catch (IllegalArgumentException error) {
            showError("Select two folders", error);
            return;
        }
        compareFolders(left, right);
    }

    private void compareFolders(Path left, Path right) {
        folders.getItems().clear();
        runComparison("Comparing folders…", "Folder comparison failed",
                () -> FolderComparison.compare(left, right), rows -> {
                    folders.getItems().setAll(rows);
                    long identical = rows.stream().filter(row ->
                            row.status() == FolderComparison.Status.IDENTICAL).count();
                    long errors = rows.stream().filter(row ->
                            row.status() == FolderComparison.Status.ERROR).count();
                    status.setText("%d entries  ·  %d identical  ·  %d different or missing  ·  %d errors"
                            .formatted(rows.size(), identical, rows.size() - identical - errors, errors));
                });
    }

    private static Path inputPath(String value) {
        if (value.isBlank()) {
            throw new IllegalArgumentException("Enter a path for both folders.");
        }
        return Path.of(value.strip()).toAbsolutePath();
    }

    private void openSelected() {
        FolderComparison.Row row = folders.getSelectionModel().getSelectedItem();
        if (row == null || !row.canOpen() || compare.isDisabled()) {
            return;
        }
        comparePair(row.left().path(), row.right().path());
    }

    private void chooseFiles() {
        FileChooser chooser = new FileChooser();
        chooser.setTitle("Select the left file");
        File left = chooser.showOpenDialog(stage);
        if (left == null) {
            return;
        }
        chooser.setInitialDirectory(left.getParentFile());
        chooser.setTitle("Select the right file");
        File right = chooser.showOpenDialog(stage);
        if (right != null) {
            leftPath.setText(left.getAbsolutePath());
            rightPath.setText(right.getAbsolutePath());
            compareInputs();
        }
    }

    private void comparePair(Path left, Path right) {
        comparePair(left, right, null, status);
    }

    private void comparePair(Path left, Path right, Tab replacement, Label feedback) {
        String previousStatus = status.getText();
        String a = ArchiveComparison.extension(left);
        String b = ArchiveComparison.extension(right);
        boolean archive = ARCHIVES.contains(a) && ARCHIVES.contains(b);
        boolean pdf = a.equals("pdf") && b.equals("pdf");
        if ((!archive && (ARCHIVES.contains(a) || ARCHIVES.contains(b)))
                || (!pdf && (a.equals("pdf") || b.equals("pdf")))) {
            feedback.setText("Choose two text files, two PDFs, or two archives.");
            return;
        }
        if (archive) {
            runComparison("Comparing archives…", "Archive comparison failed",
                    () -> ArchiveComparison.compare(left, right), rows -> {
                        status.setText(previousStatus);
                        showArchive(left, right, rows, replacement);
                    });
            return;
        }
        runComparison(pdf ? "Comparing PDF text…" : "Comparing text…", "File comparison failed",
                () -> pdf ? PdfComparison.compare(left, right) : TextComparison.compare(left, right), result -> {
                    status.setText(previousStatus);
                    showText(left, right, result, pdf ? "PDF text comparison" : "Text comparison", replacement);
                });
    }

    private void showArchive(Path left, Path right, List<ArchiveComparison.Row> rows, Tab replacement) {
        TableView<ArchiveComparison.Row> entries = table();
        entries.getColumns().add(column(left.getFileName().toString(), 350, row -> row.left() ? row.name() : ""));
        entries.getColumns().add(column("Status", 140, ArchiveComparison.Row::status));
        entries.getColumns().add(column(right.getFileName().toString(), 350, row -> row.right() ? row.name() : ""));
        entries.getItems().setAll(rows);
        entries.setPlaceholder(new Label("Both archives are empty"));
        entries.setRowFactory(table -> new TableRow<>() {
            @Override
            protected void updateItem(ArchiveComparison.Row row, boolean empty) {
                super.updateItem(row, empty);
                styleRow(this, empty || row == null ? "" : switch (row.status()) {
                    case "Different" -> "different";
                    case "Left only", "Right only" -> "missing";
                    default -> "";
                });
            }
        });
        long changed = rows.stream().filter(row -> !row.status().equals("Identical")).count();
        preview("Archives", entries, left, right, 1, 2, new HBox(),
                new Label("%d members  ·  %d identical  ·  %d different or missing"
                        .formatted(rows.size(), rows.size() - changed, changed)), replacement);
    }

    private <T> void runComparison(String progress, String failure, Callable<T> work, Consumer<T> finished) {
        String previousStatus = status.getText();
        compare.setDisable(true);
        open.setDisable(true);
        compareFiles.setDisable(true);
        status.setText(progress);
        Task<T> task = new Task<>() {
            @Override
            protected T call() throws Exception {
                return work.call();
            }
        };
        task.setOnSucceeded(event -> {
            enableActions();
            finished.accept(task.getValue());
        });
        task.setOnFailed(event -> {
            enableActions();
            status.setText(failure.equals("Folder comparison failed") ? failure : previousStatus);
            showError(failure, task.getException());
        });
        Thread.ofVirtual().start(task);
    }

    private void enableActions() {
        compare.setDisable(false);
        compareFiles.setDisable(false);
        FolderComparison.Row row = folders.getSelectionModel().getSelectedItem();
        open.setDisable(row == null || !row.canOpen());
    }

    private void showText(Path left, Path right, TextComparison.Result diff, String titleText, Tab replacement) {
        TableView<TextComparison.Row> lines = table();
        lines.getStyleClass().add("line-table");
        lines.setFixedCellSize(27);
        addLineColumns(lines, "Left", left, TextComparison.Row::left);
        addLineColumns(lines, "Right", right, TextComparison.Row::right);
        lines.setPlaceholder(new Label("Both files have no text lines"));
        lines.setRowFactory(table -> new TableRow<>() {
            @Override
            protected void updateItem(TextComparison.Row row, boolean empty) {
                super.updateItem(row, empty);
                styleRow(this, empty || row == null || row.same() ? "" : "different");
            }
        });
        List<TextComparison.Row> rows = diff.rows();
        lines.getItems().setAll(rows);
        long changes = rows.stream().filter(row -> !row.same()).count();
        String summary = changes == 0 ? "No line differences" : changes + " differing rows";
        if (!diff.aligned()) {
            summary += "  ·  Large changed block shown in line order";
        }
        Button previous = new Button("Previous difference");
        Button next = new Button("Next difference");
        previous.setDisable(changes == 0);
        next.setDisable(changes == 0);
        previous.setOnAction(event -> moveToDifference(lines, -1));
        next.setOnAction(event -> moveToDifference(lines, 1));
        preview(titleText, lines, left, right, 2, 2, new HBox(8, previous, next), new Label(summary), replacement);
    }

    private static void moveToDifference(TableView<TextComparison.Row> lines, int direction) {
        int count = lines.getItems().size();
        int selected = lines.getSelectionModel().getSelectedIndex();
        int start = selected < 0 && direction < 0 ? count : selected;
        for (int step = 1; step <= count; step++) {
            int index = Math.floorMod(start + step * direction, count);
            if (!lines.getItems().get(index).same()) {
                lines.getSelectionModel().clearAndSelect(index);
                lines.scrollTo(index);
                return;
            }
        }
    }

    private void preview(String title, TableView<?> table, Path left, Path right,
                         int leftColumns, int rightStart, HBox toolbar, Label summary, Tab replacement) {
        Tab session = new Tab(title);
        session.setTooltip(new Tooltip(left.getFileName() + " ↔ " + right.getFileName()));

        BiConsumer<Boolean, Path> replace = (leftSide, path) -> {
            if (!Files.isRegularFile(path) && !Files.isDirectory(path)) {
                summary.setText("Choose an existing file or folder.");
                return;
            }
            if (Files.isRegularFile(path)) {
                comparePair(leftSide ? path : left, leftSide ? right : path, session, summary);
                return;
            }
            sessions.getTabs().remove(session);
            sessions.getSelectionModel().select(folderSession);
            leftPath.setText(left.toString());
            rightPath.setText(right.toString());
            dropInput(leftSide, path);
        };
        VBox leftHeader = resultSide("Left", left);
        VBox rightHeader = resultSide("Right", right);
        acceptDrop(leftHeader, event -> true, replace);
        acceptDrop(rightHeader, event -> false, replace);
        acceptDrop(table, event -> columnSide(table, event, leftColumns, rightStart), replace);
        session.setContent(comparisonPane(toolbar, paired(leftHeader, rightHeader), table, summary));
        int index = sessions.getTabs().indexOf(replacement);
        if (index >= 0) {
            sessions.getTabs().set(index, session);
        } else {
            sessions.getTabs().add(session);
        }
        sessions.getSelectionModel().select(session);
    }

    private static VBox resultSide(String side, Path path) {
        Label caption = new Label(side);
        Label name = new Label(path.toString());
        name.setMaxWidth(Double.MAX_VALUE);
        name.setTooltip(new Tooltip(path.toString()));
        name.getStyleClass().add("result-path");
        VBox card = new VBox(5, caption, name);
        card.getStyleClass().add("side-card");
        return card;
    }

    private static HBox paired(VBox left, VBox right) {
        left.setPrefWidth(0);
        right.setPrefWidth(0);
        HBox.setHgrow(left, Priority.ALWAYS);
        HBox.setHgrow(right, Priority.ALWAYS);
        return new HBox(8, left, right);
    }

    private static VBox comparisonPane(HBox toolbar, HBox paths, TableView<?> table, Label summary) {
        VBox content = new VBox(8);
        content.getStyleClass().add("comparison-pane");
        toolbar.getStyleClass().add("comparison-toolbar");
        if (!toolbar.getChildren().isEmpty()) {
            content.getChildren().add(toolbar);
        }
        summary.getStyleClass().add("comparison-status");
        summary.setMaxWidth(Double.MAX_VALUE);
        content.getChildren().addAll(paths, table, summary);
        VBox.setVgrow(table, Priority.ALWAYS);
        return content;
    }


    private static void addLineColumns(TableView<TextComparison.Row> table, String name, Path path,
                                       Function<TextComparison.Row, TextComparison.Line> side) {
        TableColumn<TextComparison.Row, String> group = new TableColumn<>(name + "   ·   " + path);
        var numbers = column("Line", 55, (TextComparison.Row row) -> {
            TextComparison.Line line = side.apply(row);
            return line == null ? "" : Integer.toString(line.number());
        });
        numbers.setMaxWidth(72);
        var contents = column("Text", 400, (TextComparison.Row row) -> {
            TextComparison.Line line = side.apply(row);
            return line == null ? "" : line.text();
        });
        contents.setCellFactory(col -> new TableCell<>() {
            @Override
            protected void updateItem(String value, boolean empty) {
                super.updateItem(value, empty);
                setText(empty ? null : value);
                TextComparison.Row row = empty ? null : getTableRow().getItem();
                TextComparison.Line line = row == null ? null : side.apply(row);
                setTooltip(line == null ? null : new Tooltip(line.text() + "\n[" + switch (line.ending()) {
                    case "\r\n" -> "CRLF";
                    case "\r" -> "CR";
                    case "\n" -> "LF";
                    default -> "no line ending";
                } + "]"));
            }
        });
        group.getColumns().add(numbers);
        group.getColumns().add(contents);
        table.getColumns().add(group);
    }

    private static String entryLabel(FolderComparison.Row row, FolderComparison.Entry entry) {
        if (entry == null) {
            return "";
        }
        return row.relative() + switch (entry.kind()) {
            case FOLDER -> "/";
            case LINK -> "  [link]";
            case UNSUPPORTED -> "  [special]";
            default -> "";
        };
    }

    private static void styleRow(TableRow<?> row, String style) {
        row.getStyleClass().removeAll("different", "missing", "error");
        if (!style.isEmpty()) {
            row.getStyleClass().add(style);
        }
    }

    private static <T> TableView<T> table() {
        var table = new TableView<T>();
        table.setColumnResizePolicy(TableView.CONSTRAINED_RESIZE_POLICY_FLEX_LAST_COLUMN);
        return table;
    }

    private static <T> TableColumn<T, String> column(String title, int width, Function<T, String> value) {
        var column = new TableColumn<T, String>(title);
        column.setPrefWidth(width);
        column.setSortable(false);
        column.setCellValueFactory(cell -> new ReadOnlyStringWrapper(value.apply(cell.getValue())));
        return column;
    }

    private static Scene scene(VBox root, double width, double height) {

        Scene scene = new Scene(root, width, height);
        scene.getStylesheets().add(CompareLaneApp.class.getResource("/compare.css").toExternalForm());
        return scene;
    }

    private void showError(String title, Throwable error) {
        Alert alert = new Alert(Alert.AlertType.ERROR);
        alert.initOwner(stage);
        alert.setTitle("Compare Lane");
        alert.setHeaderText(title);
        alert.setContentText(error.getMessage());
        alert.showAndWait();
    }

    public static void main(String[] args) {
        launch(args);
    }
}
