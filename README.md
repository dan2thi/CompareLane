# Compare Lane

A read-only Windows desktop app for comparing local folders and text files. It uses Java 21, Maven and JavaFX.

## Run on Windows

With JDK 21 or newer and Maven on your PATH, run this from the project folder.

```powershell
mvn javafx:run
```

Maven resolves the pinned JavaFX dependency and build plugins on the first run. The interface uses a small local stylesheet.

## Compare folders and files

1. Drop one file or folder onto either side, or select it from the **Browse** menu for that side. Comparison starts when both sides contain compatible items. You can also enter paths and press Enter or select **Compare folders** for two folders.
2. The table aligns entries by relative path. Matching files are compared byte for byte. A folder's status reflects changes and scan errors beneath it. Symbolic links are compared by target path and are not followed during directory traversal.
3. Select a matched file pair and choose **Compare selected files**, double-click the row, or press Enter. You can also choose **Compare two files…** to select a pair directly.

File comparisons open in separate tabs. Drop a replacement file onto either side of a results tab to compare it against the other file.

## File comparison

- Text files open in one scrolling table, with matching lines aligned and blanks for insertions or deletions. Hover over text to see its line ending.
- PDFs use PDFBox to compare selectable text. Formatting, images, and OCR are outside this comparison.
- JAR, ZIP, RAR, and 7z archives align member paths and compare uncompressed file contents by SHA-256 without extracting members to disk. RAR and 7z require the separately installed `%ProgramFiles%\7-Zip\7z.exe`. Encrypted archives and duplicate member paths report an error. Archive limits are 20,000 entries and 4 GiB of expanded data per archive.

Text preview accepts UTF-8 (including a UTF-8 BOM), up to 2 MiB and 30,000 lines per file. Folder comparison still checks larger and binary files. Very large changed text regions display in line order with a notice.

## Optional REA tooling

REA is independent of the app. To configure it manually, follow the [official REA setup guide](https://rea.tools/) from a trusted folder outside this workspace. The [REA repository](https://github.com/morluto/rea#get-started) documents the `npx rea-agents setup` entry point and restarting your agent after setup.
