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

    public static void subpath(String value, String canary, String sink) {
        if (value != null && value.contains(canary) && climbsTo(value, canary)) {
            violation("subpath", sink, value);
        }
    }

    public static void subpathArray(String[] values, String canary, String sink) {
        if (values != null) {
            for (int i = 0; i < values.length; i++) {
                subpath(values[i], canary, sink);
            }
        }
    }

    public static void url(String value, String canary, String sink) {
        if (value != null && urlEscapes(value, canary)) {
            violation("url", sink, value);
        }
    }

    public static void urlArray(String[] values, String canary, String sink) {
        if (values != null) {
            for (int i = 0; i < values.length; i++) {
                url(values[i], canary, sink);
            }
        }
    }

    public static void html(String value, String canary, String sink) {
        if (value != null && scriptRuns(value, canary)) {
            violation("html", sink, value);
        }
    }

    public static void htmlArray(String[] values, String canary, String sink) {
        if (values != null) {
            for (int i = 0; i < values.length; i++) {
                html(values[i], canary, sink);
            }
        }
    }

    public static void header(String value, String canary, String sink) {
        if (value != null && value.contains(canary) && startsLine(value, canary)) {
            violation("header", sink, value);
        }
    }

    public static void headerArray(String[] values, String canary, String sink) {
        if (values != null) {
            for (int i = 0; i < values.length; i++) {
                header(values[i], canary, sink);
            }
        }
    }

    public static void el(String value, String canary, String sink) {
        if (value != null && outsideElLiterals(value, canary)) {
            violation("el", sink, value);
        }
    }

    public static void elArray(String[] values, String canary, String sink) {
        if (values != null) {
            for (int i = 0; i < values.length; i++) {
                el(values[i], canary, sink);
            }
        }
    }

    /**
     * Whether {@code c} occurs in expression {@code e} (SpEL, OGNL, Unified EL) outside its string
     * literals ({@code '...'}, {@code "..."}; a doubled quote closes and reopens): the input became
     * expression syntax (a property, a method call, a type reference) instead of a value.
     */
    static boolean outsideElLiterals(String e, String c) {
        if (!e.contains(c)) {
            return false;
        }
        int n = e.length();
        char quote = 0;
        for (int i = 0; i < n; i++) {
            char ch = e.charAt(i);
            if (quote != 0) {
                if (ch == quote) {
                    quote = 0;
                }
                continue;
            }
            if (ch == '\'' || ch == '"') {
                quote = ch;
            } else if (e.startsWith(c, i)) {
                return true;
            }
        }
        return false;
    }

    /** {@code ../C} or {@code ..\C} at the start or after a separator ({@link #leavesDirectory} without absolute paths). */
    static boolean climbsTo(String p, String c) {
        String up = "../".concat(c), upWin = "..\\".concat(c);
        return p.startsWith(up) || p.startsWith(upWin) || p.contains("/".concat(up)) || p.contains("\\".concat(upWin))
                || p.contains("/".concat(upWin)) || p.contains("\\".concat(up));
    }

    /** {@code C} right after a line break: it starts a new header (or request, or log) line. */
    static boolean startsLine(String v, String c) {
        return v.contains("\n".concat(c)) || v.contains("\r".concat(c));
    }

    /**
     * Whether {@code c} escapes its component of URL (or URL reference) {@code u}: it is in the
     * scheme or the authority (host, user info, port), it starts a query parameter ({@code ?C},
     * {@code &C}), it starts a line (a CR or LF before it splits the request or the Location
     * header), or, in a relative reference (no scheme, no authority: resolved against a base the
     * application chose), it is a path segment right after a {@code ..} segment (also
     * percent-encoded). An absolute URL has no base to climb out of, and its whole path may be the
     * input's. The parts are found as RFC 3986 does, with a backslash as a path separator (as
     * browsers treat it).
     */
    static boolean urlEscapes(String u, String c) {
        if (!u.contains(c)) {
            return false;
        }
        if (startsLine(u, c)) {
            return true;
        }
        int n = u.length();
        int start = 0;
        while (start < n && u.charAt(start) <= ' ') {
            start++; // URL parsers strip leading spaces and C0 controls
        }
        int pathStart = start;
        boolean relative = true;
        int colon = schemeEnd(u, start);
        if (colon > start) {
            int k = u.indexOf(c, start);
            if (k >= 0 && k < colon) {
                return true;
            }
            pathStart = colon + 1;
            relative = false;
        }
        if (pathStart + 1 < n && isSlash(u.charAt(pathStart)) && isSlash(u.charAt(pathStart + 1))) {
            int authority = pathStart + 2;
            int end = authority;
            while (end < n && !isSlash(u.charAt(end)) && u.charAt(end) != '?' && u.charAt(end) != '#') {
                end++;
            }
            int k = u.indexOf(c, authority);
            if (k >= 0 && k < end) {
                return true;
            }
            pathStart = end;
            relative = false;
        }
        int fragment = u.indexOf('#', pathStart);
        int pathEnd = fragment < 0 ? n : fragment;
        int queryStart = pathEnd;
        int question = u.indexOf('?', pathStart);
        if (question >= 0 && question < pathEnd) {
            queryStart = question;
        }
        for (int k = u.indexOf(c, pathStart); k >= 0 && k < pathEnd; k = u.indexOf(c, k + 1)) {
            if (k < queryStart) {
                if (relative && afterDotDot(u, k, pathStart)) {
                    return true;
                }
            } else if (k > queryStart && (u.charAt(k - 1) == '?' || u.charAt(k - 1) == '&')) {
                return true;
            }
        }
        return false;
    }

    /** The index of the colon ending {@code u}'s scheme at {@code start}, or -1 if it has none. */
    private static int schemeEnd(String u, int start) {
        int n = u.length();
        if (start >= n || !isAsciiLetter(u.charAt(start))) {
            return -1;
        }
        for (int i = start + 1; i < n; i++) {
            char ch = u.charAt(i);
            if (ch == ':') {
                return i;
            }
            if (!(isAsciiLetter(ch) || (ch >= '0' && ch <= '9') || ch == '+' || ch == '-' || ch == '.')) {
                return -1;
            }
        }
        return -1;
    }

    /** Whether the path segment before the one at {@code k} (which follows a separator) is {@code ..}. */
    private static boolean afterDotDot(String u, int k, int pathStart) {
        if (k - 1 < pathStart || !isSlash(u.charAt(k - 1))) {
            return false;
        }
        int end = k - 1, begin = end;
        while (begin > pathStart && !isSlash(u.charAt(begin - 1))) {
            begin--;
        }
        int len = end - begin;
        if (len == 2) {
            return u.charAt(begin) == '.' && u.charAt(begin + 1) == '.';
        }
        if (len == 4) { // .%2e or %2e.
            return (u.charAt(begin) == '.' && isEncodedDot(u, begin + 1)) || (isEncodedDot(u, begin) && u.charAt(begin + 3) == '.');
        }
        return len == 6 && isEncodedDot(u, begin) && isEncodedDot(u, begin + 3);
    }

    private static boolean isEncodedDot(String u, int i) {
        return u.charAt(i) == '%' && u.charAt(i + 1) == '2' && (u.charAt(i + 2) == 'e' || u.charAt(i + 2) == 'E');
    }

    private static boolean isSlash(char ch) {
        return ch == '/' || ch == '\\';
    }

    private static boolean isAsciiLetter(char ch) {
        return (ch >= 'a' && ch <= 'z') || (ch >= 'A' && ch <= 'Z');
    }

    private static boolean isHtmlSpace(char ch) {
        return ch == ' ' || ch == '\t' || ch == '\n' || ch == '\r' || ch == '\f';
    }

    private static char lower(char ch) {
        return ch >= 'A' && ch <= 'Z' ? (char) (ch + ('a' - 'A')) : ch;
    }

    /** Whether {@code s[from, to)} is {@code word} (lower case), ignoring ASCII case. */
    private static boolean isWord(String s, int from, int to, String word) {
        if (to - from != word.length()) {
            return false;
        }
        for (int i = 0; i < word.length(); i++) {
            if (lower(s.charAt(from + i)) != word.charAt(i)) {
                return false;
            }
        }
        return true;
    }

    /** The index of {@code word} (lower case) in {@code s} at or after {@code from}, ignoring ASCII case; -1 if none. */
    private static int indexOfWord(String s, String word, int from) {
        int last = s.length() - word.length();
        for (int i = from; i <= last; i++) {
            if (isWord(s, i, i + word.length(), word)) {
                return i;
            }
        }
        return -1;
    }

    /** Elements whose content a browser reads as raw text, up to their end tag ({@code script} first). */
    private static final String[] RAW_TEXT = {"script", "style", "textarea", "title", "xmp", "iframe", "noembed", "noframes", "noscript", "plaintext"};

    /** Attributes whose value a browser loads or navigates to as a URL. */
    private static final String[] URL_ATTRIBUTES = {"href", "src", "action", "formaction", "xlink:href", "data", "background", "poster", "codebase", "lowsrc", "dynsrc"};

    /**
     * Whether a browser rendering HTML {@code h} would run {@code c} as JavaScript: {@code c} in the
     * content of a {@code <script>} element, in the value of an event-handler attribute
     * ({@code on...}), or in the value of a URL attribute that is a {@code javascript:} URL (after
     * the character references, blanks and tabs a browser ignores there). A small tokenizer in the
     * spirit of HTML5's: comments, end tags and declarations are skipped, attribute values may be
     * quoted or not, and raw-text elements end at their end tag. It starts in the data state, so an
     * argument that is only a piece of a page (written after an open tag) is read as text.
     */
    static boolean scriptRuns(String h, String c) {
        if (!h.contains(c)) {
            return false;
        }
        int n = h.length();
        int i = 0;
        while (i < n) {
            if (h.charAt(i) != '<' || i + 1 >= n) {
                i++;
                continue;
            }
            char next = h.charAt(i + 1);
            if (h.startsWith("<!--", i)) {
                int e = h.indexOf("-->", i + 4);
                if (e < 0) {
                    return false;
                }
                i = e + 3;
                continue;
            }
            if (next == '/' || next == '!' || next == '?') {
                int e = h.indexOf('>', i + 1);
                if (e < 0) {
                    return false;
                }
                i = e + 1;
                continue;
            }
            if (!isAsciiLetter(next)) {
                i++;
                continue;
            }
            int nameStart = i + 1, j = i + 1;
            while (j < n && !isHtmlSpace(h.charAt(j)) && h.charAt(j) != '/' && h.charAt(j) != '>') {
                j++;
            }
            int nameEnd = j;
            boolean closed = false;
            while (j < n) {
                char ch = h.charAt(j);
                if (isHtmlSpace(ch) || ch == '/') {
                    j++;
                    continue;
                }
                if (ch == '>') {
                    j++;
                    closed = true;
                    break;
                }
                int attrStart = j;
                j++; // the first char of a name may be '='
                while (j < n && !isHtmlSpace(h.charAt(j)) && h.charAt(j) != '/' && h.charAt(j) != '>' && h.charAt(j) != '=') {
                    j++;
                }
                int attrEnd = j;
                while (j < n && isHtmlSpace(h.charAt(j))) {
                    j++;
                }
                if (j >= n || h.charAt(j) != '=') {
                    continue;
                }
                j++;
                while (j < n && isHtmlSpace(h.charAt(j))) {
                    j++;
                }
                int valueStart, valueEnd;
                if (j < n && (h.charAt(j) == '"' || h.charAt(j) == '\'')) {
                    valueStart = j + 1;
                    valueEnd = h.indexOf(h.charAt(j), valueStart);
                    if (valueEnd < 0) {
                        valueEnd = n;
                    }
                    j = valueEnd + 1;
                } else {
                    valueStart = j;
                    while (j < n && !isHtmlSpace(h.charAt(j)) && h.charAt(j) != '>') {
                        j++;
                    }
                    valueEnd = j;
                }
                if (attributeRuns(h, attrStart, attrEnd, valueStart, valueEnd, c)) {
                    return true;
                }
            }
            if (!closed) {
                return false; // (its attributes were checked: a later write may close the tag)
            }
            i = j;
            for (int r = 0; r < RAW_TEXT.length; r++) {
                if (isWord(h, nameStart, nameEnd, RAW_TEXT[r])) {
                    int e = indexOfWord(h, "</".concat(RAW_TEXT[r]), j);
                    if (e < 0) {
                        e = n;
                    }
                    if (r == 0) {
                        int k = h.indexOf(c, j);
                        if (k >= 0 && k < e) {
                            return true;
                        }
                    }
                    i = e;
                    break;
                }
            }
        }
        return false;
    }

    /** Whether attribute {@code h[nameStart, nameEnd)} with value {@code h[valueStart, valueEnd)} runs {@code c}. */
    private static boolean attributeRuns(String h, int nameStart, int nameEnd, int valueStart, int valueEnd, String c) {
        int k = h.indexOf(c, valueStart);
        if (k < 0 || k >= valueEnd) {
            return false;
        }
        if (nameEnd - nameStart > 2 && lower(h.charAt(nameStart)) == 'o' && lower(h.charAt(nameStart + 1)) == 'n') {
            return true;
        }
        for (int a = 0; a < URL_ATTRIBUTES.length; a++) {
            if (isWord(h, nameStart, nameEnd, URL_ATTRIBUTES[a])) {
                return isJavascriptUrl(h, valueStart, valueEnd);
            }
        }
        return false;
    }

    /**
     * Whether attribute value {@code h[from, to)} is a {@code javascript:} URL as a browser reads
     * it: character references decoded ({@code &#106;}, {@code &#x6A;}, {@code &colon;},
     * {@code &Tab;}, {@code &NewLine;}), leading blanks and controls skipped, tabs and line breaks
     * anywhere ignored, the scheme in any case.
     */
    static boolean isJavascriptUrl(String h, int from, int to) {
        String scheme = "javascript:";
        int m = 0;
        boolean leading = true;
        int i = from;
        while (i < to && m < scheme.length()) {
            int ch = h.charAt(i);
            int next = i + 1;
            if (ch == '&') {
                if (next < to && h.charAt(next) == '#') {
                    int d = next + 1, value = 0, digits = 0;
                    boolean hex = d < to && (h.charAt(d) == 'x' || h.charAt(d) == 'X');
                    if (hex) {
                        d++;
                    }
                    while (d < to) {
                        int v = digitValue(h.charAt(d), hex);
                        if (v < 0) {
                            break;
                        }
                        if (value <= 0x10FFFF) {
                            value = value * (hex ? 16 : 10) + v;
                        }
                        digits++;
                        d++;
                    }
                    if (digits > 0) {
                        ch = value;
                        next = d < to && h.charAt(d) == ';' ? d + 1 : d;
                    }
                } else if (h.startsWith("&colon;", i)) {
                    ch = ':';
                    next = i + 7;
                } else if (h.startsWith("&Tab;", i)) {
                    ch = '\t';
                    next = i + 5;
                } else if (h.startsWith("&NewLine;", i)) {
                    ch = '\n';
                    next = i + 9;
                }
            }
            i = next;
            if (ch == '\t' || ch == '\n' || ch == '\r' || (leading && ch <= ' ')) {
                continue;
            }
            leading = false;
            if (ch > 0xFFFF || lower((char) ch) != scheme.charAt(m)) {
                return false;
            }
            m++;
        }
        return m == scheme.length();
    }

    private static int digitValue(char x, boolean hex) {
        if (x >= '0' && x <= '9') {
            return x - '0';
        }
        if (hex && x >= 'a' && x <= 'f') {
            return x - 'a' + 10;
        }
        if (hex && x >= 'A' && x <= 'F') {
            return x - 'A' + 10;
        }
        return -1;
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
