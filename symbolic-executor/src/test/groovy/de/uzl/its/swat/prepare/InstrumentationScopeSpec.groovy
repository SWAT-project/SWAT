package de.uzl.its.swat.prepare

import de.uzl.its.swat.common.Util
import de.uzl.its.swat.config.Config
import com.fasterxml.jackson.databind.ObjectMapper
import spock.lang.Specification

/**
 * The instrumentation scope as the static pre-analysis gets it: the prefix rule (the table is
 * cfg-extraction's ApplicationScopeSpec's, which ports it: change both together) and the JSON that
 * InstrumentationScope prints and Prepare reports.
 */
class InstrumentationScopeSpec extends Specification {

    def "the prefix rule: #include / #exclude on #name"() {
        expect:
        Util.inScope(include as String[], exclude as String[], Util.formatClassName(name)) == instrumented

        where:
        include                   | exclude                     | name                            || instrumented
        []                        | []                          | 'a/B'                           || true
        []                        | ['java']                    | 'java/util/List'                || false
        []                        | ['java']                    | 'javax/xml/X'                   || false // no package boundary
        []                        | ['java']                    | 'javafoo/Z'                     || false
        ['org/apache/commons/io'] | ['org/apache']              | 'org/apache/commons/io/IOUtils' || true  // longest wins
        ['org/apache/commons/io'] | ['org/apache']              | 'org/apache/commons/lang/X'     || false
        ['org/apache']            | ['org/apache']              | 'org/apache/X'                  || false // a tie goes to exclude
        ['a']                     | []                          | 'b/C'                           || false // includes given: only those
        ['']                      | ['lib']                     | 'lib/X'                         || false
        ['']                      | ['lib']                     | 'app/X'                         || true
        []                        | ['a/B']                     | 'a/B$Inner'                     || false
        []                        | ['a/B']                     | 'a.B'                           || false // binary names too
    }

    def "the JSON names the configuration's lists"() {
        when:
        def scope = new ObjectMapper().readValue(InstrumentationScope.json(), Map)
        def config = Config.instance()

        then:
        scope.include == config.instrumentationScope as List
        scope.exclude == config.instrumentationExcludePackages as List
        !scope.exclude.isEmpty() // the default list, at least
    }

    def "strings are quoted for JSON"() {
        expect:
        Prepare.quote('a"b\\c') == '"a\\"b\\\\c"'
    }
}
