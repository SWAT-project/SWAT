package org.codehaus.plexus.archiver;

import java.io.ByteArrayInputStream;
import java.io.File;
import java.io.IOException;
import java.util.Date;

import org.codehaus.plexus.archiver.zip.ZipUnArchiver;
import org.codehaus.plexus.util.FileUtils;

import swatprobe.Oracle;

/** VUL4J-41 (CVE-2018-1002200, CWE-22): AbstractUnArchiver.extractFile resolves a zip entry's name
 *  against the destination directory without checking that the result stays inside it (zip slip).
 *  Input: the entry name, passed to extractFile as one entry of a ZipUnArchiver (the protected method,
 *  reachable from this package; no zip file is built), extracted as a directory (mkdirs only).
 *  Seed (rule S1): "good.txt", the benign entry of the PoV's zip-slip.zip (ZipUnArchiverTest.
 *  testExtractingZipWithEntryOutsideDestDirThrowsException).
 *  Oracle: Oracle.contained: extractFile returned normally for a name that resolves outside dest. */
public class Drive41Oracle {
    static final File DEST = new File("/tmp/swat-vul4j-41/run/dest");

    public static void main(String[] args) throws IOException {
        String input = args.length > 0 ? args[0] : "good.txt";
        DEST.mkdirs();
        // Directories the extraction may create outside DEST: remember the first existing ancestor of
        // the resolved entry, and remove the empty directories below it afterwards.
        File target = FileUtils.resolveFile(DEST, input);
        File existing = target;
        while (existing != null && !existing.exists()) {
            existing = existing.getParentFile();
        }
        try { drive(input); }
        catch (AssertionError e) { /* reported by the oracle's line */ }
        catch (ArchiverException e) { /* rejected (the fixed version): no violation */ }
        finally {
            for (File f = target; f != null && existing != null && !f.equals(existing); f = f.getParentFile()) {
                if (f.isDirectory()) {
                    f.delete(); // only succeeds when empty
                }
            }
        }
    }

    public static void drive(String name) throws IOException {
        ZipUnArchiver unarchiver = new ZipUnArchiver();
        unarchiver.extractFile(null, DEST, new ByteArrayInputStream(new byte[0]), name, new Date(0L),
                               true, null, null);
        Oracle.contained(true, name);
    }
}
