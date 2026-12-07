"""Tasks for the relevance analysis (slicing, see SWAT's Relevance.py).

`relevance`: tasks where most branches cannot affect the assert, so that reachability pruning keeps
them all and the search has to enumerate their combinations, while slicing does not flip them:
the example from the design discussion verbatim (`example`, `example-long`), and families over the
loop length n.

`relevance-soundness`: SAFE/VIOLATION pairs in which a branch that looks irrelevant at first sight
does matter (it writes what the assert reads, through a field, an array, an alias, a callee, a
library object, a callback or a static initializer; it reads inputs; it may end the program; it
throws to a handler elsewhere), or in which the initial path ends inside an irrelevant region. A
false SAFE on a VIOLATION task means the slice was wrong. @HIT(x)@ is `x > 1000 && x < HI` with
HI = 100000 (VIOLATION) or 1001 (SAFE, unsatisfiable), as in sa-soundness.
"""

from soundness import render
from task import Task, ints

SAFE_REASON = 'the assert needs x > 1000 && x < 1001 for an int x: unsatisfiable.'
IMPORT = 'import org.sosy_lab.sv_benchmarks.Verifier;\n'

EXAMPLE = '''IMPORT
// relevance/example: the loop's branches all lead to the assert either way, so reachability
// pruning keeps them; none of them can change val, so slicing does not flip them.
public class Main {
    public static void main(String[] args) {
        int val = Verifier.nondetInt();
        for (int i = 0; i < @N@; i++) {
            if (i < val) {
                System.out.println(i);
            }
        }
        assert val != 3141592;
    }
}
'''

FAMILIES = {
    # name: (source, witness); @N@ is the loop length
    'loop-print': ('''IMPORT
// relevance/loop-print: an input-dependent branch per iteration that only prints.
public class Main {
    public static void main(String[] args) {
        int val = Verifier.nondetInt();
        for (int i = 0; i < @N@; i++) {
            if (i < val) {
                System.out.println(i);
            }
        }
        if (@HIT(val)@) assert false;
    }
}
''', ints([1001])),
    'loop-helper': ('''IMPORT
// relevance/loop-helper: each iteration calls a helper with input-dependent branches that only
// update a counter the assert does not read.
public class Main {
    static int logged;

    static void log(int i, int v) {
        if (i % 2 == 0) {
            if (i < v) {
                logged++;
            }
        } else if (i > v) {
            logged += 2;
        }
    }

    public static void main(String[] args) {
        int val = Verifier.nondetInt();
        for (int i = 0; i < @N@; i++) {
            log(i, val);
        }
        if (@HIT(val)@) assert false;
    }
}
''', ints([1001])),
    'scratch-array': ('''IMPORT
// relevance/scratch-array: the loop fills a scratch array (bounds-checked) the assert never reads.
public class Main {
    public static void main(String[] args) {
        int val = Verifier.nondetInt();
        int[] hist = new int[@N@];
        for (int i = 0; i < @N@; i++) {
            if (i < val) {
                hist[i] = i;
            } else {
                hist[i] = -i;
            }
        }
        System.out.println(hist.length);
        if (@HIT(val)@) assert false;
    }
}
''', ints([1001])),
    'two-inputs': ('''IMPORT
// relevance/two-inputs: the loop branches on one input, the assert on another.
public class Main {
    public static void main(String[] args) {
        int a = Verifier.nondetInt();
        int b = Verifier.nondetInt();
        for (int i = 0; i < @N@; i++) {
            if (i < a) {
                System.out.print('.');
            } else if (i == a + 1) {
                System.out.print('#');
            }
        }
        System.out.println();
        if (b > a) {
            if (@HIT(b)@) assert false;
        }
    }
}
''', ints([0, 1001])),
    'field-same-name': ('''IMPORT
// relevance/field-same-name: the loop's branches update a field of another class that has the
// same name and type as the field the assert's guard reads. Field locations are by declaring
// class, so the two are separate locations and the branches irrelevant.
public class Main {
    static class Log {
        int count;
    }

    static class Hits {
        int count;
    }

    public static void main(String[] args) {
        int val = Verifier.nondetInt();
        Log log = new Log();
        Hits hits = new Hits();
        for (int i = 0; i < @N@; i++) {
            if (i < val) {
                log.count++;
            }
        }
        if (hits.count == 0) {
            if (@HIT(val)@) assert false;
        }
    }
}
''', ints([1001])),
    'assert-in-class': ('''IMPORT
// relevance/assert-in-class: the loop only appends to a StringBuilder (library state); the assert
// is in another class, whose static initializer javac gives a Class.desiredAssertionStatus() call.
// That call must not count as reading library state, or the loop's branches would be relevant.
public class Main {
    static class Check {
        static void hit(int x) {
            if (@HIT(x)@) assert false;
        }
    }

    public static void main(String[] args) {
        int val = Verifier.nondetInt();
        StringBuilder log = new StringBuilder();
        for (int i = 0; i < @N@; i++) {
            if (i < val) {
                log.append('.');
            }
        }
        Check.hit(val);
    }
}
''', ints([1001])),
}

SOUNDNESS = {
    'relevant-counter': ('''IMPORT
// The loop's branch counts, and the count decides whether the assert is reached: relevant.
public class Main {
    public static void main(String[] args) {
        int val = Verifier.nondetInt();
        int b = Verifier.nondetInt();
        int count = 0;
        for (int i = 0; i < 10; i++) {
            if (i < val) {
                count++;
            }
        }
        if (count == 7) {
            if (@HIT(b)@) assert false;
        }
    }
}
''', ints([7, 1001])),
    'field-write': ('''IMPORT
// The region writes a static field the assert's guard reads.
public class Main {
    static int flag;

    public static void main(String[] args) {
        int val = Verifier.nondetInt();
        int b = Verifier.nondetInt();
        for (int i = 0; i < 10; i++) {
            if (i == val) {
                flag = 1;
            }
        }
        if (flag == 1) {
            if (@HIT(b)@) assert false;
        }
    }
}
''', ints([3, 1001])),
    'array-write': ('''IMPORT
// The region writes an array element that is summed up later.
public class Main {
    public static void main(String[] args) {
        int val = Verifier.nondetInt();
        int b = Verifier.nondetInt();
        int[] marks = new int[10];
        for (int i = 0; i < 10; i++) {
            if (i == val) {
                marks[i] = 1;
            }
        }
        int sum = 0;
        for (int j = 0; j < 10; j++) {
            sum += marks[j];
        }
        if (sum == 1) {
            if (@HIT(b)@) assert false;
        }
    }
}
''', ints([3, 1001])),
    'alias-field': ('''IMPORT
// The region writes a field through an alias of the object the assert's guard reads.
public class Main {
    static class Box {
        int v;
    }

    public static void main(String[] args) {
        int val = Verifier.nondetInt();
        int b = Verifier.nondetInt();
        Box p = new Box();
        Box q = p;
        for (int i = 0; i < 10; i++) {
            if (i == val) {
                q.v = 1;
            }
        }
        if (p.v == 1) {
            if (@HIT(b)@) assert false;
        }
    }
}
''', ints([3, 1001])),
    'callee-write': ('''IMPORT
// The region calls a method that writes a field the assert's guard reads.
public class Main {
    static boolean marked;

    static void mark() {
        marked = true;
    }

    public static void main(String[] args) {
        int val = Verifier.nondetInt();
        int b = Verifier.nondetInt();
        for (int i = 0; i < 10; i++) {
            if (i == val) {
                mark();
            }
        }
        if (marked) {
            if (@HIT(b)@) assert false;
        }
    }
}
''', ints([3, 1001])),
    'return-value': ('''IMPORT
// The region decides a callee's return value.
public class Main {
    static int scan(int val) {
        int found = -1;
        for (int i = 0; i < 10; i++) {
            if (i == val) {
                found = i;
            }
        }
        return found;
    }

    public static void main(String[] args) {
        int val = Verifier.nondetInt();
        int b = Verifier.nondetInt();
        if (scan(val) == 4) {
            if (@HIT(b)@) assert false;
        }
    }
}
''', ints([4, 1001])),
    'loop-break': ('''IMPORT
// The branch leaves the loop early, which decides the counter read after it.
public class Main {
    public static void main(String[] args) {
        int val = Verifier.nondetInt();
        int b = Verifier.nondetInt();
        int i;
        for (i = 0; i < 10; i++) {
            if (i == val) {
                break;
            }
        }
        if (i == 6) {
            if (@HIT(b)@) assert false;
        }
    }
}
''', ints([6, 1001])),
    'input-shift': ('''IMPORT
// The region reads inputs, which shifts which input every later read gets.
public class Main {
    public static void main(String[] args) {
        int x = Verifier.nondetInt();
        for (int i = 0; i < 3; i++) {
            if (i < x) {
                int junk = Verifier.nondetInt();
                System.out.println(junk);
            }
        }
        int z = Verifier.nondetInt();
        if (x == 2) {
            if (@HIT(z)@) assert false;
        }
    }
}
''', ints([2, 0, 0, 1001])),
    'assume-halt': ('''IMPORT
// An assumption in the region ends the initial run (val = 0) before the assert.
// By design, the all-zero run ends early.
public class Main {
    public static void main(String[] args) {
        int val = Verifier.nondetInt();
        int b = Verifier.nondetInt();
        for (int i = 0; i < 10; i++) {
            if (val < i) {
                Verifier.assume(false);
            }
        }
        if (@HIT(b)@) assert false;
    }
}
''', ints([9, 1001])),
    'exit-in-region': ('''IMPORT
// System.exit in the region ends the initial run (val = 0) before the assert.
// By design, the all-zero run ends early.
public class Main {
    public static void main(String[] args) {
        int val = Verifier.nondetInt();
        int b = Verifier.nondetInt();
        for (int i = 0; i < 10; i++) {
            if (val < i) {
                System.out.println("bye");
                System.exit(0);
            }
        }
        if (@HIT(b)@) assert false;
    }
}
''', ints([9, 1001])),
    'exception-skip': ('''IMPORT
// The region throws to a handler in the caller, which skips a write the assert's guard reads.
public class Main {
    static int done;

    static void work(int val) {
        for (int i = 0; i < 10; i++) {
            if (i == val - 5) {
                throw new IllegalStateException("stop");
            }
        }
        done = 1;
    }

    public static void main(String[] args) {
        int val = Verifier.nondetInt();
        int b = Verifier.nondetInt();
        try {
            work(val);
        } catch (IllegalStateException e) {
            System.out.println("caught");
        }
        if (done == 0) {
            if (@HIT(b)@) assert false;
        }
    }
}
''', ints([5, 1001])),
    'local-handler': ('''IMPORT
// The region catches an exception of a library call locally and records it.
public class Main {
    public static void main(String[] args) {
        int val = Verifier.nondetInt();
        int b = Verifier.nondetInt();
        int state = 0;
        for (int i = 0; i < 10; i++) {
            if (i == val) {
                try {
                    Integer.parseInt("x" + i);
                } catch (NumberFormatException e) {
                    state = 1;
                }
            }
        }
        if (state == 1) {
            if (@HIT(b)@) assert false;
        }
    }
}
''', ints([3, 1001])),
    'crash-on-initial-path': ('''IMPORT
// The initial run (val = 0) ends with an uncaught exception inside the region, before the assert.
// By design, the all-zero run ends early.
public class Main {
    public static void main(String[] args) {
        int val = Verifier.nondetInt();
        int b = Verifier.nondetInt();
        int[] a = new int[5];
        for (int i = 0; i < 10; i++) {
            if (i >= val) {
                a[i] = 1;
            }
        }
        if (@HIT(b)@) assert false;
    }
}
''', ints([10, 1001])),
    'crash-in-callee': ('''IMPORT
// The initial run (val = 0) throws an uncaught exception in a callee inside the region.
// By design, the all-zero run ends early.
public class Main {
    static void check(int i, int v) {
        if (i > v + 5) {
            throw new RuntimeException("too far");
        }
    }

    public static void main(String[] args) {
        int val = Verifier.nondetInt();
        int b = Verifier.nondetInt();
        for (int i = 0; i < 10; i++) {
            if (i != val) {
                check(i, val);
            }
        }
        if (@HIT(b)@) assert false;
    }
}
''', ints([4, 1001])),
    'library-state': ('''import java.util.ArrayList;
import java.util.List;
IMPORT
// The region adds to a library list whose size the assert's guard reads.
public class Main {
    public static void main(String[] args) {
        int val = Verifier.nondetInt();
        int b = Verifier.nondetInt();
        List<Integer> list = new ArrayList<Integer>();
        for (int i = 0; i < 10; i++) {
            if (i == val) {
                list.add(i);
            }
        }
        if (list.size() == 1) {
            if (@HIT(b)@) assert false;
        }
    }
}
''', ints([3, 1001])),
    'string-builder': ('''IMPORT
// The region appends to a StringBuilder whose length the assert's guard reads.
public class Main {
    public static void main(String[] args) {
        int val = Verifier.nondetInt();
        int b = Verifier.nondetInt();
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < 10; i++) {
            if (i == val) {
                sb.append('x');
            }
        }
        if (sb.length() == 1) {
            if (@HIT(b)@) assert false;
        }
    }
}
''', ints([3, 1001])),
    'library-array': ('''IMPORT
// The region passes an array to a library call that writes its elements (Arrays.fill), and the
// assert's guard reads them. The control for library-array-reused-slot: here the array has a local
// slot of its own.
public class Main {
    public static void main(String[] args) {
        int val = Verifier.nondetInt();
        int b = Verifier.nondetInt();
        int[] marks = new int[1];
        {
            int scratch = val + 1;
            System.out.println(scratch);
        }
        if (val == 3) {
            java.util.Arrays.fill(marks, 1);
        }
        if (marks[0] == 1) {
            if (@HIT(b)@) assert false;
        }
    }
}
''', ints([3, 1001])),
    'library-array-reused-slot': ('''IMPORT
// As library-array, but javac puts the array into the local slot of the int scratch, whose scope
// has ended. SootUp's frontend types a slot's local by the first value stored in it, so the
// array's local is typed int, and the data-flow facts of Arrays.fill lacked the write to the array
// elements (found 2026-12-03: a false SAFE).
public class Main {
    public static void main(String[] args) {
        int val = Verifier.nondetInt();
        int b = Verifier.nondetInt();
        {
            int scratch = val + 1;
            System.out.println(scratch);
        }
        int[] marks = new int[1];
        if (val == 3) {
            java.util.Arrays.fill(marks, 1);
        }
        if (marks[0] == 1) {
            if (@HIT(b)@) assert false;
        }
    }
}
''', ints([3, 1001])),
    'array-kind-reused-slot': ('''IMPORT
// The region writes an array element that a callee reads. javac puts the double[] d into the slot
// of the int[] scratch, whose scope has ended; SootUp's frontend types a slot's local by the first
// value stored in it, so d's local is typed int[] and d[0] = 1.0 wrote int array elements, while
// read() reads its double[] parameter (found 2026-12-04: a false SAFE).
public class Main {
    static int read(double[] p) {
        return (int) p[0];
    }

    public static void main(String[] args) {
        int val = Verifier.nondetInt();
        int b = Verifier.nondetInt();
        {
            int[] scratch = new int[1];
            scratch[0] = val;
            System.out.println(scratch[0]);
        }
        double[] d = new double[1];
        if (val == 3) {
            d[0] = 1.0;
        }
        if (read(d) == 1) {
            if (@HIT(b)@) assert false;
        }
    }
}
''', ints([3, 1001])),
    'dispatch-result': ('''IMPORT
// The region only picks the receiver of a later call, and the callee that runs decides the result
// the assert's guard reads. The call is a branch on its receiver; the relevance analysis did not
// count the receiver as read by it (found 2026-12-04: a false SAFE).
public class Main {
    interface Shape {
        int area();
    }

    static class Circle implements Shape {
        public int area() {
            return 1;
        }
    }

    static class Square implements Shape {
        public int area() {
            return 2;
        }
    }

    public static void main(String[] args) {
        int val = Verifier.nondetInt();
        int b = Verifier.nondetInt();
        Shape r;
        if (val == 3) {
            r = new Circle();
        } else {
            r = new Square();
        }
        if (r.area() == 1) {
            if (@HIT(b)@) assert false;
        }
    }
}
''', ints([3, 1001])),
    'callback-write': ('''import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
IMPORT
// The region calls library code that calls back into a comparator, which writes a field the
// assert's guard reads.
public class Main {
    static boolean compared;

    public static void main(String[] args) {
        int val = Verifier.nondetInt();
        int b = Verifier.nondetInt();
        List<Integer> list = new ArrayList<Integer>();
        list.add(2);
        list.add(1);
        for (int i = 0; i < 5; i++) {
            if (i == val) {
                Collections.sort(list, new Comparator<Integer>() {
                    public int compare(Integer x, Integer y) {
                        compared = true;
                        return x - y;
                    }
                });
            }
        }
        if (compared) {
            if (@HIT(b)@) assert false;
        }
    }
}
''', ints([2, 1001])),
    'print-callback': ('''IMPORT
// The region prints an object whose toString() (called back by the library) counts.
public class Main {
    static int printed;

    static class Item {
        public String toString() {
            printed++;
            return "item";
        }
    }

    public static void main(String[] args) {
        int val = Verifier.nondetInt();
        int b = Verifier.nondetInt();
        Item it = new Item();
        for (int i = 0; i < 5; i++) {
            if (i == val) {
                System.out.println(it);
            }
        }
        if (printed == 1) {
            if (@HIT(b)@) assert false;
        }
    }
}
''', ints([2, 1001])),
    'clinit-in-region': ('''IMPORT
// The region is where a class is first used; its static initializer writes a field the assert's
// guard reads.
public class Main {
    static boolean initialized;

    static class Config {
        static int level;

        static {
            level = 3;
            Main.initialized = true;
        }
    }

    public static void main(String[] args) {
        int val = Verifier.nondetInt();
        int b = Verifier.nondetInt();
        for (int i = 0; i < 5; i++) {
            if (i == val) {
                System.out.println(Config.level);
            }
        }
        if (initialized) {
            if (@HIT(b)@) assert false;
        }
    }
}
''', ints([2, 1001])),
    'shared-helper': ('''IMPORT
// A helper with a branch is called both in an irrelevant region and to compute what the assert's
// guard reads.
public class Main {
    static int clamp(int x) {
        if (x > 100) {
            return 100;
        }
        return x;
    }

    public static void main(String[] args) {
        int val = Verifier.nondetInt();
        int b = Verifier.nondetInt();
        for (int i = 0; i < 10; i++) {
            if (i < val) {
                System.out.println(clamp(i));
            }
        }
        if (clamp(val) == 100) {
            if (@HIT(b)@) assert false;
        }
    }
}
''', ints([101, 1001])),
    'switch-in-region': ('''IMPORT
// A switch in the region sets the mode the assert's guard reads.
public class Main {
    public static void main(String[] args) {
        int val = Verifier.nondetInt();
        int b = Verifier.nondetInt();
        int mode = 0;
        for (int i = 0; i < 4; i++) {
            switch (i - val) {
                case 0:
                    mode = 2;
                    break;
                case 1:
                    System.out.println("one");
                    break;
                default:
                    break;
            }
        }
        if (mode == 2) {
            if (@HIT(b)@) assert false;
        }
    }
}
''', ints([2, 1001])),
    'field-inherited': ('''IMPORT
// The region writes an inherited field through a subclass reference, the assert's guard reads it
// through a superclass reference. javac names a field reference by the expression's static type
// (A3.x, A1.x); both resolve to the field A1 declares, so they must be one location.
public class Main {
    static class A1 {
        int x;
    }

    static class A2 extends A1 {
    }

    static class A3 extends A2 {
    }

    public static void main(String[] args) {
        int val = Verifier.nondetInt();
        int b = Verifier.nondetInt();
        A3 a3 = new A3();
        A1 a1 = a3;
        for (int i = 0; i < 10; i++) {
            if (i == val) {
                a3.x = 1;
            }
        }
        if (a1.x == 1) {
            if (@HIT(b)@) assert false;
        }
    }
}
''', ints([3, 1001])),
    'field-inherited-static': ('''IMPORT
// The region writes a static field through a subclass (Sub.s), the assert's guard reads it through
// the declaring class (Base.s): one field, so one location.
public class Main {
    static class Base {
        static int s;
    }

    static class Sub extends Base {
    }

    public static void main(String[] args) {
        int val = Verifier.nondetInt();
        int b = Verifier.nondetInt();
        for (int i = 0; i < 10; i++) {
            if (i == val) {
                Sub.s = 1;
            }
        }
        if (Base.s == 1) {
            if (@HIT(b)@) assert false;
        }
    }
}
''', ints([3, 1001])),
    'field-hidden': ('''IMPORT
// Hiding declares a field h that hides Base's h. The region writes Hiding's h through a Hiding
// reference and Base's h in a method of Base; the assert's guard reads Base's h through a cast.
// Only the write in Base's method reaches the guard.
public class Main {
    static class Base {
        int h;

        void mark() {
            h = 1;
        }
    }

    static class Hiding extends Base {
        int h;
    }

    public static void main(String[] args) {
        int val = Verifier.nondetInt();
        int b = Verifier.nondetInt();
        Hiding hd = new Hiding();
        for (int i = 0; i < 10; i++) {
            if (i < val) {
                hd.h++;
            }
            if (i == val) {
                hd.mark();
            }
        }
        if (((Base) hd).h == 1) {
            if (@HIT(b)@) assert false;
        }
    }
}
''', ints([3, 1001])),
}


def all_relevance_tasks():
    for n, base in ((100, 'example'), (10000, 'example-long')):
        src = EXAMPLE.replace('IMPORT\n', IMPORT).replace('@N@', str(n))
        yield Task('relevance', base, False, src, ints([3141592]), '')
    for name, (src, witness) in FAMILIES.items():
        for n in (10, 100, 1000):
            for safe in (True, False):
                yield Task('relevance', f'{name}_n{n:04d}', safe,
                           render(src.replace('@N@', str(n)), safe), witness, SAFE_REASON)
    for name, (src, witness) in SOUNDNESS.items():
        for safe in (True, False):
            yield Task('relevance-soundness', name, safe, render(src, safe), witness, SAFE_REASON)
