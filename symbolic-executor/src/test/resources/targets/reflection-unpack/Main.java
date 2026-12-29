import org.sosy_lab.sv_benchmarks.Verifier;

import java.lang.reflect.Array;
import java.lang.reflect.Constructor;
import java.lang.reflect.Method;

/**
 * Method.invoke and Constructor.newInstance with an argument array SWAT does not track: the
 * array was made by the JDK (Array.newInstance), by a thread without symbolic tracking, or is
 * null. Before, the executor's UNPACK_INVOKE_PARAMETER failed ("Unpacking of ObjectArray
 * requires an Array of Objects"), and inside the reflection helper that ended the JVM (Vul4J 18
 * and 78: XStream's static EMPTY_ARGS, initialised before the window). Case 5 uses tracked
 * arrays inside a string concatenation: the Method's shadow was left on the operand stack, below
 * the StringBuilder's next append. Case 6: the result of a void method and of an int method.
 * The first input selects the case.
 */
public class Main {
    static Object[] empty;

    final String name;

    public Main(String name) {
        this.name = name;
    }

    String noArgs() {
        return "no args";
    }

    static int twice(int x) {
        return 2 * x;
    }

    static void nothing() {}

    static String check(String s, int n) {
        if (s.equals("open")) {
            return "open " + n;
        }
        return "closed " + n;
    }

    public static void main(String[] args) throws Exception {
        int which = Verifier.nondetInt();
        String s = Verifier.nondetString();
        Thread init = new Thread(() -> empty = new Object[0]);
        init.start();
        init.join();
        Main self = new Main("self");
        Method noArgs = Main.class.getDeclaredMethod("noArgs");
        Method check = Main.class.getDeclaredMethod("check", String.class, int.class);
        if (which == 1) {
            // The XStream shape: a static empty array made where SWAT does not track
            Object r = noArgs.invoke(self, empty);
            System.out.println("case1 " + r);
        } else if (which == 2) {
            Object r = noArgs.invoke(self, (Object[]) null);
            System.out.println("case2 " + r);
        } else if (which == 3) {
            // An array the JDK made, holding the symbolic String
            Object[] params = (Object[]) Array.newInstance(Object.class, 2);
            params[0] = s;
            params[1] = 7;
            Object r = check.invoke(null, params);
            System.out.println("case3 " + r);
        } else if (which == 4) {
            Object[] params = (Object[]) Array.newInstance(Object.class, 1);
            params[0] = s;
            Constructor<Main> ctor = Main.class.getConstructor(String.class);
            Main made = ctor.newInstance(params);
            System.out.println("case4 " + made.name);
        }
        if (which == 5) {
            // Tracked argument arrays, the result used on the operand stack (string concatenation)
            System.out.println("case5 " + noArgs.invoke(self, new Object[0]) + " " + check.invoke(null, new Object[] {s, 3}));
        }
        if (which == 6) {
            // Method.invoke's result: null for a void method, a box for a primitive
            Object v = Main.class.getDeclaredMethod("nothing").invoke(null);
            Integer twiceLength = (Integer) Main.class.getDeclaredMethod("twice", int.class).invoke(null, s.length());
            if (twiceLength > 20) {
                System.out.println("case6 large");
            }
            System.out.println("case6 " + v + " " + twiceLength);
        }
        if (s.length() > 3) {
            System.out.println("long");
        }
        System.out.println("done");
    }
}
