package mockx.io;

/** Discards everything: the probe has no oracle on the response (no XSS check). */
public class PrintWriter {
    public void println() {}
    public void println(String s) {}
    public void println(Object o) {}
    public void println(char[] c) {}
    public void println(int i) {}
    public void println(long l) {}
    public void println(boolean b) {}
    public void print(String s) {}
    public void print(Object o) {}
    public void print(char[] c) {}
    public void print(int i) {}
    public void write(String s) {}
    public void write(String s, int off, int len) {}
    public void write(char[] c) {}
    public void write(char[] c, int off, int len) {}
    public void write(int c) {}
    public PrintWriter format(String f, Object... args) { return this; }
    public PrintWriter format(java.util.Locale l, String f, Object... args) { return this; }
    public PrintWriter printf(String f, Object... args) { return this; }
    public PrintWriter printf(java.util.Locale l, String f, Object... args) { return this; }
    public PrintWriter append(CharSequence s) { return this; }
    public void flush() {}
    public void close() {}
}
