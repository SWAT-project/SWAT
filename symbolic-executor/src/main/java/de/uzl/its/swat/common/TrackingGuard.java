package de.uzl.its.swat.common;

import de.uzl.its.swat.config.Config;

/**
 * Records that symbolic tracking has stopped for the rest of the execution. From then on the
 * instruction processor ignores every instruction (the thread's processor is the dummy one), the
 * target runs on concretely as without SWAT, and the trace that {@code terminate} still sends is
 * marked as symbolic context loss, so it can never lead to SAFE.
 *
 * <ul>
 *   <li>{@link #trackingLost}: a StackOverflowError was raised inside SWAT. The shadow state may be
 *       half updated; the error is swallowed, so the target continues as it would without SWAT.
 *   <li>{@link #targetOverflowed}: a StackOverflowError reached the target's code. It is set by the
 *       instrumented exception handler of every call site (a PUTSTATIC, no call) before the
 *       exception is reported to SWAT. The path then depends on the stack size of the JVM, which
 *       the task semantics do not fix, so neither a SAFE nor a VIOLATION found on it can be trusted.
 *   <li>{@link #internalError}: SWAT failed while tracking the target (an exception in the
 *       processor, an intrinsic or a helper) and {@code exitOnError} is off. The shadow state can
 *       no longer be trusted, and the failure is not rethrown into the target (see
 *       {@link ErrorHandler#handleRuntimeError}). With {@code exitOnError} on, SWAT halts instead.
 *       Also set, whatever {@code exitOnError} says, when a class has to run uninstrumented: a
 *       method too large even with only an entry probe, or an instrumentation failure that
 *       {@code exitOnError=false} lets pass (see InstructionTransformer).
 * </ul>
 *
 * The overflow fields are written without any call, so that they can be set on an exhausted
 * stack; the class is initialised eagerly by the agent for the same reason. All fields are global,
 * like the instruction processor whose state they guard, and never reset: every later execution
 * in the same JVM (a later PARAMETER window, a later HTTP request) is context loss as well.
 */
public final class TrackingGuard {

    public static volatile boolean trackingLost = false;
    public static volatile boolean targetOverflowed = false;
    public static volatile boolean internalError = false;

    /** Why tracking stopped first (for an internal error), for the trace and the log. */
    private static volatile String firstReason = null;

    private TrackingGuard() {}

    /** Forces the initialisation of the class (see the class comment). */
    public static void init() {}

    /** Whether symbolic tracking has stopped for any of the reasons above. */
    public static boolean isStopped() {
        return trackingLost | targetOverflowed | internalError;
    }

    /**
     * Stops symbolic tracking after an internal error. Only the first reason is kept.
     *
     * @param reason what failed, for the trace and the log
     */
    public static void stop(String reason) {
        synchronized (TrackingGuard.class) {
            if (firstReason == null) {
                firstReason = reason;
            }
        }
        internalError = true;
    }

    /** Why tracking stopped, or null while it runs. */
    public static String reason() {
        if (internalError && firstReason != null) {
            return firstReason;
        }
        if (trackingLost) {
            return "stack overflow inside SWAT";
        }
        if (targetOverflowed) {
            return "stack overflow in the target";
        }
        return null;
    }

    /**
     * Called by the exception handler around SWAT's own helper code for reflective calls
     * (Method.invoke, Constructor.newInstance, Field.get/set; see Utils.addTryCatchBlock), which
     * cannot resume: the operand stack the target expects after the helper is gone. With
     * {@code exitOnError} on, SWAT exits as before. Otherwise tracking stops and the throwable is
     * returned for the handler to rethrow. Runtime errors inside the helper are handled where they
     * occur (ErrorHandler.handleRuntimeError) and do not get here, so what is rethrown is in
     * practice an error of the JVM itself (out of memory, a stack overflow), which the target
     * would have seen without SWAT as well.
     *
     * @param t the throwable the helper raised
     * @return {@code t}, to be rethrown
     */
    public static Throwable helperFailed(Throwable t) {
        if (findStackOverflow(t) != null) {
            trackingLost = true;
        } else {
            stop("SWAT's reflection helper failed: " + t);
        }
        if (Config.instance().isExitOnError()) {
            t.printStackTrace();
            System.out.println("[SWAT] Unrecoverable exception in symbolic execution");
            Runtime.getRuntime().exit(1);
        }
        try {
            ErrorHandler.logRateLimited("[SWAT Exception]: SWAT's reflection helper failed, tracking stopped", t);
        } catch (Throwable ignored) {
            // Logging must not replace the throwable in flight
        }
        return t;
    }

    /**
     * Returns the StackOverflowError behind {@code t}, or the initialiser error of a class whose
     * static initialiser it broke, or null if {@code t} is not caused by a stack overflow.
     */
    public static Error findStackOverflow(Throwable t) {
        for (int depth = 0; t != null && depth < 16; depth++, t = t.getCause()) {
            if (t instanceof StackOverflowError e) {
                return e;
            }
            if (t instanceof ExceptionInInitializerError e
                    && String.valueOf(e.getMessage()).contains("java.lang.StackOverflowError")) {
                return e;
            }
        }
        return null;
    }

    /** Clears the state; only for tests that run several executions in one JVM. */
    public static void reset() {
        trackingLost = false;
        targetOverflowed = false;
        internalError = false;
        firstReason = null;
    }
}
