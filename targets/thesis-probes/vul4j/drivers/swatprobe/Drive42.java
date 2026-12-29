package swatprobe;

import org.codehaus.plexus.util.cli.Commandline;
import org.codehaus.plexus.util.cli.shell.BourneShell;

/** CVE-2017-1000487 (VUL4J-42) as legacy Drive42, without a hand-written check: the oracle is SWAT's sink
 *  check (--sinks default), inserted before the Runtime.exec call inside Commandline.execute: a
 *  violation if /bin/sh would run the canary as a command. The command really runs (only when the
 *  check passed), with PATH pointing nowhere, so that only absolute paths and builtins can run. */
public class Drive42 {
    public static void main(String[] args) {
        try { drive(args.length > 0 ? args[0] : "hello world"); } catch (AssertionError e) { /* reported by the oracle's line */ }
    }

    public static void drive(String arg) {
        Commandline cl = new Commandline(new BourneShell());
        cl.setExecutable("/bin/echo");
        cl.addEnvironment("PATH", "/nonexistent");
        cl.addArguments(new String[] {arg});
        try {
            Process p = cl.execute();
            p.waitFor();
        } catch (Exception e) {
            // not the property: only a sink violation is
        }
    }
}
