package mocksink;

import java.io.File;
import java.io.FileDescriptor;
import java.io.FileInputStream;
import java.io.FileNotFoundException;
import java.io.FileOutputStream;

/**
 * Stands in for the file constructors of the path traversal tests: checks the path and opens
 * nothing the test named (every stream is on /dev/null, every File a fixed path that does not exist).
 */
public final class FileSinks {
    private static final String NONE = "/nonexistent-swat-probe/stub";

    private FileSinks() {}

    public static File file(String path) { Sink.check(path); return new File(NONE); }
    public static File file(String parent, String child) { Sink.check(parent); Sink.check(child); return new File(NONE); }
    public static File file(File parent, String child) { Sink.check(child); return new File(NONE); }
    public static File file(java.net.URI uri) { return new File(NONE); }

    public static java.net.URI uri(String s) throws java.net.URISyntaxException {
        Sink.check(s); return new java.net.URI("file://" + NONE);
    }
    public static java.net.URI uri(String scheme, String auth, String path, String query, String fragment)
            throws java.net.URISyntaxException {
        Sink.check(auth); Sink.check(path); Sink.check(query); return new java.net.URI("file://" + NONE);
    }
    public static java.net.URI uri(String scheme, String host, String path, String fragment)
            throws java.net.URISyntaxException {
        Sink.check(host); Sink.check(path); return new java.net.URI("file://" + NONE);
    }

    public static FileInputStream fileInputStream(String path) throws FileNotFoundException {
        Sink.check(path); return new FileInputStream("/dev/null");
    }
    public static FileInputStream fileInputStream(File f) throws FileNotFoundException {
        return new FileInputStream("/dev/null");
    }

    public static FileOutputStream fileOutputStream(String path) throws FileNotFoundException {
        Sink.check(path); return new FileOutputStream("/dev/null");
    }
    public static FileOutputStream fileOutputStream(String path, boolean append) throws FileNotFoundException {
        Sink.check(path); return new FileOutputStream("/dev/null");
    }
    public static FileOutputStream fileOutputStream(File f) throws FileNotFoundException {
        return new FileOutputStream("/dev/null");
    }
    public static FileOutputStream fileOutputStream(File f, boolean append) throws FileNotFoundException {
        return new FileOutputStream("/dev/null");
    }
    public static FileOutputStream fileOutputStream(FileDescriptor fd) throws FileNotFoundException {
        return new FileOutputStream("/dev/null");
    }

    public static java.nio.file.Path pathsGet(String first, String... more) {
        Sink.check(first); Sink.check(more); return java.nio.file.Paths.get("/dev/null");
    }
}
