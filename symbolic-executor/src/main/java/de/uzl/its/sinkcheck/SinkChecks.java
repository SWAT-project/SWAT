package de.uzl.its.sinkcheck;

import java.util.List;

/**
 * SWAT's sink oracle: the checks the sink rewrite (instrument/rewrite/SinkTransformer) inserts
 * before each call to a listed sink (cfg-extraction's SinkList, {@code sinks} in the
 * configuration). Each check gets the argument, the canary and the sink's id, and throws an
 * AssertionError whose message starts with {@link #MARKER} when the argument is an attack, after
 * printing the same line (so a program that catches the error is still caught).
 *
 * <p>The attack is the canary in a place where it escapes the argument's intended syntax. That is
 * what makes a VIOLATION an exploit with a concrete witness input, and it keeps constant
 * arguments from ever being one (they never contain the canary):
 *
 * <ul>
 *   <li>{@code path}: the canary right after a {@code ..} segment ({@code ../PWN}), or an absolute
 *       path to it ({@code /PWN}): the path leaves its directory;
 *   <li>{@code command}: the shell would run the canary as a command: at the start of the script,
 *       after an unquoted {@code ; | & ( }, newline or backtick, or after {@code `} or {@code $(}
 *       inside double quotes, directly or after one blank. An argv ({@code String[]}, {@code List}) is a script if it is
 *       {@code sh|bash|... -c <script>} or {@code cmd /c ...}; otherwise its program must not
 *       contain the canary. {@code Runtime.exec(String)} splits on blanks without a shell, but its
 *       string is checked as a script (as the OWASP benchmark counts it);
 *   <li>{@code sql}: the canary outside every quoted literal ({@code '...'}, {@code "..."},
 *       {@code `...`}): the input became SQL syntax;
 *   <li>{@code canary}: the canary anywhere (the OWASP probe's mocks).
 * </ul>
 *
 * Plain Java with String API calls SWAT models, instrumented like application code (a special
 * case of Util.shouldInstrument) and outside {@code de/uzl/its/swat/}, so that its branches are not
 * masked as SWAT helpers: they are the branches the explorer flips to reach a violation, and the
 * extractor expands this class (the prepared classpath has it) and sees the AssertionError as an
 * assertion point. No {@code assert} (needs -ea), no string concatenation by invokedynamic, no
 * call into SWAT.
 */
public final class SinkChecks {

    /** The start of every violation's message and line (SVCompDriver, TargetDriver). */
    public static final String MARKER = "SWAT sink violation";

    private SinkChecks() {}

    public static void path(String value, String canary, String sink) {
        if (value != null && leavesDirectory(value, canary)) {
            violation("path", sink, value);
        }
    }

    public static void pathArray(String[] values, String canary, String sink) {
        if (values != null) {
            for (int i = 0; i < values.length; i++) {
                path(values[i], canary, sink);
            }
        }
    }

    public static void command(String value, String canary, String sink) {
        if (value != null && shellRuns(value, canary)) {
            violation("command", sink, value);
        }
    }

    public static void commandArray(String[] argv, String canary, String sink) {
        if (argv == null || argv.length == 0) {
            return;
        }
        String program = argv[0];
        if (program != null && program.contains(canary)) {
            violation("command", sink, program);
        }
        if (argv.length < 3 || program == null || argv[1] == null) {
            return;
        }
        String shell = baseName(program);
        if (isPosixShell(shell) && argv[1].equals("-c")) {
            command(argv[2], canary, sink); // only the script is run, the rest are $0, $1, ...
        } else if ((shell.equalsIgnoreCase("cmd") || shell.equalsIgnoreCase("cmd.exe"))
                && argv[1].equalsIgnoreCase("/c")) {
            for (int i = 2; i < argv.length; i++) {
                command(argv[i], canary, sink); // cmd joins the rest into its command line
            }
        }
    }

    public static void commandList(List<?> argv, String canary, String sink) {
        if (argv == null) {
            return;
        }
        int n = argv.size();
        String[] a = new String[n];
        for (int i = 0; i < n; i++) {
            Object o = argv.get(i);
            a[i] = o instanceof String ? (String) o : null;
        }
        commandArray(a, canary, sink);
    }

    public static void sql(String value, String canary, String sink) {
        if (value != null && outsideLiterals(value, canary)) {
            violation("sql", sink, value);
        }
    }

    public static void sqlArray(String[] values, String canary, String sink) {
        if (values != null) {
            for (int i = 0; i < values.length; i++) {
                sql(values[i], canary, sink);
            }
        }
    }

    public static void canary(String value, String canary, String sink) {
        if (value != null && value.contains(canary)) {
            violation("canary", sink, value);
        }
    }

    public static void canaryArray(String[] values, String canary, String sink) {
        if (values != null) {
            for (int i = 0; i < values.length; i++) {
                canary(values[i], canary, sink);
            }
        }
    }

    /** {@code ../C}, {@code ..\C} at the start or after a separator, or {@code /C}, {@code \C} at the start. */
    static boolean leavesDirectory(String p, String c) {
        if (!p.contains(c)) {
            return false;
        }
        String up = "../".concat(c), upWin = "..\\".concat(c);
        return p.startsWith(up) || p.startsWith(upWin) || p.contains("/".concat(up)) || p.contains("\\".concat(upWin))
                || p.contains("/".concat(upWin)) || p.contains("\\".concat(up))
                || p.startsWith("/".concat(c)) || p.startsWith("\\".concat(c));
    }

    /**
     * Whether a POSIX shell running script {@code s} would run a command starting with {@code c}:
     * first the cheap necessary condition {@link #mayRunAt}, which gives the solver one branch per
     * way to place the canary, then the quote state from the start of the script.
     */
    static boolean shellRuns(String s, String c) {
        if (!s.contains(c) || !mayRunAt(s, c)) {
            return false;
        }
        int n = s.length();
        boolean single = false, dbl = false, start = true;
        for (int i = 0; i < n; i++) {
            char ch = s.charAt(i);
            if (single) {
                if (ch == '\'') {
                    single = false;
                }
                continue;
            }
            if (dbl) {
                if (ch == '\\') {
                    i++;
                } else if (ch == '"') {
                    dbl = false;
                } else if (ch == '`') {
                    if (s.startsWith(c, i + 1)) {
                        return true;
                    }
                } else if (ch == '$' && i + 1 < n && s.charAt(i + 1) == '(') {
                    if (s.startsWith(c, i + 2)) {
                        return true;
                    }
                }
                continue;
            }
            if (start) {
                if (ch == ' ' || ch == '\t') {
                    continue;
                }
                if (s.startsWith(c, i)) {
                    return true;
                }
                start = false;
            }
            if (ch == '\\') {
                i++;
            } else if (ch == '\'') {
                single = true;
            } else if (ch == '"') {
                dbl = true;
            } else if (ch == ';' || ch == '|' || ch == '&' || ch == '\n' || ch == '`' || ch == '(') {
                start = true;
            }
            // (blanks after a separator are skipped above; mayRunAt allows one)
        }
        return false;
    }

    /**
     * Whether {@code c} starts the script (after blanks) or follows a command separator ({@code ;
     * | & (}, newline, backtick; {@code $(} ends in {@code (}) directly or after one blank. A
     * canary further from its separator does not count: the attacker can always write it closer.
     */
    static boolean mayRunAt(String s, String c) {
        if (s.stripLeading().startsWith(c)) {
            return true;
        }
        String[] separators = {";", "|", "&", "\n", "(", "`"};
        for (int i = 0; i < separators.length; i++) {
            String sep = separators[i];
            if (s.contains(sep.concat(c)) || s.contains(sep.concat(" ").concat(c))
                    || s.contains(sep.concat("\t").concat(c))) {
                return true;
            }
        }
        return false;
    }

    /** Whether {@code c} occurs in {@code sql} outside its quoted literals and identifiers. */
    static boolean outsideLiterals(String sql, String c) {
        if (!sql.contains(c)) {
            return false;
        }
        int n = sql.length();
        char quote = 0;
        for (int i = 0; i < n; i++) {
            char ch = sql.charAt(i);
            if (quote != 0) {
                if (ch == quote) {
                    quote = 0; // a doubled quote closes and reopens
                }
                continue;
            }
            if (ch == '\'' || ch == '"' || ch == '`') {
                quote = ch;
            } else if (sql.startsWith(c, i)) {
                return true;
            }
        }
        return false;
    }

    private static String baseName(String program) {
        int slash = Math.max(program.lastIndexOf('/'), program.lastIndexOf('\\'));
        return slash >= 0 ? program.substring(slash + 1) : program;
    }

    private static boolean isPosixShell(String name) {
        return name.equals("sh") || name.equals("bash") || name.equals("dash") || name.equals("zsh")
                || name.equals("ksh") || name.equals("ash");
    }

    /** Prints the violation and throws it. */
    static void violation(String kind, String sink, String value) {
        String message = new StringBuilder(MARKER).append(": ").append(kind).append(" at ").append(sink)
                .append(": ").append(value).toString();
        System.out.println(message);
        System.out.flush();
        throw new AssertionError(message);
    }
}
