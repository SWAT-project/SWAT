import java.io.File;
import java.net.URL;
import java.net.URLClassLoader;
import java.util.function.IntUnaryOperator;
import org.sosy_lab.sv_benchmarks.Verifier;

/**
 * Classes SWAT's reflection cannot handle (ReflectionLoadAgentSpec). Mode "missing-field-type":
 * Holder declares a field of type Missing, whose class file the spec deletes, so
 * Holder.class.getDeclaredFields() throws NoClassDefFoundError while the JVM runs Holder (Vul4J 4).
 * Mode "own-loader": Plugin and Box come from a class loader the context class loader does not
 * see, so Class.forName("Box") fails (Vul4J 1: fastjson's generated deserializers).
 */
public class Main {
    public static void main(String[] args) throws Exception {
        int a = Verifier.nondetInt();
        String mode = args[0];
        int r;
        if (mode.equals("missing-field-type")) {
            Holder h = new Holder();
            h.x = a;
            r = h.x;
        } else {
            URL[] path = {new File(args[1]).toURI().toURL()};
            ClassLoader loader = new URLClassLoader(path, Main.class.getClassLoader());
            IntUnaryOperator op = (IntUnaryOperator) loader.loadClass("Plugin").getDeclaredConstructor().newInstance();
            r = op.applyAsInt(a);
        }
        if (r > 5) {
            System.out.println("big");
        } else {
            System.out.println("small");
        }
        if (a > 7) {
            System.out.println("bigger");
        }
        System.out.println("done");
    }
}
