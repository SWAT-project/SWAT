package com.google.gson.stream;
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
        java.io.StringWriter sw = new java.io.StringWriter(); JsonWriter w = new JsonWriter(sw); w.setLenient(true); w.beginArray(); w.value(1.5); w.endArray(); return sw.toString();
    }
}
