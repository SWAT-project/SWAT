package de.uzl.its.swat.common;

import ch.qos.logback.classic.AsyncAppender;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.core.FileAppender;
import de.uzl.its.swat.common.exceptions.SWATException;
import de.uzl.its.swat.common.logging.GlobalLogger;
import de.uzl.its.swat.config.Config;
import de.uzl.its.swat.thread.ThreadHandler;

import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;

import static java.lang.Thread.currentThread;
/**
 * ErrorHandler is responsible for handling exceptions throughout the application. It decides
 * whether to log the error or terminate the execution based on the application configuration.
 *
 * <p>Two entry points:
 *
 * <ul>
 *   <li>{@link #handleException}: log, then halt ({@code exitOnError}) or rethrow. For
 *       instrumentation, class preparation (Prepare relies on the rethrow to fail one class) and
 *       code inside a runtime boundary.
 *   <li>{@link #handleRuntimeError}: for the boundaries where control returns from SWAT to the
 *       target (the instruction processor, the intrinsics, the Verifier). With {@code exitOnError}
 *       it halts as above; without, it stops symbolic tracking ({@link TrackingGuard}) and
 *       returns, so a SWAT failure never changes what the target does.
 * </ul>
 *
 * Errors are logged rate-limited (see {@link #logRateLimited}): a target that loops over a
 * failing instruction must not fill the disk.
 */
public class ErrorHandler {
    private static final Logger logger = GlobalLogger.getErrorLogger();

    /** Errors logged with their stack trace; then one line per distinct message; then counted. */
    static final int FULL_TRACES = 10;
    static final int ONE_LINE_ERRORS = 1000;
    static final int DISTINCT_MESSAGES = 256;
    private static final AtomicInteger errors = new AtomicInteger();
    private static final AtomicInteger suppressed = new AtomicInteger();
    private static final AtomicInteger reportedSuppressed = new AtomicInteger();
    private static final Set<String> distinct = ConcurrentHashMap.newKeySet();
    /** The throwable handleException rethrew last: a boundary that catches it does not log it again. */
    private static volatile Throwable lastRethrown = null;

    private final Config config;

    /** Constructs an ErrorHandler with a specified Config and ILogger implementation. */
    public ErrorHandler() {
        this.config = Config.instance();
    }

    /**
     * Handles an exception by logging it with a default message. The action taken depends on the
     * application configuration.
     *
     * @param e the exception to handle
     */
    public void handleException(Exception e) {
        handleException("An error occurred, but was swallowed", e);
    }

    /**
     * Raises a SWAT exception.
     * @param msg the error message
     */
    public void raiseException(String msg) {
        handleException(new SWATException(msg));
    }

    /**
     * Handles an exception with a custom message. The error is always logged; afterwards the JVM
     * is halted if {@code exitOnError} is set (the default), otherwise the throwable is rethrown
     * so callers (e.g. tests, Prepare, a runtime boundary) can observe it.
     *
     * @param msg the custom message to log along with the exception
     * @param t the throwable to handle
     */
    public void handleException(String msg, Throwable t) {
        // A stack overflow is not a SWAT failure: stop the symbolic tracking (the trace becomes
        // context loss) and let the error take its course in the target, as without SWAT. Nothing
        // is logged, the stack is exhausted.
        Error stackOverflow = TrackingGuard.findStackOverflow(t);
        if (stackOverflow != null) {
            TrackingGuard.trackingLost = true;
            throw stackOverflow;
        }
        msg = decorate(msg);
        if (!config.isExitOnError()) {
            logRateLimited(msg + " (rethrown, exitOnError=false)", t);
            lastRethrown = t;
            if (t instanceof RuntimeException) {
                throw (RuntimeException) t;
            }
            if (t instanceof Error) {
                throw (Error) t;
            }
            throw new RuntimeException(msg, t);
        }
        halt(msg, t);
    }

    /**
     * Handles an error at a boundary where control returns from SWAT to the target. With
     * {@code exitOnError} the JVM halts, as {@link #handleException} does. Otherwise symbolic
     * tracking stops for the rest of the execution (the trace becomes context loss, see
     * {@link TrackingGuard}) and this returns normally: the target goes on as without SWAT
     * instead of seeing SWAT's exception, and the broken shadow state produces no further errors.
     * A stack overflow is rethrown, as by handleException.
     *
     * @param msg what failed
     * @param t the throwable
     */
    public void handleRuntimeError(String msg, Throwable t) {
        Error stackOverflow = TrackingGuard.findStackOverflow(t);
        if (stackOverflow != null) {
            TrackingGuard.trackingLost = true;
            throw stackOverflow;
        }
        msg = decorate(msg);
        if (config.isExitOnError()) {
            halt(msg, t);
            return;
        }
        boolean first = !TrackingGuard.internalError;
        TrackingGuard.stop(msg + ": " + t);
        if (!alreadyLogged(t)) {
            logRateLimited(msg, t);
        }
        if (first) {
            logger.error("[SWAT] Symbolic tracking stopped (exitOnError=false): the target continues"
                    + " untracked, and its trace is marked as symbolic context loss");
        }
    }

    private static String decorate(String msg) {
        long instCnt = -1;
        try {
            instCnt = ThreadHandler.getInstructionCount(currentThread().getId());
        } catch (Exception e) {
            // No thread context: no count
        }
        return "[SWAT Exception]: " + msg + " (at instruction: " + instCnt + ")";
    }

    /** Whether {@code t} is, or wraps, the throwable handleException logged and rethrew last. */
    private static boolean alreadyLogged(Throwable t) {
        Throwable last = lastRethrown;
        for (int depth = 0; last != null && t != null && depth < 16; depth++, t = t.getCause()) {
            if (t == last) {
                return true;
            }
        }
        return false;
    }

    private void halt(String msg, Throwable t) {
        logger.error(msg, t);
        logger.error("Preparing to halt execution due to error...");
        logger.error("Halting...");
        if (!config.isLogShadowStateToConsole()) {
            logger.info("Flushing loggers...");
            try {
                long id = Thread.currentThread().getId();
                Logger shadowStateLogger = ThreadHandler.getShadowStateLogger(id);
                ((FileAppender<?>)((AsyncAppender) shadowStateLogger
                        .getAppender("ASYNC_FILE"))
                        .getAppender("FILE")).getOutputStream().flush();
            } catch (Exception e) {
                logger.error("Error while flushing loggers", e);
            }
        }
        Runtime.getRuntime().halt(-1);
    }

    public void logException(String msg, Throwable t){
        logRateLimited(msg, t);
    }

    /**
     * Logs an error to the error logger (the console and errors.log), rate-limited: the first
     * {@value #FULL_TRACES} errors with their stack trace, then one line for each distinct message
     * (at most {@value #DISTINCT_MESSAGES}) up to {@value #ONE_LINE_ERRORS} errors, then only a
     * count, which {@link #reportSuppressed} logs.
     */
    public static void logRateLimited(String msg, Throwable t) {
        int n = errors.incrementAndGet();
        if (n <= FULL_TRACES) {
            logger.error(msg, t);
            return;
        }
        if (n <= ONE_LINE_ERRORS && distinct.size() < DISTINCT_MESSAGES
                && distinct.add(stripCount(msg) + " | " + (t == null ? "" : t.getClass().getName()))) {
            logger.error("{} | {} (stack trace suppressed after {} errors)", msg, t, FULL_TRACES);
            return;
        }
        if (suppressed.incrementAndGet() == 1) {
            logger.error("[SWAT] Too many errors: further errors are only counted");
        }
    }

    /** The message without its instruction count, which differs between repetitions. */
    private static String stripCount(String msg) {
        int i = msg.lastIndexOf(" (at instruction: ");
        return i < 0 ? msg : msg.substring(0, i);
    }

    /** Logs how many errors were counted but not logged since the last report, if any. */
    public static void reportSuppressed() {
        int now = suppressed.get();
        int before = reportedSuppressed.getAndSet(now);
        if (now > before) {
            logger.error("[SWAT] {} further error(s) were not logged ({} in total)", now - before, errors.get());
        }
    }

    /** Clears the rate limit; only for tests. */
    static void resetRateLimit() {
        errors.set(0);
        suppressed.set(0);
        reportedSuppressed.set(0);
        distinct.clear();
        lastRethrown = null;
    }
}
