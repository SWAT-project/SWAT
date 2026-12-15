package org.apache.commons.cli;
/** Seed driver: one call of the patched method with a benign value (like a passing unit test). */
public class Seed {
    public static void main(String[] args) throws Exception {
        try {
            Object r = call();
            System.out.println("SEED-OK " + r);
        } catch (Throwable t) {
            System.out.println("SEED-EXC " + t.getClass().getName() + ": " + t.getMessage());
            for (StackTraceElement e : t.getStackTrace()) System.out.println("SEED-AT " + e);
        }
    }
    static Object call() throws Exception {
        return new HelpFormatter().findWrapPos("hello world", 8, 0);
    }
}
