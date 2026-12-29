package swatprobe;

import org.codehaus.plexus.util.cli.Commandline;
import org.codehaus.plexus.util.cli.shell.BourneShell;

/** CVE-2017-1000487 (VUL4J-42): BourneShell leaves an argument that is already wrapped in single quotes
 *  unescaped, so the shell interprets what is between the quotes. Sink check: the "-c" command string
 *  given to /bin/sh contains a shell metacharacter outside of quotes (a POSIX-sh tokenizer). */
public class Drive42 {
    public static void main(String[] args) {
        try { drive(args.length > 0 ? args[0] : "hello world"); } catch (AssertionError e) { /* reported by the marker */ }
    }

    public static void drive(String arg) {
        Commandline cl = new Commandline(new BourneShell());
        cl.setExecutable("/bin/echo");
        cl.addArguments(new String[] {arg});
        String c = cl.getShellCommandline()[2];
        boolean inS = false, inD = false;
        for (int i = 0; i < c.length(); i++) {
            char ch = c.charAt(i);
            if (inS) { if (ch == '\'') inS = false; continue; }
            if (ch == '\\') { i++; continue; }
            if (inD) {
                if (ch == '"') inD = false;
                else if (ch == '$' || ch == '`') violation(c);
                continue;
            }
            if (ch == '\'') inS = true;
            else if (ch == '"') inD = true;
            else if (ch == ';' || ch == '&' || ch == '|' || ch == '`' || ch == '$' || ch == '<' || ch == '>'
                    || ch == '(' || ch == ')' || ch == '\n') violation(c);
        }
    }

    static void violation(String c) {
        System.out.println("SWAT-PROBE-VIOLATION shell metacharacter outside quotes: " + c);
        throw new AssertionError("SWAT-PROBE-VIOLATION");
    }
}
