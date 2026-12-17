import org.sosy_lab.sv_benchmarks.Verifier;

/**
 * An internal SWAT error must not change what the target does. With debug.failInMethod=step,
 * SWAT fails on the first instruction of step, inside a loop whose body catches every
 * Throwable (the shape of Struts' FutureTask, Vul4J 27). The second input selects a
 * reflective call of an instance method with a null receiver, whose NullPointerException the
 * target catches (Vul4J 18 and 78 ended the JVM there).
 */
public class Main {
    static int step(int i) {
        return i + 1;
    }

    void instance() {}

    public static void main(String[] args) throws Exception {
        int a = Verifier.nondetInt();
        int reflect = Verifier.nondetInt();
        if (a > 5) {
            System.out.println("big");
        } else {
            System.out.println("small");
        }
        int sum = 0;
        int caught = 0;
        for (int i = 0; i < 50; i++) {
            try {
                sum += step(i);
            } catch (Throwable t) {
                caught++;
            }
        }
        System.out.println("sum " + sum + " caught " + caught);
        if (reflect == 1) {
            try {
                Main.class.getDeclaredMethod("instance").invoke(null);
                System.out.println("no npe");
            } catch (NullPointerException e) {
                System.out.println("npe");
            }
        }
        if (a > 7) {
            System.out.println("bigger");
        }
        System.out.println("done");
    }
}
