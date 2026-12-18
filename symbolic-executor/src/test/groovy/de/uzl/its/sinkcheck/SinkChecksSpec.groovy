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
