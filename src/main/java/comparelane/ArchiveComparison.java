package comparelane;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Enumeration;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.TreeSet;
import java.util.zip.CRC32;
import java.util.zip.CheckedInputStream;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

final class ArchiveComparison {
    private static final long MAX_EXPANDED = 4L * 1024 * 1024 * 1024;
    private static final int MAX_ENTRIES = 20_000;

    record Row(String name, boolean left, boolean right, String status) {}
    private record Member(boolean directory, String digest) {}

    static List<Row> compare(Path left, Path right) throws IOException {
        var a = inventory(left);
        var b = inventory(right);
        var names = new TreeSet<>(a.keySet());
        names.addAll(b.keySet());
        var rows = new ArrayList<Row>();
        for (String name : names) {
            Member l = a.get(name);
            Member r = b.get(name);
            String status = l == null ? "Right only" : r == null ? "Left only"
                    : l.equals(r) ? "Identical" : "Different";
            rows.add(new Row(name, l != null, r != null, status));
        }
        return rows;
    }

    private static Map<String, Member> inventory(Path path) throws IOException {
        try {
            return readArchive(path);
        } catch (IOException error) {
            throw new IOException("Could not compare " + path.getFileName() + ": " + error.getMessage(), error);
        }
    }

    private static Map<String, Member> readArchive(Path path) throws IOException {
        var members = new HashMap<String, Member>();
        var budget = new Budget();
        switch (extension(path)) {
            case "jar", "zip" -> {
                try (var zip = new ZipFile(path.toFile())) {
                    Enumeration<? extends ZipEntry> entries = zip.entries();
                    while (entries.hasMoreElements()) {
                        ZipEntry entry = entries.nextElement();
                        try (var stream = new CheckedInputStream(zip.getInputStream(entry), new CRC32())) {
                            String digest = budget.digest(stream, entry.getSize());
                            if (stream.getChecksum().getValue() != entry.getCrc()) {
                                throw new IOException("Archive member checksum failed: " + entry.getName());
                            }
                            add(members, entry.getName(), entry.isDirectory(), entry.isDirectory() ? "" : digest);
                        }
                    }
                }
            }
            case "rar", "7z" -> readWithSevenZip(path, members, budget);
            default -> throw new IOException("Unsupported archive type: " + path);
        }
        return members;
    }

    private static void readWithSevenZip(Path path, Map<String, Member> members, Budget budget)
            throws IOException {
        Path executable = Path.of(System.getenv().getOrDefault("ProgramFiles", "C:\\Program Files"),
                "7-Zip", "7z.exe");
        if (!Files.isRegularFile(executable)) {
            throw new IOException("RAR and 7z comparisons require 7-Zip in " + executable.getParent());
        }
        byte[] listing = run(List.of(executable.toString(), "l", "-slt", "-ba", "-sccUTF-8", "-p",
                "--", path.toString()), stream -> stream.readNBytes(8 * 1024 * 1024 + 1));
        if (listing.length > 8 * 1024 * 1024) {
            throw new IOException("Archive listing exceeds 8 MiB.");
        }
        String normalizedListing = new String(listing, StandardCharsets.UTF_8).replace("\r\n", "\n");
        for (String record : normalizedListing.split("\n[ \t]*\n")) {
            if (record.isBlank()) {
                continue;
            }
            var fields = new HashMap<String, String>();
            for (String line : record.split("\\R")) {
                int separator = line.indexOf(" = ");
                if (separator < 0 || fields.put(line.substring(0, separator), line.substring(separator + 3)) != null) {
                    throw new IOException("Invalid 7-Zip archive listing.");
                }
            }
            String name = fields.get("Path");
            String size = fields.get("Size");
            if (name == null || name.startsWith("@") || size == null || !size.matches("[0-9]{1,18}")) {
                throw new IOException("Archive member metadata is incomplete.");
            }
            if ("+".equals(fields.get("Encrypted"))) {
                throw new IOException("Encrypted archive members are unsupported.");
            }
            boolean directory = "+".equals(fields.get("Folder"))
                    || fields.getOrDefault("Attributes", "").startsWith("D");
            String digest = directory ? "" : run(List.of(executable.toString(), "x", "-so", "-spd",
                    "-bd", "-p", "--", path.toString(), name),
                    stream -> budget.digest(stream, Long.parseLong(size)));
            add(members, name, directory, digest);
        }
    }

    private static void add(Map<String, Member> members, String name, boolean directory, String digest)
            throws IOException {
        String normalized = name.replace('\\', '/');
        if (directory && normalized.endsWith("/")) {
            normalized = normalized.substring(0, normalized.length() - 1);
        }
        if (members.putIfAbsent(normalized, new Member(directory, digest)) != null) {
            throw new IOException("Duplicate archive member: " + normalized);
        }
        if (members.size() > MAX_ENTRIES) {
            throw new IOException("Archive contains more than 20,000 entries.");
        }
    }

    static String extension(Path path) {
        String name = path.getFileName().toString();
        int dot = name.lastIndexOf('.');
        return dot < 0 ? "" : name.substring(dot + 1).toLowerCase(java.util.Locale.ROOT);
    }

    private interface Reader<T> {
        T read(InputStream stream) throws IOException;
    }

    private static <T> T run(List<String> command, Reader<T> reader) throws IOException {
        Process process = new ProcessBuilder(command).redirectError(ProcessBuilder.Redirect.DISCARD).start();
        try (InputStream stream = process.getInputStream()) {
            process.getOutputStream().close();
            T result = reader.read(stream);
            if (process.waitFor() != 0) {
                throw new IOException("7-Zip could not read the archive. Check for corruption or encryption.");
            }
            return result;
        } catch (InterruptedException error) {
            Thread.currentThread().interrupt();
            throw new IOException("Archive comparison interrupted.", error);
        } finally {
            process.destroyForcibly();
        }
    }

    private static final class Budget {
        private long remaining = MAX_EXPANDED;

        String digest(InputStream stream, long expected) throws IOException {
            MessageDigest digest;
            try {
                digest = MessageDigest.getInstance("SHA-256");
            } catch (NoSuchAlgorithmException error) {
                throw new IllegalStateException(error);
            }
            byte[] buffer = new byte[32 * 1024];
            long total = 0;
            int count;
            while ((count = stream.read(buffer)) != -1) {
                remaining -= count;
                total += count;
                if (remaining < 0 || total > expected) {
                    throw new IOException("Archive exceeded its declared size or the 4 GiB comparison limit.");
                }
                digest.update(buffer, 0, count);
            }
            if (total != expected) {
                throw new IOException("Archive member size does not match its metadata.");
            }
            return HexFormat.of().formatHex(digest.digest());
        }
    }
}
