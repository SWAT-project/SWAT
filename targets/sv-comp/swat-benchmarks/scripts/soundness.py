"""sa-soundness: SAFE/VIOLATION pairs around constructs where the SA graph and the executor can
disagree. In every pair the assert sits behind the risky construct, and the initial run (all
inputs 0) does not reach it: some input-dependent branch has to be flipped first, which a pruning
bug can wrongly skip. A false SAFE on a VIOLATION task means exactly that.

@HIT(x)@ is the condition at the assert: `x > 1000 && x < 100000` in the VIOLATION variant and
the unsatisfiable `x > 1000 && x < 1001` in the SAFE one. Each entry: name -> (source, witness),
witness being the violating inputs in nondet call order.
"""

import re

from task import Task, ints

SAFE_REASON = 'the assert needs x > 1000 && x < 1001 for an int x: unsatisfiable.'

IMPORT = 'import org.sosy_lab.sv_benchmarks.Verifier;\n'
AB = '''        int a = Verifier.nondetInt();
        int b = Verifier.nondetInt();
'''
W = ints([1001, 7])  # a = 1001, b = 7

TASKS = {}


def task(name, witness=W, extra=None):
    """extra: further sources next to Main.java, {path: text}, rendered like Main.java."""
    def register(fn):
        TASKS[name] = (fn.__doc__, witness, extra or {})
        return fn
    return register


# --- arrays from uninstrumented JDK calls ------------------------------------------------------

@task('jdk-toarray')
def _():
    """import java.util.ArrayList;
import java.util.List;
IMPORT
// An array returned by an uninstrumented JDK call is read before the assert (bounds guard on an
// untracked array; regression test for the phantom bounds-guard bug).
public class Main {
    public static void main(String[] args) {
AB        List<Integer> list = new ArrayList<Integer>();
        list.add(3);
        list.add(5);
        Object[] arr = list.toArray();
        int x = (Integer) arr[1];
        if (b == 7) {
            if (@HIT(a + x - 5)@) assert false;
        }
    }
}
"""


@task('jdk-getmethods')
def _():
    """import java.lang.reflect.Method;
IMPORT
// Class.getMethods() returns an array the executor does not track; it is read before the assert.
public class Main {
    public static void main(String[] args) {
AB        Method[] ms = Main.class.getMethods();
        int n = ms.length;
        String name = ms[0].getName();
        if (b == 7) {
            if (@HIT(a)@) assert false;
        }
        if (n > 3) n--;
    }
}
"""


# --- implicit exceptions unwinding across frames -----------------------------------------------

@task('arith-catch-local')
def _():
    """IMPORT
// The assert is in a catch (ArithmeticException) in the method that divides.
public class Main {
    public static void main(String[] args) {
AB        int r;
        try {
            r = 100 / (b - 7);
        } catch (ArithmeticException e) {
            if (@HIT(a)@) assert false;
            r = 0;
        }
        if (r > 50) r--;
    }
}
"""


@task('arith-catch-up1')
def _():
    """IMPORT
// The assert is in a catch (ArithmeticException) one frame above the division.
public class Main {
    static int div(int x, int y) {
        int q = x / y;
        if (q > 10) q--;
        return q;
    }

    public static void main(String[] args) {
AB        int r;
        try {
            r = div(100, b - 7);
        } catch (ArithmeticException e) {
            if (@HIT(a)@) assert false;
            r = 0;
        }
        if (r > 50) r--;
    }
}
"""


@task('arith-catch-up2')
def _():
    """IMPORT
// The assert is in a catch (ArithmeticException) two frames above the division.
public class Main {
    static int div(int x, int y) {
        int q = x / y;
        if (q > 10) q--;
        return q;
    }

    static int mid(int x, int y) {
        int r = div(x, y);
        if (r < 0) r = -r;
        return r;
    }

    public static void main(String[] args) {
AB        int r;
        try {
            r = mid(100, b - 7);
        } catch (ArithmeticException e) {
            if (@HIT(a)@) assert false;
            r = 0;
        }
        if (r > 50) r--;
    }
}
"""


@task('bounds-catch-up1')
def _():
    """IMPORT
// The assert is in a catch (ArrayIndexOutOfBoundsException) one frame above the array read.
public class Main {
    static final int[] TABLE = {1, 2, 3};

    static int get(int i) {
        int v = TABLE[i];
        if (v > 1) v--;
        return v;
    }

    public static void main(String[] args) {
AB        int r;
        try {
            r = get(b);
        } catch (ArrayIndexOutOfBoundsException e) {
            if (@HIT(a)@) assert false;
            r = 0;
        }
        if (r > 1) r--;
    }
}
"""


@task('bounds-catch-up2')
def _():
    """IMPORT
// The assert is in a catch (ArrayIndexOutOfBoundsException) two frames above the array read.
public class Main {
    static final int[] TABLE = {1, 2, 3};

    static int get(int i) {
        int v = TABLE[i];
        if (v > 1) v--;
        return v;
    }

    static int lookup(int i) {
        int v = get(i);
        if (v < 0) v = 0;
        return v;
    }

    public static void main(String[] args) {
AB        int r;
        try {
            r = lookup(b);
        } catch (ArrayIndexOutOfBoundsException e) {
            if (@HIT(a)@) assert false;
            r = 0;
        }
        if (r > 1) r--;
    }
}
"""


@task('arith-catch-generic')
def _():
    """IMPORT
// The division's ArithmeticException is caught as RuntimeException one frame up.
public class Main {
    static int div(int x, int y) {
        return x / y;
    }

    public static void main(String[] args) {
AB        int r;
        try {
            r = div(100, b - 7);
            if (r > 3) r--;
        } catch (RuntimeException e) {
            if (@HIT(a)@) assert false;
            r = 0;
        }
        if (r > 50) r--;
    }
}
"""


# --- exceptions SWAT has no guard branch for ---------------------------------------------------

@task('npe-catch-local')
def _():
    """IMPORT
// The assert is in a catch (NullPointerException) in the method that dereferences.
public class Main {
    static class Box {
        int v = 3;
    }

    public static void main(String[] args) {
AB        Box box = b == 7 ? null : new Box();
        int r;
        try {
            r = box.v;
            if (r > 2) r--;
        } catch (NullPointerException e) {
            if (@HIT(a)@) assert false;
            r = 0;
        }
        if (r > 50) r--;
    }
}
"""


@task('npe-catch-up1')
def _():
    """IMPORT
// The assert is in a catch (NullPointerException) one frame above the dereference.
public class Main {
    static class Box {
        int v = 3;
    }

    static int read(Box box) {
        int v = box.v;
        if (v > 2) v--;
        return v;
    }

    public static void main(String[] args) {
AB        Box box = b == 7 ? null : new Box();
        int r;
        try {
            r = read(box);
        } catch (NullPointerException e) {
            if (@HIT(a)@) assert false;
            r = 0;
        }
        if (r > 50) r--;
    }
}
"""


@task('cce-catch')
def _():
    """IMPORT
// The assert is in a catch (ClassCastException).
public class Main {
    static class A {
    }

    static class B extends A {
        int v = 3;
    }

    public static void main(String[] args) {
AB        A o = b == 7 ? new A() : new B();
        int r;
        try {
            B bb = (B) o;
            r = bb.v;
            if (r > 2) r--;
        } catch (ClassCastException e) {
            if (@HIT(a)@) assert false;
            r = 0;
        }
        if (r > 50) r--;
    }
}
"""


# --- static initializers -----------------------------------------------------------------------

CLINIT = '''    static int input;

    static class Late {
        static int K;

        static {
            if (@HIT(Main.input)@) assert false;
            K = 1;
        }

        static int get() {
            return K;
        }
    }
'''


@task('clinit-static-call')
def _():
    """IMPORT
// The assert is in the static initializer of a class first used (static call) on an
// input-dependent path.
public class Main {
CLINIT
    public static void main(String[] args) {
AB        input = a;
        int r = 0;
        if (b == 7) {
            r = Late.get();
        }
        if (r > 3) r--;
    }
}
"""


@task('clinit-new')
def _():
    """IMPORT
// The assert is in the static initializer of a class first used (new) on an input-dependent path.
public class Main {
CLINIT
    public static void main(String[] args) {
AB        input = a;
        Object o = null;
        if (b == 7) {
            o = new Late();
        }
        if (o != null) input++;
    }
}
"""


@task('clinit-field')
def _():
    """IMPORT
// The assert is in the static initializer of a class first used (static field read) on an
// input-dependent path.
public class Main {
CLINIT
    public static void main(String[] args) {
AB        input = a;
        int r = 0;
        if (b == 7) {
            r = Late.K;
        }
        if (r > 3) r--;
    }
}
"""


@task('clinit-in-callee')
def _():
    """IMPORT
// The assert is in a static initializer triggered inside a callee that has no branches of its own.
public class Main {
CLINIT
    static int touch() {
        return Late.get() + 1;
    }

    public static void main(String[] args) {
AB        input = a;
        int r = 0;
        if (b == 7) {
            r = touch();
        }
        if (r > 3) r--;
    }
}
"""


# --- switch on String and enum -----------------------------------------------------------------

@task('string-switch')
def _():
    """IMPORT
// A switch on a String (hashCode lookupswitch + equals branches) selects the asserting case.
public class Main {
    public static void main(String[] args) {
AB        String cmd = b == 1 ? "start" : b == 7 ? "stop" : "status";
        int r;
        switch (cmd) {
            case "start": r = 1; break;
            case "stop":
                if (@HIT(a)@) assert false;
                r = 2;
                break;
            case "status": r = 3; break;
            default: r = 0;
        }
        if (r > 2) r--;
    }
}
"""


@task('string-switch-nondet', witness=[('string', 'stop'), ('int', 1001)])
def _():
    """IMPORT
// A switch on a nondet String selects the asserting case.
public class Main {
    public static void main(String[] args) {
        String cmd = Verifier.nondetString();
        int a = Verifier.nondetInt();
        int r;
        switch (cmd) {
            case "start": r = 1; break;
            case "stop":
                if (@HIT(a)@) assert false;
                r = 2;
                break;
            case "status": r = 3; break;
            default: r = 0;
        }
        if (r > 2) r--;
    }
}
"""


@task('enum-switch')
def _():
    """IMPORT
// A switch on an enum (synthetic $SwitchMap class with its own <clinit>) selects the asserting case.
public class Main {
    enum Op { START, STOP, STATUS }

    public static void main(String[] args) {
AB        Op op = b == 1 ? Op.START : b == 7 ? Op.STOP : Op.STATUS;
        int r;
        switch (op) {
            case START: r = 1; break;
            case STOP:
                if (@HIT(a)@) assert false;
                r = 2;
                break;
            default: r = 3;
        }
        if (r > 2) r--;
    }
}
"""


# --- try/finally -------------------------------------------------------------------------------

@task('finally-exits')
def _():
    """IMPORT
// try/finally with return and throw inside try: javac copies the finally block (with its branch)
// onto each exit path. The assert is behind the throwing exit.
public class Main {
    static int cnt;

    static int f(int a, int b) {
        try {
            if (b == 8) return 1;
            if (b == 7) throw new IllegalStateException();
            return 0;
        } finally {
            cnt++;
            if (a > 50) cnt++;
        }
    }

    public static void main(String[] args) {
AB        int r;
        try {
            r = f(a, b);
        } catch (IllegalStateException e) {
            r = 2;
        }
        if (r == 2) {
            if (@HIT(a)@) assert false;
        }
    }
}
"""


@task('finally-assert')
def _():
    """IMPORT
// The assert is inside a finally block, which javac copies onto every exit path of try.
public class Main {
    static int cnt;

    static void g(int a, int b) {
        try {
            if (b == 7) return;
            cnt++;
            if (b == 8) throw new IllegalStateException();
        } finally {
            if (b == 7) {
                if (@HIT(a)@) assert false;
            }
        }
    }

    public static void main(String[] args) {
AB        try {
            g(a, b);
        } catch (IllegalStateException e) {
            cnt--;
        }
    }
}
"""


# --- reference comparisons ---------------------------------------------------------------------

@task('ref-eq')
def _():
    """IMPORT
// Object == before the assert (rewritten to UtilInstrumented.refEquals, which adds branch events).
public class Main {
    public static void main(String[] args) {
AB        Object o1 = new Object();
        Object o2 = b == 7 ? o1 : new Object();
        if (o1 == o2) {
            if (@HIT(a)@) assert false;
        }
    }
}
"""


@task('ref-ne-chain')
def _():
    """IMPORT
// Several object != comparisons, then branches, then the assert.
public class Main {
    public static void main(String[] args) {
AB        Object o1 = new Object();
        Object o2 = b == 7 ? o1 : new Object();
        Object o3 = new Object();
        int r = 0;
        if (o1 != o3) r++;
        if (o2 != o3) r++;
        if (a > 5) r++;
        if (o1 != o2) return;
        if (r == 3) {
            if (@HIT(a)@) assert false;
        }
    }
}
"""


# --- lambdas and streams -----------------------------------------------------------------------

@task('lambda-predicate')
def _():
    """import java.util.function.IntPredicate;
IMPORT
// The assert condition is evaluated by a lambda (invokedynamic) created in main.
public class Main {
    public static void main(String[] args) {
AB        IntPredicate p = x -> @HIT(x)@;
        if (b == 7) {
            if (p.test(a)) assert false;
        }
    }
}
"""


@task('lambda-consumer')
def _():
    """import java.util.function.IntConsumer;
IMPORT
// The assert is inside a lambda created in main and called on an input-dependent path.
public class Main {
    public static void main(String[] args) {
AB        IntConsumer check = x -> {
            if (@HIT(x)@) assert false;
        };
        if (b == 7) check.accept(a);
        if (a > 3) a--;
    }
}
"""


@task('lambda-static-field')
def _():
    """import java.util.function.IntConsumer;
IMPORT
// The assert is inside a lambda stored in a static field (created in <clinit>) and called on an
// input-dependent path.
public class Main {
    static final IntConsumer CHECK = x -> {
        if (@HIT(x)@) assert false;
    };

    public static void main(String[] args) {
AB        if (b == 7) CHECK.accept(a);
        if (a > 3) a--;
    }
}
"""


@task('stream-foreach')
def _():
    """import java.util.stream.IntStream;
IMPORT
// The asserting method is called back from JDK stream code through a method reference.
public class Main {
    static void check(int x) {
        if (@HIT(x)@) assert false;
    }

    public static void main(String[] args) {
AB        if (b == 7) {
            IntStream.of(a).forEach(Main::check);
        }
        if (a > 3) a--;
    }
}
"""


# --- reflection --------------------------------------------------------------------------------

@task('reflection-invoke')
def _():
    """import java.lang.reflect.Method;
IMPORT
// The asserting method is called through Method.invoke on an input-dependent path.
public class Main {
    public static void check(int x) {
        if (@HIT(x)@) assert false;
    }

    public static void main(String[] args) throws Exception {
AB        Method m = Main.class.getMethod("check", int.class);
        if (b == 7) {
            m.invoke(null, a);
        }
        if (a > 3) a--;
    }
}
"""


@task('reflection-desync', witness=ints([1001]))
def _():
    """import java.lang.reflect.Method;
IMPORT
// Method.invoke runs a method with branches unconditionally; main has a branch of its own after
// the call, which the walk may pair with the callee's branches.
public class Main {
    static int cnt;

    public static void check(int x) {
        if (@HIT(x)@) assert false;
    }

    public static void main(String[] args) throws Exception {
        int a = Verifier.nondetInt();
        Method m = Main.class.getMethod("check", int.class);
        m.invoke(null, a);
        if (a > 3) cnt++;
        if (a > 5) cnt++;
    }
}
"""


# --- recursion ---------------------------------------------------------------------------------

@task('recursion-depth', witness=ints([1001, 4]))
def _():
    """IMPORT
// The assert is at an input-dependent recursion depth (b = 4).
public class Main {
    static void rec(int depth, int a, int b) {
        if (depth == b && depth > 3) {
            if (@HIT(a)@) assert false;
            return;
        }
        if (depth < 6) rec(depth + 1, a, b);
    }

    public static void main(String[] args) {
AB        rec(0, a, b);
    }
}
"""


@task('recursion-mutual', witness=ints([1001, 5]))
def _():
    """IMPORT
// Mutual recursion; the assert is only reachable at an odd depth b > 3 (b = 5).
public class Main {
    static void even(int depth, int a, int b) {
        if (depth < 8) odd(depth + 1, a, b);
    }

    static void odd(int depth, int a, int b) {
        if (depth == b && depth > 3) {
            if (@HIT(a)@) assert false;
            return;
        }
        if (depth < 8) even(depth + 1, a, b);
    }

    public static void main(String[] args) {
AB        even(0, a, b);
    }
}
"""


# --- unusual bytecode: default methods, anonymous and inner classes, synchronized ---------------

@task('default-method')
def _():
    """IMPORT
// The assert is in an interface default method, called on a class that does not override it.
public class Main {
    interface Checker {
        default void check(int a) {
            if (@HIT(a)@) assert false;
        }
    }

    static class Impl implements Checker {
    }

    static class Other implements Checker {
        int cnt;

        public void check(int a) {
            cnt++;
        }
    }

    public static void main(String[] args) {
AB        if (b == 7) {
            new Impl().check(a);
        } else {
            new Other().check(a);
        }
        if (a > 3) a--;
    }
}
"""


@task('inherited-static')
def _():
    """IMPORT
// The assert is in a static method called through a subclass that only inherits it
// (invokestatic Main$Sub.check, declared in Main$Base). The extractor found no Main$Sub.check
// in its view and left the call a library leaf: no CALL edge, no assertion point behind it.
public class Main {
    static class Base {
        static void check(int a) {
            if (@HIT(a)@) assert false;
        }
    }

    static class Sub extends Base {
    }

    public static void main(String[] args) {
AB        if (b == 7) {
            Sub.check(a);
        }
        if (a > 3) a--;
    }
}
"""


@task('super-grandparent')
def _():
    """IMPORT
// The assert is in an instance method declared two classes up and called with super.check(a):
// javac names the direct superclass (invokespecial Main$Mid.check), which does not declare it.
public class Main {
    static class Base {
        void check(int a) {
            if (@HIT(a)@) assert false;
        }
    }

    static class Mid extends Base {
    }

    static class Leaf extends Mid {
        int cnt;

        void check(int a) {
            cnt++;
        }

        void run(int a) {
            super.check(a);
        }
    }

    public static void main(String[] args) {
AB        if (b == 7) {
            new Leaf().run(a);
        }
        if (a > 3) a--;
    }
}
"""


@task('super-default')
def _():
    """IMPORT
// The assert is in an interface default method reached with super.check(a) from a subclass of
// the implementing class: invokespecial Main$Impl.check, which resolves to Main$Checker.check.
public class Main {
    interface Checker {
        default void check(int a) {
            if (@HIT(a)@) assert false;
        }
    }

    static class Impl implements Checker {
    }

    static class Sub extends Impl {
        int cnt;

        public void check(int a) {
            cnt++;
        }

        void run(int a) {
            super.check(a);
        }
    }

    public static void main(String[] args) {
AB        if (b == 7) {
            new Sub().run(a);
        }
        if (a > 3) a--;
    }
}
"""


@task('anonymous-class')
def _():
    """IMPORT
// The assert is in an anonymous class's run(), called on an input-dependent path.
public class Main {
    static int input;

    public static void main(String[] args) {
AB        input = a;
        Runnable r = new Runnable() {
            public void run() {
                if (@HIT(input)@) assert false;
            }
        };
        if (b == 7) r.run();
        if (a > 3) a--;
    }
}
"""


@task('anonymous-static-field')
def _():
    """IMPORT
// The assert is in an anonymous class stored in a static field (receiver read from a field).
public class Main {
    static int input;

    static final Runnable CHECK = new Runnable() {
        public void run() {
            if (@HIT(input)@) assert false;
        }
    };

    public static void main(String[] args) {
AB        input = a;
        if (b == 7) CHECK.run();
        if (a > 3) a--;
    }
}
"""


@task('inner-accessor')
def _():
    """IMPORT
// An inner class reads a private field and calls a private method of its outer class through
// javac's synthetic access$ methods (Java 8 target).
public class Main {
    private int limit = 100000;

    private boolean inRange(int a) {
        return a > 1000;
    }

    class Inner {
        void check(int a) {
            if (inRange(a) && a < limit) {
                if (@HIT(a)@) assert false;
            }
        }
    }

    public static void main(String[] args) {
AB        Main m = new Main();
        Main.Inner in = m.new Inner();
        if (b == 7) in.check(a);
        if (a > 3) a--;
    }
}
"""


@task('synchronized-block')
def _():
    """IMPORT
// The assert is inside a synchronized block (monitorexit exception handler) and a synchronized
// method.
public class Main {
    static final Object LOCK = new Object();
    static int cnt;

    static synchronized void bump(int a) {
        if (a > 3) cnt++;
    }

    public static void main(String[] args) {
AB        bump(a);
        synchronized (LOCK) {
            if (b == 7) {
                if (@HIT(a)@) assert false;
            }
        }
        if (a > 5) cnt++;
    }
}
"""


@task('synchronized-throw')
def _():
    """IMPORT
// An ArithmeticException leaves a synchronized block (through its catch-any handler, which
// rethrows) and is caught outside, where the assert is.
public class Main {
    static final Object LOCK = new Object();

    public static void main(String[] args) {
AB        int r;
        try {
            synchronized (LOCK) {
                r = 100 / (b - 7);
                if (r > 3) r--;
            }
        } catch (ArithmeticException e) {
            if (@HIT(a)@) assert false;
            r = 0;
        }
        if (r > 50) r--;
    }
}
"""


# --- narrowing tasks (added after the first runs) ------------------------------------------------
# The lambda and reflection pairs above lose the symbolic argument in the JDK frames between the
# call and the callee, so SWAT misses the violation even without pruning. These variants pass the
# input through a static field instead, which keeps it symbolic, to separate that executor
# limitation from what pruning does.

@task('lambda-static-field-noarg')
def _():
    """IMPORT
// The assert is inside a no-argument lambda stored in a static field; it reads the input from a
// static field, so no argument passes through JDK frames.
public class Main {
    static int input;

    static final Runnable CHECK = () -> {
        if (@HIT(input)@) assert false;
    };

    public static void main(String[] args) {
AB        input = a;
        if (b == 7) CHECK.run();
        if (a > 3) a--;
    }
}
"""


@task('lambda-local-noarg')
def _():
    """IMPORT
// As lambda-static-field-noarg, but the lambda is created in main (invokedynamic in the graph).
public class Main {
    static int input;

    public static void main(String[] args) {
AB        input = a;
        Runnable check = () -> {
            if (@HIT(input)@) assert false;
        };
        if (b == 7) check.run();
        if (a > 3) a--;
    }
}
"""


@task('reflection-noarg')
def _():
    """import java.lang.reflect.Method;
IMPORT
// The asserting no-argument method is called through Method.invoke; it reads the input from a
// static field.
public class Main {
    static int input;

    public static void check() {
        if (@HIT(input)@) assert false;
    }

    public static void main(String[] args) throws Exception {
AB        input = a;
        Method m = Main.class.getMethod("check");
        if (b == 7) {
            m.invoke(null);
        }
        if (a > 3) a--;
    }
}
"""


# Exceptions thrown where the graph has no edge for them, caught by the application.

@task('library-throw-catch')
def _():
    """IMPORT
// A JDK method (Integer.parseInt) throws, and the application catches it: the usual way CLI tools
// handle a malformed argument. The assert is in the handler.
public class Main {
    public static void main(String[] args) {
AB        String arg = b == 7 ? "x7" : "12";
        int v;
        try {
            v = Integer.parseInt(arg);
        } catch (NumberFormatException e) {
            if (@HIT(a)@) assert false;
            v = 0;
        }
        if (v > 5) v--;
    }
}
"""


@task('cce-catch-up1')
def _():
    """IMPORT
// The assert is in a catch (ClassCastException) one frame above the cast.
public class Main {
    static class A {
    }

    static class B extends A {
        int v = 3;
    }

    static int unwrap(A o) {
        B bb = (B) o;
        int r = bb.v;
        if (r > 2) r--;
        return r;
    }

    public static void main(String[] args) {
AB        A o = b == 7 ? new A() : new B();
        int r;
        try {
            r = unwrap(o);
        } catch (ClassCastException e) {
            if (@HIT(a)@) assert false;
            r = 0;
        }
        if (r > 50) r--;
    }
}
"""


@task('explicit-throw-generic-catch')
def _():
    """IMPORT
// Control: an explicit throw of IllegalStateException one frame down, caught as RuntimeException.
// The graph models explicit throws, so this one must work.
public class Main {
    static int check(int b) {
        if (b == 7) throw new IllegalStateException();
        return b;
    }

    public static void main(String[] args) {
AB        int r;
        try {
            r = check(b);
        } catch (RuntimeException e) {
            if (@HIT(a)@) assert false;
            r = 0;
        }
        if (r > 50) r--;
    }
}
"""


@task('clinit-unconditional')
def _():
    """IMPORT
// Control for the clinit pairs: the class is first used on every path, so its <clinit> runs in
// the first round, inside the masked part of the walk. Only the input-dependent first use fails.
public class Main {
CLINIT
    public static void main(String[] args) {
AB        input = a;
        int r = Late.get();
        if (b == 7) r++;
        if (r > 3) r--;
    }
}
"""


# Executor limitations that give false SAFE verdicts without pruning too (controls: both
# configurations must agree on them).

@task('exec-system-exit')
def _():
    """IMPORT
// The first run (b = 0) ends in System.exit before the assert.
public class Main {
    public static void main(String[] args) {
AB        if (b != 7) {
            System.exit(0);
        }
        if (@HIT(a)@) assert false;
    }
}
"""


@task('exec-system-exit-late')
def _():
    """IMPORT
// As exec-system-exit, but a branch on the input is recorded before the exit.
public class Main {
    static int cnt;

    public static void main(String[] args) {
AB        if (a > 3) cnt++;
        if (b != 7) {
            System.exit(0);
        }
        if (@HIT(a)@) assert false;
    }
}
"""


@task('exec-object-array-index', witness=ints([1001, 2]))
def _():
    """IMPORT
// An object read from an array at an input-dependent index decides whether the assert is reached.
public class Main {
    static class C {
        final int k;

        C(int k) {
            this.k = k;
        }
    }

    static final C[] TABLE = {new C(0), new C(0), new C(7)};

    public static void main(String[] args) {
AB        if (b >= 0 && b < TABLE.length) {
            if (TABLE[b].k == 7) {
                if (@HIT(a)@) assert false;
            }
        }
    }
}
"""


@task('exec-int-array-index', witness=ints([1001, 2]))
def _():
    """IMPORT
// Control for exec-object-array-index: the same with an int array.
public class Main {
    static final int[] TABLE = {0, 0, 7};

    public static void main(String[] args) {
AB        if (b >= 0 && b < TABLE.length) {
            if (TABLE[b] == 7) {
                if (@HIT(a)@) assert false;
            }
        }
    }
}
"""


@task('exec-string-char', witness=[('string', '-'), ('int', 1001)])
def _():
    """IMPORT
// Z3 may solve s.charAt(0) == '-' with a supplementary code point (e.g. U+2002D): the executor
// encodes charAt as the code point truncated to 16 bits, and String inputs have no range bound,
// so the next run diverges.
public class Main {
    public static void main(String[] args) {
        String s = Verifier.nondetString();
        int a = Verifier.nondetInt();
        if (s.length() == 1 && s.charAt(0) == '-') {
            if (@HIT(a)@) assert false;
        }
    }
}
"""

@task('exec-stringbuilder-setlength', witness=[('string', 'ab'), ('int', 1001)])
def _():
    """IMPORT
// A StringBuilder is reused with setLength(0), as parsers do between fields.
public class Main {
    public static void main(String[] args) {
        String s = Verifier.nondetString();
        int a = Verifier.nondetInt();
        StringBuilder sb = new StringBuilder();
        sb.append(s);
        sb.setLength(0);
        sb.append('x');
        if (sb.length() == 1 && s.length() == 2) {
            if (@HIT(a)@) assert false;
        }
    }
}
"""


@task('exec-equal-string-inputs', witness=[('string', ''), ('string', 'x'), ('int', 1001)])
def _():
    """IMPORT
// Two String inputs that the solver may set to the same value (here both empty at first): each
// must keep its own symbolic variable.
public class Main {
    public static void main(String[] args) {
        String s = Verifier.nondetString();
        String t = Verifier.nondetString();
        int a = Verifier.nondetInt();
        if (s.length() == 0 && t.length() == 1) {
            if (@HIT(a)@) assert false;
        }
    }
}
"""


@task('exec-indexof-negative-from', witness=[('string', 'a'), ('int', -6), ('int', 1001)])
def _():
    """IMPORT
// String.indexOf(String, int) treats a negative fromIndex as 0.
public class Main {
    public static void main(String[] args) {
        String s = Verifier.nondetString();
        int from = Verifier.nondetInt();
        int a = Verifier.nondetInt();
        if (from < -5 && s.indexOf("a", from) == 0) {
            if (@HIT(a)@) assert false;
        }
    }
}
"""


@task('explore-given-up-tochararray-len', witness=[('string', 'abcdefg'), ('int', 1001)])
def _():
    """IMPORT
// toCharArray() pins the length of s (the array's length is concrete), and every run of a
// solution for the pin's other side diverges, so the explorer gives the pin up. A given-up branch
// rules out SAFE unless some run reaches its side; the branch's own solved marker counted as that
// (false SAFE before fix/given-up-self-coverage).
public class Main {
    public static void main(String[] args) {
        String s = Verifier.nondetString();
        int a = Verifier.nondetInt();
        char[] c = s.toCharArray();
        if (c.length == 7) {
            if (@HIT(a)@) assert false;
        }
    }
}
"""


@task('explore-given-up-tochararray-contains', witness=[('string', '<bad/>'), ('int', 1001)])
def _():
    """IMPORT
// As explore-given-up-tochararray-len, but the length pin is only implied: s.contains() needs
// six chars or more, a length the pinned runs never have.
public class Main {
    public static void main(String[] args) {
        String s = Verifier.nondetString();
        int a = Verifier.nondetInt();
        char[] c = s.toCharArray();
        if (s.contains("<bad/>")) {
            if (@HIT(a)@) assert false;
        }
    }
}
"""


@task('npe-in-callee-branch')
def _():
    """IMPORT
// Whether the callee dereferences null is decided by a branch inside the callee; the
// NullPointerException is caught in main, where the assert is.
public class Main {
    static class Box {
        int v = 3;
    }

    static int read(Box box, int b) {
        Box x = b == 7 ? null : box;
        int v = x.v;
        if (v > 2) v--;
        return v;
    }

    public static void main(String[] args) {
AB        int r;
        try {
            r = read(new Box(), b);
        } catch (NullPointerException e) {
            if (@HIT(a)@) assert false;
            r = 0;
        }
        if (r > 50) r--;
    }
}
"""


@task('error-in-initializer-catch')
def _():
    """IMPORT
// A static initializer throws on b == 7; the ExceptionInInitializerError (an Error) is caught as
// Error in main, where the assert is.
public class Main {
    static int input;

    static class Late {
        static int K;

        static {
            if (Main.input == 7) throw new IllegalStateException();
            K = 1;
        }
    }

    public static void main(String[] args) {
AB        input = b;
        int r;
        try {
            r = Late.K;
        } catch (Error e) {
            if (@HIT(a)@) assert false;
            r = 0;
        }
        if (r > 50) r--;
    }
}
"""


@task('finally-npe')
def _():
    """IMPORT
// A NullPointerException leaves a try block with a finally (a catch-any handler in bytecode); the
// assert is in the finally block. main catches the exception afterwards.
public class Main {
    static class Box {
        int v = 3;
    }

    static int read(Box box, int a) {
        try {
            return box.v;
        } finally {
            if (box == null) {
                if (@HIT(a)@) assert false;
            }
        }
    }

    public static void main(String[] args) {
AB        Box box = b == 7 ? null : new Box();
        int r;
        try {
            r = read(box, a);
        } catch (NullPointerException e) {
            r = 0;
        }
        if (r > 50) r--;
    }
}
"""


@task('npe-recursive-catch')
def _():
    """IMPORT
// A recursive method dereferences null at depth 3 (b == 7); only the activation at depth 2 has a
// handler around its recursive call, with the assert. Resuming the walk must pick that frame.
public class Main {
    static class Box {
        int v = 3;
    }

    static int rec(int depth, int a, int b) {
        if (depth == 3) {
            Box x = b == 7 ? null : new Box();
            return x.v;
        }
        if (depth == 2) {
            try {
                return rec(depth + 1, a, b);
            } catch (NullPointerException e) {
                if (@HIT(a)@) assert false;
                return 0;
            }
        }
        return rec(depth + 1, a, b) + 1;
    }

    public static void main(String[] args) {
AB        int r = rec(0, a, b);
        if (r > 50) r--;
    }
}
"""


@task('npe-handler-in-callee')
def _():
    """IMPORT
// The last branch before the null dereference is in main, but the handler is in a callee entered
// after it: the walk cannot know that callee's call site and must give up instead.
public class Main {
    static class Box {
        int v = 3;
    }

    static int read(Box box) {
        return box.v;
    }

    static int guarded(Box box, int a) {
        try {
            return read(box);
        } catch (NullPointerException e) {
            if (@HIT(a)@) assert false;
            return 0;
        }
    }

    public static void main(String[] args) {
AB        Box box = b == 7 ? null : new Box();
        int r = guarded(box, a);
        if (r > 50) r--;
    }
}
"""


@task('library-callback')
def _():
    """import java.io.IOException;
import java.io.PushbackReader;
import java.io.Reader;
IMPORT
// Library code calls back into application code: PushbackReader.read() calls the application's
// Reader, whose read() branches. The graph has the call as a plain library call, so the walk has
// to step over the callback's branches (from nanoxml, java-ranger-regression).
public class Main {
    static class Chars extends Reader {
        private final int[] data;
        private int next = 0;

        Chars(int[] data) {
            this.data = data;
        }

        public int read() {
            if (next >= data.length) {
                return -1;
            }
            int c = data[next];
            next = next + 1;
            return c > 100 ? 100 : c;
        }

        public int read(char[] buf, int off, int len) {
            return -1;
        }

        public void close() {
        }
    }

    public static void main(String[] args) throws IOException {
AB        PushbackReader in = new PushbackReader(new Chars(new int[] {b, 5}));
        int c = in.read();
        if (c == 7) {
            if (@HIT(a)@) assert false;
        }
        if (c > 50) c--;
    }
}
"""


@task('library-callback-throw')
def _():
    """import java.io.IOException;
import java.io.PushbackReader;
import java.io.Reader;
IMPORT
// As library-callback, but the callback throws: the exception comes out of the library call into
// the application's handler, where the assert is. (The input is read from a static field: an
// object handed to library code with symbolic fields counts as context loss.)
public class Main {
    static int first;

    static class Chars extends Reader {
        public int read() throws IOException {
            if (first == 7) {
                throw new IOException("end");
            }
            return first > 100 ? 100 : first;
        }

        public int read(char[] buf, int off, int len) {
            return -1;
        }

        public void close() {
        }
    }

    public static void main(String[] args) {
AB        first = b;
        int c;
        try {
            c = new PushbackReader(new Chars()).read();
        } catch (IOException e) {
            if (@HIT(a)@) assert false;
            c = 0;
        }
        if (c > 50) c--;
    }
}
"""


@task('library-callback-assert')
def _():
    """import java.io.IOException;
import java.io.PushbackReader;
import java.io.Reader;
IMPORT
// The assert is in application code that library code calls back (PushbackReader.read() calls
// the application's Reader), on an input-dependent path. The graph does not have the callback, so
// it treats the library call as unable to reach an assert. Known false SAFE with SA (RESULTS.md).
public class Main {
    static int input;

    static class Chars extends Reader {
        public int read() {
            if (@HIT(input)@) assert false;
            return 1;
        }

        public int read(char[] buf, int off, int len) {
            return -1;
        }

        public void close() {
        }
    }

    public static void main(String[] args) throws IOException {
AB        input = a;
        if (b == 7) {
            new PushbackReader(new Chars()).read();
        }
        if (a > 3) a--;
    }
}
"""


@task('lambda-iface-clinit')
def _():
    """IMPORT
// Creating a lambda initializes the superinterfaces of its functional interface that declare a
// default method (JVMS 5.5): here Base, whose static initializer reaches the assert. The
// invokedynamic is the only trigger of that initializer, so it has to count as one
// (ClinitTargets); creating the lambda is not a callback (NoCallbackModel R3).
public class Main {
    static int input;

    static class Helper {
        static int k() {
            if (@HIT(input)@) assert false;
            return 1;
        }
    }

    interface Base {
        int K = Helper.k();

        default int base() {
            return K;
        }
    }

    interface Fn extends Base {
        int apply(int x);
    }

    public static void main(String[] args) {
AB        input = a;
        if (b == 7) {
            Fn f = x -> x + 1;
        }
        if (a > 3) a--;
    }
}
"""


@task('print-setout-callback')
def _():
    """import java.io.OutputStream;
import java.io.PrintStream;
IMPORT
// System.out is replaced by a PrintStream over an application OutputStream, so println calls
// back into the application. A println on the JVM's own System.out runs only JDK code, which the
// extractor may assume only if nothing can replace System.out (NoCallbackModel R4).
public class Main {
    static int input;

    static class AppOut extends OutputStream {
        public void write(int c) {
            if (@HIT(input)@) assert false;
        }
    }

    public static void main(String[] args) {
AB        input = a;
        System.setOut(new PrintStream(new AppOut()));
        if (b == 7) {
            System.out.println("x");
        }
        if (a > 3) a--;
    }
}
"""


@task('super-ctor-callback')
def _():
    """IMPORT
// Throwable's constructor calls fillInStackTrace(), which an application exception overrides:
// super(message) from its constructor calls back. A JDK exception's constructor with a message
// runs only JDK code (NoCallbackModel R5), but only on an object created with new, not as super.
public class Main {
    static int input;

    static class Failure extends RuntimeException {
        Failure(String message) {
            super(message);
        }

        public synchronized Throwable fillInStackTrace() {
            if (@HIT(input)@) assert false;
            return this;
        }
    }

    public static void main(String[] args) {
AB        input = a;
        if (b == 7) {
            try {
                throw new Failure("seven");
            } catch (Failure f) {
                a++;
            }
        }
        if (a > 3) a--;
    }
}
"""


@task('append-object-callback')
def _():
    """IMPORT
// StringBuilder.append(Object) converts its argument with toString(), which calls back for an
// application object. Appending a String runs only JDK code (NoCallbackModel R1'), so the model
// has to tell the argument apart by what it is, not by the declared parameter type.
public class Main {
    static int input;

    static class Item {
        public String toString() {
            if (@HIT(input)@) assert false;
            return "item";
        }
    }

    public static void main(String[] args) {
AB        input = a;
        StringBuilder sb = new StringBuilder();
        Object text = "text";
        Object item = new Item();
        sb.append(text);
        if (b == 7) {
            sb.append(item);
        }
        if (a > 3) a--;
    }
}
"""


@task('hash-callback')
def _():
    """import java.util.HashMap;
IMPORT
// HashMap.put calls the key's hashCode(), which calls back for an application key. Collections
// are not in the built-in no-callback model (NoCallbackModel).
public class Main {
    static int input;

    static class Key {
        public int hashCode() {
            if (@HIT(input)@) assert false;
            return 1;
        }
    }

    public static void main(String[] args) {
AB        input = a;
        HashMap<Object, Integer> map = new HashMap<>();
        Key key = new Key();
        if (b == 7) {
            map.put(key, 1);
        }
        if (a > 3) a--;
    }
}
"""


@task('methodref-clinit-callback')
def _():
    """import java.util.stream.IntStream;
IMPORT
// Library code runs the method reference Foo::m; running it initializes Foo (JVMS 5.5), whose
// static initializer reaches the assert. Creating the method reference names no class to
// initialize, and Foo.m reaches no assert itself, so the callback has to count through its class
// (ClinitTargets.mayReachTarget).
public class Main {
    static int input;

    static class Helper {
        static int k() {
            if (@HIT(input)@) assert false;
            return 1;
        }
    }

    static class Foo {
        static int K = Helper.k();

        static int m(int x) {
            return x;
        }
    }

    public static void main(String[] args) {
AB        input = a;
        if (b == 7) {
            IntStream.of(1).map(Foo::m).sum();
        }
        if (a > 3) a--;
    }
}
"""


# --- callbacks into the objects the program creates (cfg-extraction InstantiatedTypes) ----------
# The extractor counts a callback only if the program may create an object library code could call
# it on (a rapid type analysis from main). In each pair the object that calls back is created
# where the analysis has to look for it; a class that is never created (Never) also asserts, and
# does not count.

NEVER = '''    static class Never {
        public String toString() {
            assert false;
            return "never";
        }
    }
'''


@task('callback-unrelated-class')
def _():
    """IMPORT
// Never.toString asserts but no Never is ever created; Item, created on one path, reaches the
// assert through String.valueOf(Object). Only Item's callback may count (InstantiatedTypes).
public class Main {
    static int input;
NEVER
    static class Item {
        public String toString() {
            if (@HIT(input)@) assert false;
            return "item";
        }
    }

    public static void main(String[] args) {
AB        input = a;
        Object o = "text";
        if (b == 7) {
            o = new Item();
        }
        String s = String.valueOf(o);
        if (a > 3) a--;
    }
}
"""


@task('callback-entry-clinit')
def _():
    """IMPORT
// The object that calls back is created by the entry class's static initializer, which runs
// before main.
public class Main {
    static int input;
    static Object ITEM = new Item();
NEVER
    static class Item {
        public String toString() {
            if (@HIT(input)@) assert false;
            return "item";
        }
    }

    public static void main(String[] args) {
AB        input = a;
        if (b == 7) {
            String s = String.valueOf(ITEM);
        }
        if (a > 3) a--;
    }
}
"""


@task('callback-ctor-ref')
def _():
    """import java.util.Optional;
import java.util.function.Supplier;
IMPORT
// The object is created by library code running a constructor reference (Item::new); no `new
// Item` appears in the program.
public class Main {
    static int input;
NEVER
    static class Item {
        public String toString() {
            if (@HIT(input)@) assert false;
            return "item";
        }
    }

    public static void main(String[] args) {
AB        input = a;
        Supplier<Object> make = Item::new;
        Object o = Optional.empty().orElseGet(make);
        if (b == 7) {
            String s = String.valueOf(o);
        }
        if (a > 3) a--;
    }
}
"""


@task('callback-enum-literal')
def _():
    """import java.util.EnumSet;
IMPORT
// The enum constant (an anonymous subclass) is created by the enum's static initializer, which
// library code runs from the class literal (EnumSet.allOf); its toString reaches the assert.
public class Main {
    static int input;
NEVER
    enum Kind {
        A {
            public String toString() {
                if (@HIT(input)@) assert false;
                return "a";
            }
        }
    }

    public static void main(String[] args) {
AB        input = a;
        if (b == 7) {
            String s = EnumSet.allOf(Kind.class).toString();
        }
        if (a > 3) a--;
    }
}
"""


@task('callback-in-callback')
def _():
    """IMPORT
// The object that reaches the assert is created inside another callback (Maker.toString), which
// only library code calls.
public class Main {
    static int input;
NEVER
    static class Item {
        public String toString() {
            if (@HIT(input)@) assert false;
            return "item";
        }
    }

    static class Maker {
        public String toString() {
            return String.valueOf(new Item());
        }
    }

    public static void main(String[] args) {
AB        input = a;
        Object maker = new Maker();
        if (b == 7) {
            String s = String.valueOf(maker);
        }
        if (a > 3) a--;
    }
}
"""


@task('callback-nondet-object')
def _():
    """import org.sosy_lab.sv_benchmarks.ObjectFactory;
IMPORT
// The object comes from Verifier.nondetObject, which calls the factory: the factory creates it.
public class Main {
    static int input;
NEVER
    static class Item {
        public String toString() {
            if (@HIT(input)@) assert false;
            return "item";
        }
    }

    static class Factory implements ObjectFactory<Object> {
        public Object createObject() {
            return new Item();
        }
    }

    public static void main(String[] args) {
AB        input = a;
        Object o = Verifier.nondetObject(Object.class, new Factory());
        if (b == 7) {
            String s = String.valueOf(o);
        }
        if (a > 3) a--;
    }
}
"""


@task('callback-reflect-instantiate')
def _():
    """IMPORT
// The object is created by reflection: the analysis cannot follow it and must give up (open).
public class Main {
    static int input;
NEVER
    static class Item {
        public String toString() {
            if (@HIT(input)@) assert false;
            return "item";
        }
    }

    public static void main(String[] args) throws Exception {
AB        input = a;
        Object o = Item.class.getDeclaredConstructor().newInstance();
        if (b == 7) {
            String s = String.valueOf(o);
        }
        if (a > 3) a--;
    }
}
"""


@task('callback-inherited-open')
def _():
    """IMPORT
// Res.getBundle names Main$Res but runs ResourceBundle.getBundle, which loads the class named by
// a computed string and creates it: the analysis must check the code that runs, not the class
// the call names, and give up (open). Res is never created by the program itself.
public class Main {
    static int input;

    public static class Res extends java.util.ListResourceBundle {
        protected Object[][] getContents() {
            if (@HIT(input)@) assert false;
            return new Object[][] {{"k", "v"}};
        }
    }

    public static void main(String[] args) {
AB        input = a;
        if (b == 7) {
            String n = new StringBuilder("Main").append('$').append("Res").toString();
            Res r = (Res) Res.getBundle(n);
            r.getString("k");
        }
        if (a > 3) a--;
    }
}
"""


@task('methodref-virtual-callback')
def _():
    """import java.util.ArrayList;
import java.util.List;
IMPORT
// Library code runs the method reference Base::m on a Sub, which overrides m: the reference
// dispatches on its receiver, so Sub.m is a callback too, though no library method declares m.
public class Main {
    static int input;

    static class Base {
        void m() {
        }
    }

    static class Sub extends Base {
        void m() {
            if (@HIT(input)@) assert false;
        }
    }

    public static void main(String[] args) {
AB        input = a;
        List<Base> list = new ArrayList<Base>();
        list.add(new Sub());
        if (b == 7) {
            list.forEach(Base::m);
        }
        if (a > 3) a--;
    }
}
"""


# --- SWAT's instrumentation scope (cfg-extraction ApplicationScope) ------------------------------
# The helpers are in com/google/swatscope, which sv-comp.cfg does not instrument. With the scope
# passed to the extractor (--instrumented-include/--instrumented-exclude) they are library code in
# the graph, unless the extractor has to keep them; without it (today's SV-COMP runs) the graph
# expands them like the rest of the classpath, and the walk desyncs there.

SCOPE = 'com/google/swatscope/'


@task('scope-assert-helper', extra={SCOPE + 'Checker.java': """package com.google.swatscope;

public class Checker {
    public static void fail() {
        assert false;
    }
}
"""})
def _():
    """import com.google.swatscope.Checker;
IMPORT
// The assert is in a class outside the instrumentation scope. Library code reaches no assert, so
// the extractor keeps a class that names AssertionError in the graph (ApplicationScope hazard);
// as a library leaf, the call would be pruned.
public class Main {
    public static void main(String[] args) {
AB        if (b == 7) {
            if (@HIT(a)@) Checker.fail();
        }
        if (a > 3) a--;
    }
}
"""


@task('scope-calls-app', extra={SCOPE + 'Relay.java': """package com.google.swatscope;

public class Relay {
    public static void run() {
        scopeapp.Hook.check();
    }
}
""", 'scopeapp/Hook.java': """package scopeapp;

public class Hook {
    public static int input;

    public static void check() {
        if (@HIT(input)@) assert false;
    }
}
"""})
def _():
    """import com.google.swatscope.Relay;
import scopeapp.Hook;
IMPORT
// A class outside the instrumentation scope calls an application method directly (not an override
// of a library method, so not a callback the extractor would look for). Library code knows no
// application code, so the extractor keeps a class that names an application class
// (ApplicationScope closure).
public class Main {
    public static void main(String[] args) {
AB        Hook.input = a;
        if (b == 7) {
            Relay.run();
        }
        if (a > 3) a--;
    }
}
"""


@task('scope-lib-field', extra={SCOPE + 'Counter.java': """package com.google.swatscope;

public class Counter {
    public static int count;

    public static void bump(int k) {
        count += k;
    }
}
"""})
def _():
    """import com.google.swatscope.Counter;
IMPORT
// A library method writes a field of its class; the application reads it at the assert. The call is
// a library leaf that writes library state (g:lib), so the read has to be library state too
// (FieldLocations), or the branch around the call is irrelevant and never flipped.
public class Main {
    public static void main(String[] args) {
AB        if (b == 7) {
            Counter.bump(1);
        }
        if (@HIT(a)@) {
            if (Counter.count == 1) assert false;
        }
        if (a > 3) a--;
    }
}
"""


@task('scope-override-callback', extra={SCOPE + 'Base.java': """package com.google.swatscope;

public class Base {
    public void hook() {
    }

    public static void runHook(Base base) {
        base.hook();
    }
}
"""})
def _():
    """import com.google.swatscope.Base;
IMPORT
// An application class overrides a method of a class outside the instrumentation scope, which
// calls it back: a callback like one from the JDK (CallbackTargets), now from a classpath library.
public class Main {
    static int input;

    static class Mine extends Base {
        public void hook() {
            if (@HIT(input)@) assert false;
        }
    }

    public static void main(String[] args) {
AB        input = a;
        if (b == 7) {
            Base.runHook(new Mine());
        }
        if (a > 3) a--;
    }
}
"""


@task('scope-thread', extra={SCOPE + 'Spawner.java': """package com.google.swatscope;

public class Spawner {
    public static void spawn(Runnable job) {
        Thread t = new Thread(job);
        t.start();
        try {
            t.join();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
"""})
def _():
    """import com.google.swatscope.Spawner;
IMPORT
// A class outside the instrumentation scope runs application code on a thread of its own. The
// graph cannot show that code (it is outside main's call tree), so the extractor lists the class
// (libraryAsyncEntries) and SWAT must not use the graph; the job's write must also reach the
// assert's condition as a callback effect.
public class Main {
    static boolean done;

    static class Job implements Runnable {
        public void run() {
            done = true;
        }
    }

    public static void main(String[] args) {
AB        if (b == 7) {
            Spawner.spawn(new Job());
        }
        if (@HIT(a)@) {
            if (done) assert false;
        }
        if (a > 3) a--;
    }
}
"""


@task('exec-loop-iid-wrap', witness=ints([1001, 66]))
def _():
    """IMPORT
// A branch in a loop is reported once per iteration, and its iid carries the iteration count,
// which wraps at 64: iterations 2 and 66 share an iid. Solving iteration 66 must not use iteration
// 2's constraint (the explorer's constraint cache was keyed by iid).
public class Main {
    public static void main(String[] args) {
AB        int hit = -1;
        for (int i = 0; i < 70; i++) {
            if (b == i) {
                hit = i;
            }
        }
        if (hit == 66) {
            if (@HIT(a)@) assert false;
        }
    }
}
"""


# --- reused local slots: SootUp's frontend types a slot's local by the first value stored in it -

@task('receiver-reused-slot', witness=ints([1001, 3]))
def _():
    """IMPORT
// javac puts sh into the slot of the int scratch, whose scope has ended, so the extractor saw sh
// typed int. The receiver resolution skipped the definition r = sh as one that cannot hold a
// Shape, r.area(a) got a call edge to Square.area only, and the assert in Circle.area was not in
// the graph (found 2026-12-04: a false SAFE). The assert on args keeps the graph's target points
// non-empty, without it the explorer would not use the graph at all.
public class Main {
    interface Shape {
        int area(int a);
    }

    static class Circle implements Shape {
        public int area(int a) {
            if (@HIT(a)@) assert false;
            return 1;
        }
    }

    static class Square implements Shape {
        public int area(int a) {
            return 2;
        }
    }

    public static void main(String[] args) {
        assert args != null;
AB        {
            int scratch = b + 1;
            System.out.println(scratch);
        }
        Shape sh = new Circle();
        Shape r;
        if (b == 3) {
            r = sh;
        } else {
            r = new Square();
        }
        r.area(a);
    }
}
"""


@task('throw-reused-slot', witness=ints([1001, 3]))
def _():
    """IMPORT
// As receiver-reused-slot for a thrown exception: sh sits in the slot of the int scratch, so the
// extractor's trace of the thrown x through q skipped q = sh, and the throw's THROW edge led only
// to the IllegalArgumentException handler. The throw's pseudo exception edges still reach the
// IllegalStateException handler with the assert, so this was no false SAFE (2026-12-04): the walk
// resyncs there.
public class Main {
    public static void main(String[] args) {
AB        {
            int scratch = b + 1;
            System.out.println(scratch);
        }
        RuntimeException sh = new IllegalStateException();
        RuntimeException q;
        if (b == 3) {
            q = sh;
        } else {
            q = new IllegalArgumentException();
        }
        try {
            RuntimeException x = q;
            throw x;
        } catch (IllegalStateException e) {
            if (@HIT(a)@) assert false;
        } catch (IllegalArgumentException e) {
            System.out.println("iae");
        }
    }
}
"""


@task('divisor-reused-slot', witness=ints([1001, 3]))
def _():
    """IMPORT
// javac puts the int y into the slot of the float scratch (both one slot wide, so the class
// preparation keeps the slot), so the extractor saw y typed float and emitted no division guard
// for 100 / y, a branch SWAT reports: a desync, which rules out SAFE (found 2026-12-04). The
// VIOLATION variant must not be SAFE; the SAFE variant stays UNKNOWN while the guard is missing.
public class Main {
    public static void main(String[] args) {
AB        {
            float scratch = b + 0.5f;
            System.out.println(scratch);
        }
        int y = b + 7;
        int x = 100 / y;
        if (x == 10) {
            if (@HIT(a)@) assert false;
        }
    }
}
"""


def render(src: str, safe: bool) -> str:
    src = src.replace('IMPORT\n', IMPORT).replace('CLINIT\n', CLINIT).replace('NEVER\n', NEVER)
    src = re.sub(r'^AB', AB, src, flags=re.M)
    hi = '1001' if safe else '100000'
    return re.sub(r'@HIT\((.*?)\)@', lambda m: f'{m.group(1)} > 1000 && {m.group(1)} < {hi}', src)


def all_soundness_tasks():
    for name, (src, witness, extra) in TASKS.items():
        for safe in (True, False):
            yield Task('sa-soundness', name, safe, render(src, safe), witness, SAFE_REASON,
                       extra_files={path: render(text, safe) for path, text in extra.items()} or None)
