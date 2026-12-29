package swatprobe;

import java.io.ByteArrayInputStream;
import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.util.zip.ZipEntry;

import org.zeroturnaround.zip.ZipException;
import org.zeroturnaround.zip.ZipUtil;

/** VUL4J-79 (CVE-2018-1002201, CWE-22): zt-zip's unpack callbacks write an entry to
 *  new File(outputDir, name) without checking that it stays inside outputDir (zip slip).
 *  Input: the zip entry's name, given to ZipUtil.BackslashUnpacker.process (the public callback of the
 *  PoV's testUnwrapDoesntLeaveTarget) as new ZipEntry(name) with an empty stream; no zip is built.
 *  Seed (rule S1): good.txt, the benign entry of the PoV's zip-malicious-traversal.zip
 *  (DirectoryTraversalMaliciousTest). Oracle: Oracle.contained: process returned normally for a name
 *  that resolves outside outputDir into PWN. */
public class Drive79Oracle {
    /** The extraction directory, canonical, under a private temp directory (deleted in main). */
    static File outputDir;

    public static void main(String[] args) throws IOException {
        String input = args.length > 0 ? args[0] : "good.txt";
        File root = Files.createTempDirectory("swatprobe79").toFile().getCanonicalFile();
        outputDir = new File(root, "dest");
        outputDir.mkdir();
        // What the extraction may create outside root: the resolved entry and the missing directories
        // above it, up to the first ancestor that exists now (only these are removed afterwards).
        File target = null, existing = null;
        try {
            target = new File(outputDir, input.replace('\\', '/')).getCanonicalFile();
            existing = target;
            while (existing != null && !existing.exists()) {
                existing = existing.getParentFile();
            }
        } catch (IOException e) { /* invalid path: nothing to clean up */ }
        try { drive(input); }
        catch (AssertionError e) { /* reported by the marker */ }
        catch (ZipException e) { /* rejected (the fixed version's guard): no violation */ }
        catch (IllegalArgumentException e) { /* ZipEntry: name too long */ }
        finally {
            for (File f = target; f != null && existing != null && !f.equals(existing); f = f.getParentFile()) {
                f.delete(); // created by this run; a directory only goes when empty
            }
            delete(root);
        }
    }

    public static void drive(String name) throws IOException {
        new ZipUtil.BackslashUnpacker(outputDir).process(new ByteArrayInputStream(new byte[0]), new ZipEntry(name));
        Oracle.contained(true, name);
    }

    static void delete(File f) {
        File[] children = f.isDirectory() ? f.listFiles() : null;
        if (children != null) {
            for (int i = 0; i < children.length; i++) {
                delete(children[i]);
            }
        }
        f.delete();
    }
}
