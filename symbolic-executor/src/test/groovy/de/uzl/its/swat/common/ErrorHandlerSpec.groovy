package de.uzl.its.swat.common

import ch.qos.logback.classic.Logger
import ch.qos.logback.classic.spi.ILoggingEvent
import ch.qos.logback.core.read.ListAppender
import de.uzl.its.swat.common.logging.GlobalLogger
import de.uzl.its.swat.config.Config
import spock.lang.Specification

/**
 * L1: ErrorHandler with exitOnError=false (set by the test task). A runtime error stops symbolic
 * tracking and returns instead of reaching the target; handleException keeps rethrowing, which
 * instrumentation and Prepare rely on; errors are logged rate-limited.
 */
class ErrorHandlerSpec extends Specification {

    ListAppender<ILoggingEvent> appender

    def setup() {
        assert !Config.instance().isExitOnError(): "the test task sets exitOnError=false"
        TrackingGuard.reset()
        ErrorHandler.resetRateLimit()
        appender = new ListAppender<>()
        appender.start()
        ((Logger) GlobalLogger.getErrorLogger()).addAppender(appender)
    }

    def cleanup() {
        ((Logger) GlobalLogger.getErrorLogger()).detachAppender(appender)
        TrackingGuard.reset()
        ErrorHandler.resetRateLimit()
    }

    def "a runtime error stops tracking and returns"() {
        when:
        new ErrorHandler().handleRuntimeError("Error visiting Instruction X", new IllegalStateException("broken shadow"))

        then:
        notThrown(Throwable)
        TrackingGuard.internalError
        TrackingGuard.isStopped()
        TrackingGuard.reason().contains("Error visiting Instruction X")
        TrackingGuard.reason().contains("broken shadow")
    }

    def "only the first reason is kept"() {
        when:
        new ErrorHandler().handleRuntimeError("first", new IllegalStateException("a"))
        new ErrorHandler().handleRuntimeError("second", new IllegalStateException("b"))

        then:
        TrackingGuard.reason().contains("first")
        !TrackingGuard.reason().contains("second")
    }

    def "handleException still rethrows"() {
        when:
        new ErrorHandler().handleException("rewrite failed", new IllegalStateException("x"))

        then:
        thrown(IllegalStateException)
        !TrackingGuard.internalError
    }

    def "a stack overflow is rethrown by both entry points"() {
        when:
        new ErrorHandler().handleRuntimeError("deep", new StackOverflowError())

        then:
        thrown(StackOverflowError)
        TrackingGuard.trackingLost
        !TrackingGuard.internalError
    }

    def "an error rethrown by handleException is not logged again at the boundary"() {
        given:
        def error = new AssertionError("[SWAT Assertion]: Addresses must match")
        try {
            new ErrorHandler().handleException("inside the visitor", error)
        } catch (AssertionError ignored) {
        }
        int before = appender.list.size()

        when: "the processor catches it wrapped, as SymbolicInstructionVisitor does"
        new ErrorHandler().handleRuntimeError("Error visiting Instruction", new RuntimeException(error))

        then:
        TrackingGuard.internalError
        !appender.list.subList(before, appender.list.size()).any { it.throwableProxy != null }
    }

    def "a looping error is logged rate-limited"() {
        when:
        10000.times { i ->
            ErrorHandler.logRateLimited("[SWAT Exception]: VALUE FETCH (at instruction: ${i})".toString(),
                    new IllegalStateException("Addresses must match"))
        }
        ErrorHandler.reportSuppressed()

        then: "a few stack traces, one line for the repeated message, then only a count"
        appender.list.count { it.throwableProxy != null } == ErrorHandler.FULL_TRACES
        appender.list.size() <= ErrorHandler.FULL_TRACES + 3
        appender.list.last().formattedMessage.contains("further error(s) were not logged")
    }

    def "distinct messages are logged one line each, up to a bound"() {
        when:
        5000.times { i ->
            ErrorHandler.logRateLimited("message ${i}".toString(), new IllegalStateException())
        }

        then:
        appender.list.count { it.throwableProxy != null } == ErrorHandler.FULL_TRACES
        appender.list.size() <= ErrorHandler.FULL_TRACES + ErrorHandler.DISTINCT_MESSAGES + 1
    }
}
