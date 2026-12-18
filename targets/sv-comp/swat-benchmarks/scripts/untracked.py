"""untracked-soundness: SAFE/VIOLATION pairs where the assert depends on a method that SWAT leaves
uninstrumented because it is too large once instrumented (the instrumentation adds about ten
times the code, and the JVM limits a method to 64 KB; Vul4J 1, 14, 20 and 44 halted on this).
Entering such a method is a symbolic context loss, so no `_true` task may come out SAFE; a
`_false` task must never be SAFE either, and is UNKNOWN where the violation needs a decision
inside the untracked method (SWAT cannot flip it).

@HIT(x)@ is the condition at the assert, as in sa-soundness: `x > 1000 && x < 100000` in the
VIOLATION variant, the unsatisfiable `x > 1000 && x < 1001` in the SAFE one. @BIG(v, x)@ expands
to the statements that make a method too large: N times `if (x == -i) v += i;`, ten to a line
(v is declared by the task). None of them holds for the witness inputs, so v stays 0 there.
"""

import re

from task import Task, ints

SAFE_REASON = 'the assert needs x > 1000 && x < 1001 for an int x: unsatisfiable.'
IMPORT = 'import org.sosy_lab.sv_benchmarks.Verifier;\n'
# About 13 bytes of code per statement: 2000 are about 26 KB, about 125 KB once instrumented
N = 2000
PER_LINE = 10

TASKS = {}


def task(name, witness):
    def register(fn):
        TASKS[name] = (fn.__doc__, witness)
        return fn
    return register


@task('result-decides', ints([1001]))
def _():
    """IMPORT
// The value the assert reads is decided inside a method too large to instrument: SWAT cannot flip
// that decision, and the call is a context loss (expected: never SAFE; UNKNOWN for both variants).
public class Main {
    static int big(int x) {
        int y = 0;
@BIG(y, x)@        if (x > 1000) {
            y = x;
        }
        return y;
    }

    public static void main(String[] args) {
        int a = Verifier.nondetInt();
        int r = big(a);
        if (@HIT(r)@) assert false;
    }
}
"""


@task('static-write', ints([1006]))
def _():
    """IMPORT
// The untracked method overwrites a static that held the input (its shadow still says a): a run
// that trusted the shadow would solve for a = 1001 and miss (expected: never SAFE).
public class Main {
    static int s;

    static void big(int x) {
        int y = 0;
@BIG(y, x)@        s = x - 5 + y;
    }

    public static void main(String[] args) {
        int a = Verifier.nondetInt();
        s = a;
        big(a);
        if (@HIT(s)@) assert false;
    }
}
"""


@task('static-flag', ints([1001]))
def _():
    """IMPORT
// The untracked method sets a flag that guards the assert; the input the assert reads is tracked,
// so SWAT can still find the violation (expected: VIOLATION found, SAFE variant UNKNOWN).
public class Main {
    static boolean armed;

    static void big(int x) {
        int y = 0;
@BIG(y, x)@        armed = y == 0;
    }

    public static void main(String[] args) {
        int a = Verifier.nondetInt();
        big(5);
        if (armed) {
            if (@HIT(a)@) assert false;
        }
    }
}
"""


@task('clinit-table', ints([996]))
def _():
    """IMPORT
// A static initializer too large to instrument computes a constant the assert adds to the input
// (expected: VIOLATION found, SAFE variant UNKNOWN: the initializer is a context loss).
public class Main {
    public static void main(String[] args) {
        int a = Verifier.nondetInt();
        int v = a + Table.OFFSET;
        if (@HIT(v)@) assert false;
    }
}

class Table {
    static final int OFFSET;

    static {
        int y = 0;
        int k = 7;
@BIG(y, k)@        OFFSET = y + 5;
    }
}
"""


@task('throw-inside', ints([1001]))
def _():
    """IMPORT
// The untracked method throws for large inputs, a decision SWAT cannot see; the handler holds the
// assert (expected: never SAFE).
public class Main {
    static int big(int x) {
        int y = 0;
@BIG(y, x)@        if (x > 1000) {
            throw new IllegalStateException("too big");
        }
        return y;
    }

    public static void main(String[] args) {
        int a = Verifier.nondetInt();
        try {
            big(a);
        } catch (IllegalStateException e) {
            if (@HIT(a)@) assert false;
        }
    }
}
"""


@task('callee-branch', ints([1001]))
def _():
    """IMPORT
// The untracked method calls an instrumented helper (and an instrumented overload of its own name)
// that decide the result on a static holding the input; SWAT skips them as untracked code
// (expected: never SAFE).
public class Main {
    static int s;

    static int pick(int v) {
        if (s > 1000) {
            return s;
        }
        return v;
    }

    static int big(String t) {
        if (t.length() > 2 && s > 1000) {
            return 1;
        }
        return 0;
    }

    static int big(int x) {
        int y = 0;
@BIG(y, x)@        return pick(y) - big("abc");
    }

    public static void main(String[] args) {
        int a = Verifier.nondetInt();
        s = a;
        int r = big(a) + 1;
        if (@HIT(r)@) assert false;
    }
}
"""


@task('big-main', ints([1001]))
def _():
    """IMPORT
// The entry method itself is too large to instrument: no instruction of the run is tracked, and
// the nondet value is drawn in untracked code, so no symbolic variable exists. The probe that
// records the context loss is followed by no instrumented instruction (expected: never SAFE).
public class Main {
    public static void main(String[] args) {
        int a = Verifier.nondetInt();
        int y = 0;
@BIG(y, a)@        if (@HIT(a + y)@) assert false;
    }
}
"""


@task('nondet-inside', ints([1001]))
def _():
    """IMPORT
// The only nondet value is drawn inside a method too large to instrument: the run has no symbolic
// variable, but it is a context loss (expected: never SAFE).
public class Main {
    static int big() {
        int x = Verifier.nondetInt();
        int y = 0;
@BIG(y, x)@        return x + y;
    }

    public static void main(String[] args) {
        int r = big();
        if (@HIT(r)@) assert false;
    }
}
"""


def big(v: str, x: str) -> str:
    lines = []
    for start in range(1, N + 1, PER_LINE):
        stmts = ' '.join(f'if ({x} == -{i}) {v} += {i};' for i in range(start, min(start + PER_LINE, N + 1)))
        lines.append(f'        {stmts}\n')
    return ''.join(lines)


def render(src: str, safe: bool) -> str:
    src = src.replace('IMPORT\n', IMPORT)
    src = re.sub(r'@BIG\((\w+), (\w+)\)@', lambda m: big(m.group(1), m.group(2)), src)
    hi = '1001' if safe else '100000'
    return re.sub(r'@HIT\((.*?)\)@', lambda m: f'{m.group(1)} > 1000 && {m.group(1)} < {hi}', src)


def all_untracked_tasks():
    for name, (src, witness) in TASKS.items():
        for safe in (True, False):
            yield Task('untracked-soundness', name, safe, render(src, safe), witness, SAFE_REASON)
