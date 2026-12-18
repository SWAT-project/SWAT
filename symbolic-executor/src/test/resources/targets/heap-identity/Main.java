import org.sosy_lab.sv_benchmarks.Verifier;

import java.lang.reflect.Array;

/**
 * Objects read back from an array SWAT does not track (made by Array.newInstance) are found by
 * their identity hash in the shadow heap. Run with -XX:hashCode=2 (HotSpot: every identity hash
 * is 1) the lookups collide: each object must still get its own shadow (Vul4J 4, 11, 54 suspect
 * collisions in object-heavy runs).
 */
public class Main {
    static class Box {
        int v;

        Box(int v) {
            this.v = v;
        }
    }

    public static void main(String[] args) {
        int a = Verifier.nondetInt();
        Object[] untracked = (Object[]) Array.newInstance(Object.class, 3);
        StringBuilder sb = new StringBuilder("s");
        sb.append(a);
        Box b = new Box(a);
        untracked[0] = sb;
        untracked[1] = b;
        untracked[2] = "str";
        Object o0 = untracked[0];
        Object o1 = untracked[1];
        Object o2 = untracked[2];
        System.out.println("read " + o0 + " " + ((Box) o1).v + " " + o2);
        if (((Box) o1).v > 5) {
            System.out.println("box large");
        }
        if (o0.toString().length() > 2) {
            System.out.println("builder long");
        }
        System.out.println("done");
    }
}
