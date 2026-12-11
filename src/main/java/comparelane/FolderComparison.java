package comparelane;

import java.io.IOException;
import java.nio.file.FileVisitResult;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.SimpleFileVisitor;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeSet;

final class FolderComparison {
    enum Kind { FOLDER, FILE, LINK, UNSUPPORTED, UNREADABLE }

    enum Status {
        IDENTICAL("Identical"), DIFFERENT("Different"), LEFT_ONLY("Left only"),
        RIGHT_ONLY("Right only"), ERROR("Could not compare");

        final String label;

        Status(String label) {
            this.label = label;
        }
    }

    record Entry(Path path, Kind kind, String error) {}

    record Row(Path relative, Entry left, Entry right, Status status, String detail) {
        boolean canOpen() {
            return left != null && right != null
                    && left.kind == Kind.FILE && right.kind == Kind.FILE;
        }
    }

    static List<Row> compare(Path leftRoot, Path rightRoot) throws IOException {
        Map<Path, Entry> left = scan(leftRoot);
        Map<Path, Entry> right = scan(rightRoot);
        var paths = new TreeSet<Path>();
        paths.addAll(left.keySet());
        paths.addAll(right.keySet());
        var rows = new ArrayList<Row>();
        var descendants = new HashMap<Path, Status>();
        for (Path path : paths.descendingSet()) {
            Row row = compareEntry(path, left.get(path), right.get(path));
            Status child = descendants.get(path);
            if (child != null && (row.status == Status.IDENTICAL || child == Status.ERROR)) {
                row = new Row(path, row.left, row.right, child,
                        child == Status.ERROR ? "A descendant could not be compared" : "");
            }
            rows.add(row);
            if (row.status != Status.IDENTICAL && path.getParent() != null) {
                Status affected = row.status == Status.ERROR ? Status.ERROR : Status.DIFFERENT;
                descendants.merge(path.getParent(), affected,
                        (a, b) -> a == Status.ERROR ? a : b);
            }
        }
        return rows.reversed();
    }

    private static Map<Path, Entry> scan(Path root) throws IOException {
        var entries = new HashMap<Path, Entry>();
        Files.walkFileTree(root, new SimpleFileVisitor<>() {
            @Override
            public FileVisitResult preVisitDirectory(Path directory, BasicFileAttributes attributes) {
                if (!directory.equals(root)) {
                    entries.put(root.relativize(directory), new Entry(directory, Kind.FOLDER, ""));
                }
                return FileVisitResult.CONTINUE;
            }

            @Override
            public FileVisitResult visitFile(Path file, BasicFileAttributes attributes) throws IOException {
                if (file.equals(root)) {
                    throw new IOException("Select a directory: " + root);
                }
                Kind kind = attributes.isSymbolicLink() ? Kind.LINK
                        : attributes.isRegularFile() ? Kind.FILE : Kind.UNSUPPORTED;
                entries.put(root.relativize(file), new Entry(file, kind, ""));
                return FileVisitResult.CONTINUE;
            }

            @Override
            public FileVisitResult visitFileFailed(Path file, IOException error) throws IOException {
                return recordFailure(file, error);
            }

            @Override
            public FileVisitResult postVisitDirectory(Path directory, IOException error) throws IOException {
                return error == null ? FileVisitResult.CONTINUE : recordFailure(directory, error);
            }

            private FileVisitResult recordFailure(Path path, IOException error) throws IOException {
                if (path.equals(root)) {
                    throw error;
                }
                entries.put(root.relativize(path), new Entry(path, Kind.UNREADABLE, error.toString()));
                return FileVisitResult.CONTINUE;
            }
        });
        return entries;
    }

    private static Row compareEntry(Path path, Entry left, Entry right) {
        if (left != null && left.kind == Kind.UNREADABLE) {
            return new Row(path, left, right, Status.ERROR, left.error);
        }
        if (right != null && right.kind == Kind.UNREADABLE) {
            return new Row(path, left, right, Status.ERROR, right.error);
        }
        if (left == null || right == null) {
            return new Row(path, left, right, left == null ? Status.RIGHT_ONLY : Status.LEFT_ONLY, "");
        }
        if (left.kind != right.kind) {
            return new Row(path, left, right, Status.DIFFERENT, "Entry types differ");
        }
        try {
            boolean identical = switch (left.kind) {
                case FOLDER -> true;
                case FILE -> Files.mismatch(left.path, right.path) == -1;
                case LINK -> Files.readSymbolicLink(left.path).equals(Files.readSymbolicLink(right.path));
                default -> throw new IOException("Unsupported entry type");
            };
            return new Row(path, left, right, identical ? Status.IDENTICAL : Status.DIFFERENT, "");
        } catch (IOException error) {
            return new Row(path, left, right, Status.ERROR, error.toString());
        }
    }
}
