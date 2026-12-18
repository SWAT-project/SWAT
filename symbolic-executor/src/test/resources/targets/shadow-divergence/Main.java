import org.sosy_lab.sv_benchmarks.Verifier;

import java.io.StringWriter;
import java.util.concurrent.FutureTask;
import java.util.concurrent.atomic.AtomicReferenceFieldUpdater;

/**
 * The shadow of a reference misses a write by code SWAT does not track, so the next read finds
 * another object in the JVM than in the shadow (Vul4J 4, 11, 25, 54: "[VALUE FETCH] Addresses
 * must match", "StringBuilder ... does not match"). The second input selects the case:
 * 1: another thread replaces a field (the FutureTask shape of Struts, Vul4J 27);
 * 2: another thread sets a field that was null;
 * 3: the JDK changes a StringBuffer SWAT tracks (StringWriter.getBuffer, Vul4J 25);
 * 4: an inner class reads a field of its outer object that the JDK replaced (Vul4J 11).
 * Each case reads the field twice: the second read must not diverge again.
 */
public class Main {
    static class H {
        Object f;
    }

    volatile StringBuffer buf = new StringBuffer("x");

    static final AtomicReferenceFieldUpdater<Main, StringBuffer> BUF =
            AtomicReferenceFieldUpdater.newUpdater(Main.class, StringBuffer.class, "buf");

    class Inner {
        int read() {
            return buf.length();
        }
    }

    public static void main(String[] args) throws Exception {
        int a = Verifier.nondetInt();
        int which = Verifier.nondetInt();
        if (a > 5) {
            System.out.println("big");
        } else {
            System.out.println("small");
        }
        if (which == 1) {
            H h = new H();
            h.f = new StringBuffer("a");
            Object before = h.f;
            FutureTask<Void> t = new FutureTask<>(() -> {
                h.f = new StringBuffer("bcd");
                return null;
            });
            new Thread(t).start();
            t.get();
            Object after = h.f;
            Object again = h.f;
            System.out.println("case1 " + before + " " + after + " " + again + " " + (after == again));
        } else if (which == 2) {
            H h = new H();
            h.f = null;
            Object before = h.f;
            Thread t = new Thread(() -> h.f = new StringBuffer("set"));
            t.start();
            t.join();
            Object after = h.f;
            System.out.println("case2 " + before + " " + after + " " + h.f);
        } else if (which == 3) {
            StringWriter w = new StringWriter();
            StringBuffer b = w.getBuffer();
            System.out.println("case3 " + b.length());
            w.write("abc");
            StringBuffer b2 = w.getBuffer();
            System.out.println("case3 " + b2.length() + " " + b2);
        } else if (which == 4) {
            Main m = new Main();
            Inner in = m.new Inner();
            int before = in.read();
            BUF.set(m, new StringBuffer("zz"));
            int after = in.read();
            int again = in.read();
            System.out.println("case4 " + before + " " + after + " " + again);
        }
        if (a > 7) {
            System.out.println("bigger");
        }
        System.out.println("done");
    }
}
