package swatprobe;

import java.io.ByteArrayInputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;
import java.util.zip.ZipOutputStream;

import org.eclipse.rdf4j.common.io.ZipUtil;

/** VUL4J-43 (CVE-2018-20227, CWE-22): ZipUtil.writeEntry writes an entry to new File(destDir, name)
 *  without checking that it stays inside destDir (zip slip). Input: the zip entry's name.
 *  Seed (rule S1): helloworld.txt. Oracle: Oracle.contained: writeEntry returned normally for a name
 *  that resolves outside destDir into PWN. */
public class Drive43Oracle {
    /** The extraction directory, canonical, under a private temp directory (cleaned up in main). */
    static File destDir;
    /** The archive: a real (empty) zip, whose getInputStream gives an empty stream for any entry,
     *  so that the entry's name alone decides where writeEntry writes. */
    static ZipFile zip;

    public static void main(String[] args) throws IOException {
        File root = Files.createTempDirectory("swatprobe43").toFile().getCanonicalFile();
        destDir = new File(root, "dest");
        destDir.mkdir();
        File zf = new File(root, "a.zip");
        new ZipOutputStream(new FileOutputStream(zf)).close();
        zip = new ZipFile(zf) {
            @Override
            public InputStream getInputStream(ZipEntry entry) {
                return new ByteArrayInputStream(new byte[0]);
            }
        };
        try { drive(args.length > 0 ? args[0] : "helloworld.txt"); }
        catch (AssertionError e) { /* reported by the marker */ }
        catch (IOException e) { /* rejected (the fixed version's guard): no violation */ }
        catch (IllegalArgumentException e) { /* ZipEntry: name too long */ }
        finally {
            zip.close();
            delete(root);
        }
    }

    public static void drive(String name) throws IOException {
        ZipUtil.writeEntry(zip, new ZipEntry(name), destDir);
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
