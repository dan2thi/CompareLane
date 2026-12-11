package comparelane;

import java.io.IOException;
import java.io.Writer;
import java.nio.file.Path;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.encryption.InvalidPasswordException;
import org.apache.pdfbox.text.PDFTextStripper;

final class PdfComparison {
    static TextComparison.Result compare(Path left, Path right) throws IOException {
        return TextComparison.compareExtractedText(extract(left), extract(right));
    }

    private static String extract(Path path) throws IOException {
        String text;
        try (var document = Loader.loadPDF(path.toFile())) {
            var output = new StringBuilder();
            try (var writer = new Writer() {
                @Override
                public void write(char[] data, int offset, int size) throws IOException {
                    if (size > 2 * 1024 * 1024 - output.length()) {
                        throw new IOException("Extracted PDF text exceeds the 2 Mi character limit.");
                    }
                    output.append(data, offset, size);
                }

                @Override
                public void flush() {}

                @Override
                public void close() {}
            }) {
                var stripper = new PDFTextStripper();
                stripper.setSortByPosition(true);
                stripper.setLineSeparator("\n");
                stripper.writeText(document, writer);
            }
            text = output.toString();
        } catch (InvalidPasswordException error) {
            throw new IOException("Password-protected PDF: " + path.getFileName(), error);
        } catch (IOException error) {
            throw new IOException("Could not read PDF " + path.getFileName() + ": " + error.getMessage(), error);
        }
        if (text.isBlank()) {
            throw new IOException("No selectable text found in " + path.getFileName()
                    + ". Image-only PDFs require OCR.");
        }
        return text;
    }
}
