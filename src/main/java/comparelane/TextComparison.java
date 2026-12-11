package comparelane;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

final class TextComparison {
    private static final int MAX_BYTES = 2 * 1024 * 1024;
    private static final int MAX_LINES = 30_000;
    private static final long MAX_MATRIX_CELLS = 4_000_000;

    record Line(int number, String text, String ending) {
        boolean matches(Line other) {
            return text.equals(other.text) && ending.equals(other.ending);
        }
    }

    record Row(Line left, Line right, boolean same) {}
    record Result(List<Row> rows, boolean aligned) {}

    static Result compare(Path left, Path right) throws IOException {
        return compare(read(left), read(right));
    }

    static Result compareExtractedText(String left, String right) throws IOException {
        return compare(lines(left), lines(right));
    }

    private static Result compare(List<Line> a, List<Line> b) {
        int start = 0;
        int endA = a.size();
        int endB = b.size();
        while (start < endA && start < endB && a.get(start).matches(b.get(start))) {
            start++;
        }
        while (endA > start && endB > start && a.get(endA - 1).matches(b.get(endB - 1))) {
            endA--;
            endB--;
        }

        var rows = new ArrayList<Row>();
        for (int i = 0; i < start; i++) {
            rows.add(new Row(a.get(i), b.get(i), true));
        }
        int sizeA = endA - start;
        int sizeB = endB - start;
        boolean aligned = (long) (sizeA + 1) * (sizeB + 1) <= MAX_MATRIX_CELLS;
        if (aligned && sizeA > 0 && sizeB > 0) {
            align(rows, a.subList(start, endA), b.subList(start, endB));
        } else {
            appendBlock(rows, a, start, endA, b, start, endB);
        }
        for (int i = endA, j = endB; i < a.size(); i++, j++) {
            rows.add(new Row(a.get(i), b.get(j), true));
        }
        return new Result(rows, aligned);
    }

    private static void align(List<Row> rows, List<Line> a, List<Line> b) {
        int[][] lengths = new int[a.size() + 1][b.size() + 1];
        for (int i = a.size() - 1; i >= 0; i--) {
            for (int j = b.size() - 1; j >= 0; j--) {
                lengths[i][j] = a.get(i).matches(b.get(j)) ? 1 + lengths[i + 1][j + 1]
                        : Math.max(lengths[i + 1][j], lengths[i][j + 1]);
            }
        }
        int i = 0;
        int j = 0;
        int blockA = 0;
        int blockB = 0;
        while (i < a.size() && j < b.size()) {
            if (a.get(i).matches(b.get(j))) {
                appendBlock(rows, a, blockA, i, b, blockB, j);
                rows.add(new Row(a.get(i++), b.get(j++), true));
                blockA = i;
                blockB = j;
            } else if (lengths[i + 1][j] >= lengths[i][j + 1]) {
                i++;
            } else {
                j++;
            }
        }
        appendBlock(rows, a, blockA, a.size(), b, blockB, b.size());
    }

    private static void appendBlock(List<Row> rows, List<Line> a, int startA, int endA,
                                    List<Line> b, int startB, int endB) {
        while (startA < endA || startB < endB) {
            Line left = startA < endA ? a.get(startA++) : null;
            Line right = startB < endB ? b.get(startB++) : null;
            rows.add(new Row(left, right, left != null && right != null && left.matches(right)));
        }
    }

    private static List<Line> read(Path path) throws IOException {
        byte[] bytes;
        try (var stream = Files.newInputStream(path)) {
            bytes = stream.readNBytes(MAX_BYTES + 1);
        }
        if (bytes.length > MAX_BYTES) {
            throw new IOException("Text preview supports files up to 2 MiB: " + path);
        }
        int offset = bytes.length >= 3 && bytes[0] == (byte) 0xef && bytes[1] == (byte) 0xbb
                && bytes[2] == (byte) 0xbf ? 3 : 0;
        String text;
        try {
            text = StandardCharsets.UTF_8.newDecoder()
                    .decode(ByteBuffer.wrap(bytes, offset, bytes.length - offset)).toString();
        } catch (java.nio.charset.CharacterCodingException error) {
            throw new IOException("The file is not valid UTF-8: " + path, error);
        }
        if (text.indexOf(0) >= 0) {
            throw new IOException("The file contains binary data: " + path);
        }
        return lines(text);
    }

    private static List<Line> lines(String text) throws IOException {
        var lines = new ArrayList<Line>();
        int start = 0;
        for (int i = 0; i < text.length();) {
            char character = text.charAt(i);
            if (character != '\r' && character != '\n') {
                i++;
                continue;
            }
            int end = i + 1;
            if (character == '\r' && end < text.length() && text.charAt(end) == '\n') {
                end++;
            }
            lines.add(new Line(lines.size() + 1, text.substring(start, i), text.substring(i, end)));
            start = end;
            i = end;
        }
        if (start < text.length()) {
            lines.add(new Line(lines.size() + 1, text.substring(start), ""));
        }
        if (lines.size() > MAX_LINES) {
            throw new IOException("Text preview supports up to 30,000 lines per file.");
        }
        return lines;
    }
}
