package mocksink;

import java.io.File;
import java.io.IOException;

/** Stands in for java.lang.Runtime: checks the command and runs nothing. */
public class Runtime {
    private static final Runtime RUNTIME = new Runtime();

    public static Runtime getRuntime() { return RUNTIME; }

    public Process exec(String command) throws IOException { Sink.check(command); return null; }
    public Process exec(String[] cmdarray) throws IOException { Sink.check(cmdarray); return null; }
    public Process exec(String command, String[] envp) throws IOException {
        Sink.check(command); Sink.check(envp); return null;
    }
    public Process exec(String[] cmdarray, String[] envp) throws IOException {
        Sink.check(cmdarray); Sink.check(envp); return null;
    }
    public Process exec(String command, String[] envp, File dir) throws IOException {
        Sink.check(command); Sink.check(envp); return null;
    }
    public Process exec(String[] cmdarray, String[] envp, File dir) throws IOException {
        Sink.check(cmdarray); Sink.check(envp); return null;
    }
}
