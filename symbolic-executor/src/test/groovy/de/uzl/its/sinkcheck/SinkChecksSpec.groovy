package de.uzl.its.sinkcheck

import spock.lang.Specification

/** The sink oracle's predicates, on concrete values: the canary must escape the argument's syntax. */
class SinkChecksSpec extends Specification {

    def "path: the canary after a .. segment, or an absolute path to it"() {
        expect:
        SinkChecks.leavesDirectory(path, 'PWN') == expected

        where:
        path                  || expected
        '/srv/files/PWN'      || false
        '/srv/../PWN'         || true
        '../PWN'              || true
        '..\\PWN'             || true
        'C:\\srv\\..\\PWN'    || true
        '/srv/a../PWN'        || false
        '/srv/../etc/PWN'     || false
        '/PWN'                || true
        '/srv/..'             || false
        '../data/x'           || false
    }

    def "command: the shell would run the canary as a command"() {
        expect:
        SinkChecks.shellRuns(script, 'PWN') == expected

        where:
        script                         || expected
        'echo PWN'                     || false
        'PWN'                          || true
        '  PWN -x'                     || true
        'echo a; PWN'                  || true
        'echo a;PWN'                   || true
        'echo a | PWN'                 || true
        'echo a && PWN'                || true
        'echo a\nPWN'                  || true
        'echo $(PWN)'                  || true
        'echo `PWN`'                   || true
        "echo 'a; PWN'"                || false
        'echo "a; PWN"'                || false
        'echo "$(PWN)"'                || true
        'echo "`PWN`"'                 || true
        "echo 'a'; PWN"                || true
        'echo a\\; PWN'                || false
        "ls | wc; echo 'PWN'"          || false
        'echo a;  PWN'                 || false
        "x='a'\tPWN"                   || false
    }

    def "sql: the canary outside every quoted literal"() {
        expect:
        SinkChecks.outsideLiterals(sql, 'PWN') == expected

        where:
        sql                                             || expected
        "SELECT * FROM t WHERE name = 'PWN'"            || false
        "SELECT * FROM t WHERE name = 'a' PWN '1'"      || true
        "SELECT * FROM t WHERE name = 'a'' PWN'"        || false
        "SELECT * FROM t WHERE id = PWN"                || true
        'SELECT * FROM t WHERE name = "PWN"'            || false
        "SELECT * FROM t WHERE name = 'x'"              || false
    }

    def "subpath: only climbing out of the parent counts, an absolute child is joined to it"() {
        expect:
        SinkChecks.climbsTo(path, 'PWN') == expected

        where:
        path              || expected
        '/PWN'            || false
        'PWN'             || false
        '../PWN'          || true
        '//../PWN'        || true
        'a\\..\\PWN'      || true
        'a/b/../PWN'      || true
        'a../PWN'         || false
    }

    def "url: the canary in the scheme or the authority, as a parameter, on a new line, or after a .. segment of a relative reference"() {
        expect:
        SinkChecks.urlEscapes(url, 'PWN') == expected

        where:
        url                                                    || expected
        'http://somehost/PWN'                                  || false
        'http://somehostPWN'                                   || true
        'http://somehostPWN/a'                                 || true
        'http://a@PWN/'                                        || true
        '//PWN/x'                                              || true
        'http:\\\\PWN'                                         || true
        'PWN:alert(1)'                                         || true
        ' PWN:x'                                               || true
        'mailto:PWN@example.org'                               || false
        'http://h/a/../PWN'                                    || false
        '/foo/bar/../PWN/'                                     || true
        '/foo/%2e%2E/PWN'                                      || true
        'a/.%2e/PWN'                                           || true
        '../PWN'                                               || true
        'a/..PWN'                                              || false
        '/a/./PWN'                                             || false
        '/..x/PWN'                                             || false
        'http://h/v?ticket=PWN&service=s'                      || false
        'http://h/v?ticket=x&PWN=1&service=s'                  || true
        'http://h/v?PWN=1'                                     || true
        'http://h/v?ticket=x%26PWN%3D1'                        || false
        'http://h/v#a&PWN=1'                                   || false
        'http://h/v?a=b#?PWN'                                  || false
        'http://h/a\r\nPWN: x'                                 || true
        'http://h/search?q=a+PWN'                              || false
    }

    def "html: the canary runs as script in a script element, an event handler or a javascript: URL"() {
        expect:
        SinkChecks.scriptRuns(html, 'PWN') == expected

        where:
        html                                                   || expected
        '<p>PWN</p>'                                           || false
        '&lt;script&gt;PWN&lt;/script&gt;'                     || false
        '<script>PWN</script>'                                 || true
        '<SCRIPT type="text/javascript">x=1;PWN</SCRIPT>'      || true
        '<script>x</script>PWN'                                || false
        '<script src="a.js"></script><p>PWN</p>'               || false
        '<img src=x onerror=PWN>'                              || true
        '<img src="x" ONERROR="PWN">'                          || true
        '<img src="x" alt="onerror=PWN">'                      || false
        '<img src="x" alt=\'a" onerror=PWN\'>'                 || false
        '<a href="javascript:PWN">x</a>'                       || true
        '<a href=" JaVaScRiPt:PWN">x</a>'                      || true
        '<a href="java\tscript:PWN">x</a>'                     || true
        '<a href="&#106;avascript:PWN">x</a>'                  || true
        '<a href="&#x6A;avascript&colon;PWN">x</a>'            || true
        '<a href="&#0000106avascript:PWN">x</a>'               || true
        '<a href="http://h/?javascript:PWN">x</a>'             || false
        '<a title="javascript:PWN">x</a>'                      || false
        '<a href="javascript:void(0)" title="PWN">x</a>'       || false
        '<!-- <script>PWN</script> -->'                        || false
        '<textarea><script>PWN</script></textarea>'            || false
        '<textarea></textarea><script>PWN</script>'            || true
        '<p title="<script>PWN</script>">x</p>'                || false
        '<img src=x onerror=PWN'                               || true
        '<div><svg onload="PWN"></svg></div>'                  || true
    }

    def "header: the canary right after a line break"() {
        expect:
        SinkChecks.startsLine(value, 'PWN') == expected

        where:
        value                 || expected
        'text/html'           || false
        'a PWN'               || false
        'a\r\nPWN: 1'         || true
        'a\nPWN'              || true
        'a\rPWN'              || true
        'a\r\n PWN'           || false
    }

    def "el: the canary outside the expression's string literals"() {
        expect:
        SinkChecks.outsideElLiterals(expr, 'PWN') == expected

        where:
        expr                              || expected
        "'PWN'"                           || false
        'PWN'                             || true
        "name == 'a' or PWN()"            || true
        "T(java.lang.Runtime).PWN"        || true
        "'it''s PWN'"                     || false
        '"PWN"'                           || false
        'description'                     || false
    }

    def "argv: a shell's script is checked, else the program"() {
        expect:
        violates { SinkChecks.commandArray(argv as String[], 'PWN', 'sink') } == expected

        where:
        argv                                  || expected
        ['/bin/sh', '-c', 'echo a; PWN']      || true
        ['/bin/sh', '-c', "echo 'a; PWN'"]    || false
        ['sh', '-c', 'echo a', 'x; PWN']      || false
        ['cmd.exe', '/C', 'dir', '&PWN']      || true
        ['ls', '-l', 'a; PWN']                || false
        ['/usr/bin/PWN']                      || true
    }

    def "a violation prints and throws the marker"() {
        given:
        def out = new ByteArrayOutputStream()
        def old = System.out
        System.setOut(new PrintStream(out, true))

        when:
        SinkChecks.sql("x = PWN", 'PWN', 'java/sql/Statement.execute(Ljava/lang/String;)Z in Main.main line 3')

        then:
        AssertionError e = thrown()
        e.message == 'SWAT sink violation: sql at java/sql/Statement.execute(Ljava/lang/String;)Z in Main.main line 3: x = PWN'
        out.toString().trim() == e.message

        cleanup:
        System.setOut(old)
    }

    static boolean violates(Closure c) {
        try {
            c()
            return false
        } catch (AssertionError e) {
            return e.message.startsWith(SinkChecks.MARKER)
        }
    }
}
