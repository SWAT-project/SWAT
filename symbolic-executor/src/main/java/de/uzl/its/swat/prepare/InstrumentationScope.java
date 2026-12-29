package de.uzl.its.swat.prepare;

import de.uzl.its.swat.config.Config;

/**
 * The executor's instrumentation scope, for the static pre-analysis: the graph must expand
 * exactly the classes the executor instruments (cfg-extraction {@code --instrumented-include} and
 * {@code --instrumented-exclude}, see its ApplicationScope).
 *
 * <pre>java -Dconfig.path=&lt;swat.cfg&gt; [-D...] -cp symbolic-executor.jar de.uzl.its.swat.prepare.InstrumentationScope</pre>
 *
 * Prints one JSON object, {@code {"include": [...], "exclude": [...]}}: the effective
 * {@code instrumentation.includePackages} and {@code excludePackages} as {@link Config} reads them
 * (a {@code -D} option, else the config file, else the default), so SWAT's drivers never
 * reimplement the defaults. {@link Prepare} reports the same object as {@code instrumentation};
 * this main is for runs without class preparation. The rule over the lists is
 * {@code Util.inScope}, without the special cases of {@code Util.shouldInstrument} (SWAT's own
 * classes, never on a task's classpath).
 */
public final class InstrumentationScope {

    private InstrumentationScope() {}

    public static void main(String[] args) {
        System.out.println(json());
        System.out.flush();
        // As Prepare: nothing to wait for
        Runtime.getRuntime().halt(0);
    }

    /** The scope as a JSON object (see the class comment). */
    public static String json() {
        Config c = Config.instance();
        return "{\"include\": " + array(c.getInstrumentationScope()) + ", \"exclude\": "
                + array(c.getInstrumentationExcludePackages()) + "}";
    }

    private static String array(String[] values) {
        StringBuilder b = new StringBuilder("[");
        for (int i = 0; i < values.length; i++) {
            b.append(i > 0 ? ", " : "").append(Prepare.quote(values[i]));
        }
        return b.append("]").toString();
    }
}
