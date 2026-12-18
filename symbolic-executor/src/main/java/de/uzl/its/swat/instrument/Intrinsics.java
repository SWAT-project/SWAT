package de.uzl.its.swat.instrument;

import ch.qos.logback.classic.Logger;
import com.sap.fontus.taintaware.unified.IASString;
import de.uzl.its.swat.common.ErrorHandler;
import de.uzl.its.swat.common.PrintBox;
import com.fasterxml.jackson.core.JsonProcessingException;
import de.uzl.its.swat.common.TrackingGuard;
import de.uzl.its.swat.common.exceptions.NoThreadContextException;
import de.uzl.its.swat.common.exceptions.NotImplementedException;
import de.uzl.its.swat.common.exceptions.SWATException;
import de.uzl.its.swat.common.exceptions.ThreadAlreadyDisabledException;
import de.uzl.its.swat.common.logging.GlobalLogger;
import de.uzl.its.swat.config.Config;
import de.uzl.its.swat.instrument.svcomp.Verifier;
import de.uzl.its.swat.solver.LocalSolver;
import de.uzl.its.swat.common.Profile;
import de.uzl.its.swat.symbolic.dispatcher.SymbolicInstructionDispatcher;
import de.uzl.its.swat.symbolic.value.primitive.numeric.integral.BooleanValue;
import de.uzl.its.swat.symbolic.value.primitive.numeric.integral.IntValue;
import de.uzl.its.swat.symbolic.value.primitive.numeric.integral.ByteValue;
import de.uzl.its.swat.symbolic.value.primitive.numeric.integral.CharValue;
import de.uzl.its.swat.symbolic.value.primitive.numeric.integral.ShortValue;
import de.uzl.its.swat.symbolic.value.primitive.numeric.integral.LongValue;
import de.uzl.its.swat.symbolic.value.primitive.numeric.floatingpoint.FloatValue;
import de.uzl.its.swat.symbolic.value.primitive.numeric.floatingpoint.DoubleValue;
import de.uzl.its.swat.symbolic.value.reference.lang.StringValue;
import de.uzl.its.swat.thread.ThreadHandler;
import de.uzl.its.swat.witness.Witness;
import lombok.Getter;
import lombok.Setter;
import org.objectweb.asm.Type;

import java.util.*;
import java.util.function.Function;

import com.fasterxml.jackson.databind.ObjectMapper;

import static java.lang.Thread.currentThread;

@SuppressWarnings("unused")
public class Intrinsics {
    private static final Logger logger = GlobalLogger.getSymbolicExecutionLogger();
    private static final Config config = Config.instance();

    @Getter
    @Setter
    private static HashMap<String, Queue<String>> assignments = new HashMap<>();
    private static long uid = 0;

    public static long getNextUid() {
        return uid++;
    }
    /** Reserves n consecutive uids and returns the first (see Utils.liftStringArrayElements). */
    public static long reserveUids(int n) {
        long first = uid;
        uid += n;
        return first;
    }
    public static long peekCurrentUid() {
        return uid;
    }



    public static void unsupported() {
        new ErrorHandler().handleRuntimeError("Unsupported functionality triggered",
                new SWATException("Unsupported functionality triggered"));
    }

    /**
     * Initializes symbolic or coverage only tracking for the current execution. The method call is
     * added during instrumentation
     *
     * @param endpoint The name of the endpoint.
     */
    public static void init(String endpoint) {
        try {
            long threadId = currentThread().getId();
            if (ThreadHandler.hasThreadContext(threadId)) {
                if (ThreadHandler.enterStartedEndpoint(threadId)) {
                    // The entry class's static initializer started the execution (initBeforeEntry).
                    // Its locals live in the initial frame that the endpoint now runs in.
                    ThreadHandler.getSymbolicVisitor(threadId).getStack().getActiveFrame().clearLocals();
                    logger.info("Entering endpoint {} started by its static initializer (Thread: {})",
                            endpoint, threadId);
                    return;
                }
                // An endpoint called from within a running one (e.g. a harness main calling
                // another main) continues the running symbolic execution.
                ThreadHandler.enterNestedEndpoint(threadId);
                logger.info("Entering nested endpoint {} (Thread: {})", endpoint, threadId);
                return;
            }
            startExecution(endpoint);
        } catch (Throwable t) {
            // The ErrorHandler has to be here as this method transfers control to the target domain
            new ErrorHandler().handleRuntimeError("Error during initialization of symbolic engine: ", t);
        }
    }

    /**
     * Starts symbolic tracking in the static initializer of the entry class, which the JVM runs
     * before the entry method, so that inputs read there (e.g. a static field initialised with a
     * Verifier.nondet* call) are tracked. The entry method's init call then continues this
     * execution. Does nothing if the thread's execution is already running. The method call is
     * added during instrumentation.
     *
     * @param endpoint The name of the endpoint whose class is being initialised.
     */
    public static void initBeforeEntry(String endpoint) {
        try {
            long threadId = currentThread().getId();
            if (ThreadHandler.hasThreadContext(threadId)) {
                return;
            }
            startExecution(endpoint);
            ThreadHandler.setStartedBeforeEndpoint(threadId);
        } catch (Throwable t) {
            // The ErrorHandler has to be here as this method transfers control to the target domain
            new ErrorHandler().handleRuntimeError("Error during initialization of symbolic engine: ", t);
        }
    }

    private static void startExecution(String endpoint) throws Exception {
        Profile.mark("exec.start");
        int endpointID;
        if (config.getInstrumentationTransformer().equals(TransformerType.SV_COMP)) {
            endpointID = 0;
        } else {
            endpointID = endpoint.hashCode();
        }
        ThreadHandler.addThreadContext(currentThread().getId(), endpoint, endpointID);
        Profile.mark("exec.context");

        logger.info(
                new PrintBox(
                        60,
                        "Symbolic execution started (Thread: "
                                + Thread.currentThread().getId()
                                + ")",
                        new ArrayList<>(
                                List.of(
                                        new String[]{
                                                "Execution started (Thread: "
                                                        + Thread.currentThread().getId()
                                                        + ")",
                                                "Threads (tracked / active): ("
                                                        + ThreadHandler.getThreadCount()
                                                        + " / "
                                                        + Thread.activeCount()
                                                        + ")",
                                                "Method: " + endpoint,
                                                "ID: " + endpointID
                                        })))
                        .toString());
    }


    /**
     * Whether the running endpoint was entered from within a running one (a recursive call, or an
     * overload the parameter pattern also matches). Its parameter prologue then lifts nothing: the
     * parameters keep the caller's values, symbolic or concrete, as for any other call
     * (AbstractMethodAdapter.handleMethodParameters). The symbolic side only takes the concrete
     * result (InternalInvocation).
     */
    public static boolean isNestedEndpoint() {
        try {
            return ThreadHandler.inNestedEndpoint(currentThread().getId());
        } catch (Throwable t) {
            // The ErrorHandler has to be here as this method transfers control to the target domain
            new ErrorHandler().handleRuntimeError("Error checking for a nested endpoint", t);
            return false;
        }
    }

    /**
     * The most elements of a String[] parameter that are lifted (Utils.liftStringArrayElements),
     * each with its own uid from a block the parameter reserves.
     */
    public static final int MAX_LIFTED_STRING_ELEMENTS = 99;

    /**
     * How many elements of a String[] parameter its prologue lifts: all, but at most
     * {@link #MAX_LIFTED_STRING_ELEMENTS}; the rest stay concrete (recorded as an unlifted
     * parameter). Concrete on the symbolic side (InternalInvocation).
     *
     * @param array the parameter, may be null (nothing to lift)
     * @param label the parameter as TraceDTO.unliftedParameters names it
     */
    public static int liftableStringElements(String[] array, String label) {
        if (array == null) {
            return 0;
        }
        if (array.length > MAX_LIFTED_STRING_ELEMENTS) {
            logger.warn("Only the first {} of the {} elements of parameter {} are symbolic",
                    MAX_LIFTED_STRING_ELEMENTS, array.length, label);
            unliftedParameter(label + " from element " + MAX_LIFTED_STRING_ELEMENTS);
            return MAX_LIFTED_STRING_ELEMENTS;
        }
        return array.length;
    }

    /**
     * Records that a parameter of the running window stays concrete because SWAT cannot lift it
     * (TraceDTO unliftedParameters, a diagnostic: a verdict holds for the symbolic parameters only).
     * The call is emitted in the parameter prologue (AbstractMethodAdapter.handleMethodParameters).
     */
    public static void unliftedParameter(String label) {
        try {
            ThreadHandler.addUnliftedParameter(currentThread().getId(), label);
        } catch (Throwable t) {
            // The ErrorHandler has to be here as this method transfers control to the target domain
            new ErrorHandler().handleRuntimeError("Error recording an unlifted parameter", t);
        }
    }

    /**
     * Marks the start of code SWAT inlined into a target method. Only the symbolic side acts on it
     * (InternalInvocation, ShadowContext.enterInlinedSwatCode).
     */
    public static void enterInlinedSwatCode() {}

    /** Marks the end of code SWAT inlined into a target method, see {@link #enterInlinedSwatCode}. */
    public static void leaveInlinedSwatCode() {}

    /**
     * Finishes symbolic tracking and initializes constrain transfer to coordinator. Method call
     * added during instrumentation.
     */
    public static void terminate() {
        Profile.mark("terminate.start");
        try {
            if (ThreadHandler.leaveNestedEndpoint(currentThread().getId())) {
                logger.info("Leaving nested endpoint (Thread: {})", currentThread().getId());
                return;
            }
            Transformer.logMissedClasses();
            disableForTermination(currentThread().getId());
            logger.info(
                    new PrintBox(
                            60,
                            "Symbolic execution finished (Thread: "
                                    + currentThread().getId()
                                    + ")",
                            new ArrayList<>(
                                    List.of(
                                            new String[] {
                                                    "Threads (tracked / active): ("
                                                            + ThreadHandler.getThreadCount()
                                                            + " / "
                                                            + Thread.activeCount()
                                                            + ")",
                                            })))
                            .toString());

            switch (config.getSolverMode()) {
                case LOCAL:
                    if (!ThreadHandler.isThreadContextAborted(currentThread().getId())) {
                        LocalSolver.solve();
                    }
                    break;
                case HTTP:
                    if (!ThreadHandler.isThreadContextAborted(currentThread().getId())) {
                        ThreadHandler.sendData(currentThread().getId());
                    }
                    break;
                case PRINT:
                    if (!ThreadHandler.isThreadContextAborted(currentThread().getId())) {
                        printTrace(currentThread().getId());
                    }
                    break;
                case NONE:
                    break;
                default:
                    throw new SWATException("Unknown solver mode");
            }

            SymbolicInstructionDispatcher.flush(); // TODO WTF does that do? calls log(null) <- I think what this does is removing that last symbolic instruction from the pipeline as symbolic execution is always one behind.
            // An SV-COMP run is one execution per JVM, which exits right after it. Closing the
            // solver context there only costs time: Z3 frees the terms of the trace one by one,
            // which takes minutes after a long trace.
            if (!config.getInstrumentationTransformer().equals(TransformerType.SV_COMP)) {
                ThreadHandler.removeSolverContext(currentThread().getId());
                // A long-running target (an HTTP endpoint) executes many times in one JVM: the
                // witness data (the violation) belongs to the trace just sent, not to the next.
                Witness.reset();
            }
            ThreadHandler.removeThreadContext(currentThread().getId());
            ErrorHandler.reportSuppressed();
            Profile.mark("terminate.end");
        } catch (NoThreadContextException e) {
            logger.warn(e.toString());
            logger.warn(
                    "======= Trying to terminate thread context without having started it. This"
                            + " might be expected behavior in case of exceptions thrown before handling"
                            + " of symbolicexecution. =======");
        } catch (Throwable t) {
            // The ErrorHandler has to be here as this method transfers control to the target domain
            new ErrorHandler().handleRuntimeError("Error terminating symbolic tracking", t);
        }
    }

    /**
     * Disables the thread context at the end of an execution. A context that is disabled already
     * (and not aborted) means that SWAT stopped tracking inside its own code and never resumed:
     * the rest of the execution is missing from the trace. The trace is still sent, marked as
     * context loss (TrackingGuard internalError), instead of being dropped.
     */
    private static void disableForTermination(long threadId) throws NoThreadContextException {
        try {
            ThreadHandler.disableThreadContext(threadId);
        } catch (ThreadAlreadyDisabledException e) {
            TrackingGuard.stop("symbolic tracking was still disabled at the end of the execution");
            logger.error("[SWAT] Symbolic tracking of thread {} was still disabled at the end of the execution:"
                    + " sending its trace as symbolic context loss", threadId);
        }
    }

    private static void printTrace(long threadId) throws NoThreadContextException, NotImplementedException, JsonProcessingException {
        System.out.println(ThreadHandler.getSymbolicVisitor(threadId).getSymbolicTraceHandler().getTraceDTO(ThreadHandler.getStatsStorage(threadId), threadId));
    }

    /**
     * Sends (HTTP) or prints (PRINT) the traces of target threads whose symbolic execution is still
     * active when the JVM shuts down, i.e. the target ended the run abruptly (System.exit) before
     * reaching the instrumented end of its entry method. Executions that terminated normally have
     * removed their context already, so this is a no-op for them. Runs in the shutdown hook
     * registered by the Transformer, hence on another thread than the target; errors are logged
     * only. Instrumented exit calls end the execution before the JVM shuts down ({@link
     * de.uzl.its.swat.instrument.svcomp.SystemExit}); this hook is the fallback for the exits that
     * bypass them (uninstrumented callers, reflection).
     */
    public static void terminateOnShutdown() {
        for (long threadId : ThreadHandler.getActiveThreadContextIds()) {
            try {
                logger.warn(
                        "JVM shutdown with an active symbolic execution (thread {}), e.g. System.exit in the target: sending its trace",
                        threadId);
                disableForTermination(threadId);
                if (ThreadHandler.isThreadContextAborted(threadId)) {
                    continue;
                }
                switch (config.getSolverMode()) {
                    case HTTP:
                        ThreadHandler.sendData(threadId);
                        break;
                    case PRINT:
                        printTrace(threadId);
                        break;
                    default:
                        break;
                }
            } catch (Throwable t) {
                logger.error("Error sending the trace of thread {} on shutdown", threadId, t);
            }
        }
        ErrorHandler.reportSuppressed();
    }

    public static void retrieveAssignments() {
        PrintBox printBox = new PrintBox(60, "Retrieving assignments");
        System.getProperties().forEach((key, value) -> {
            if (key.toString().startsWith("swat.assignment.")) {
                // Add the single value to the back of the queue.
                String name = key.toString().replace("swat.assignment.", "");
                Queue<String> queue = assignments.getOrDefault(name, new LinkedList<>());
                queue.add((String) value);
                assignments.put(name, queue);
                printBox.addMsg("Assignment with name: " + name + " and (encoded) value: " + value + " registered");
            }
        });
        logger.info(printBox.toString());
    }

    /**
     * Generic method to inject an assignment.
     *
     * It builds the key using the provided symbolic prefix and uid, checks whether an assignment is available,
     * and if so uses the provided parse function to convert the stored string into the desired type.
     *
     * @param uid            Unique identifier for the variable.
     * @param value          The original concrete value.
     * @param symbolicPrefix The symbolic prefix (e.g. obtained via StringValue.getSymbolicPrefix()).
     * @param parseFunction  A function to convert a String into the type T.
     * @param type           The type of the value.
     * @param <T>            The type of the value.
     * @return The assignment provided by the symbolic engine if available, otherwise the original value.
     */
    public static <T> T injectAssignmentGeneric(long uid, T value, String symbolicPrefix,
                                                Function<String, T> parseFunction,
                                                Type type){
        if (assignments.isEmpty()) {
            // No -Dswat.assignment.* given (e.g. the first run): every value stays as it is
            return value;
        }
        try{
            PrintBox printBox = new PrintBox(60, "Injecting assignment for " + type + " " + uid);
            String prefix = symbolicPrefix + "_";
            String requestedName = prefix + uid;
            String newId = String.valueOf(uid);
            int occurrence = ThreadHandler.getSymbolicIdxOccurrence(currentThread().getId()).getOrDefault(requestedName, 0);
            if (occurrence > 0) {
                newId = uid + String.format("%02d", occurrence);
                logger.warn("Multiple calls to injectAssignment with the same name: {}. Assigning new idx: {}", requestedName, newId);
            }
            requestedName = prefix + newId;
            printBox.addMsg("Requested assignment: " + requestedName);
            if (assignments.containsKey(requestedName) && !assignments.get(requestedName).isEmpty()) {
                printBox.addMsg("Assignment available!");
                String assignmentStr = assignments.get(prefix + newId).remove();
                T parsedValue = parseFunction.apply(assignmentStr);
                printBox.addMsg("Returning: " + parsedValue);
                logger.info(printBox.toString());
                return parsedValue;
            } else {
                printBox.addMsg("No assignment available, returning original value");
                logger.info(printBox.toString());
                return value;
            }
        } catch (Throwable t) {
            // The ErrorHandler has to be here as this method transfers control to the target domain
            new ErrorHandler().handleRuntimeError("Error during assignment injection", t);
            return value;
        }
    }

    // Overloads for String and primitive wrapper types.

    public static String injectAssignment(String value, long uid) {
        // Escaped by the explorer as for Verifier.nondetString: a NUL or a lone surrogate cannot be
        // passed on the command line, and other non-ASCII chars would depend on how the JVM decodes
        // its arguments. A fresh object, as there: SWAT tracks Strings by identity, and
        // unescape("") is the interned "".
        return injectAssignmentGeneric(uid, value, StringValue.getSymbolicPrefix(),
                s -> new String(Verifier.unescape(s)), Type.getType(String.class));
    }

    public static int injectAssignment(int value, long uid) {
        return injectAssignmentGeneric(uid, value, IntValue.getSymbolicPrefix(),
                Integer::parseInt, Type.INT_TYPE);
    }

    public static Integer injectAssignment(Integer value, long uid) {
        return injectAssignmentGeneric(uid, value, IntValue.getSymbolicPrefix(),
                Integer::parseInt, Type.INT_TYPE);
    }

    public static boolean injectAssignment(boolean value, long uid) {
        return injectAssignmentGeneric(uid, value, BooleanValue.getSymbolicPrefix(),
                Boolean::parseBoolean, Type.BOOLEAN_TYPE);
    }

    public static Boolean injectAssignment(Boolean value, long uid) {
        return injectAssignmentGeneric(uid, value, BooleanValue.getSymbolicPrefix(),
                Boolean::parseBoolean, Type.BOOLEAN_TYPE);
    }

    public static byte injectAssignment(byte value, long uid) {
        return injectAssignmentGeneric(uid, value, ByteValue.getSymbolicPrefix(),
                Byte::parseByte, Type.BYTE_TYPE);
    }

    public static Byte injectAssignment(Byte value, long uid) {
        return injectAssignmentGeneric(uid, value, ByteValue.getSymbolicPrefix(),
                Byte::parseByte, Type.BYTE_TYPE);
    }

    public static char injectAssignment(char value, long uid) {
        // The explorer sends a char as its code, as for Verifier.nondetChar
        return injectAssignmentGeneric(uid, value, CharValue.getSymbolicPrefix(),
                s -> (char) Integer.parseInt(s), Type.CHAR_TYPE);
    }

    public static Character injectAssignment(Character value, long uid) {
        // The explorer sends a char as its code, as for Verifier.nondetChar
        return injectAssignmentGeneric(uid, value, CharValue.getSymbolicPrefix(),
                s -> (char) Integer.parseInt(s), Type.CHAR_TYPE);
    }

    public static short injectAssignment(short value, long uid) {
        return injectAssignmentGeneric(uid, value, ShortValue.getSymbolicPrefix(),
                Short::parseShort, Type.SHORT_TYPE);
    }

    public static Short injectAssignment(Short value, long uid) {
        return injectAssignmentGeneric(uid, value, ShortValue.getSymbolicPrefix(),
                Short::parseShort, Type.SHORT_TYPE);
    }

    public static long injectAssignment(long value, long uid) {
        return injectAssignmentGeneric(uid, value, LongValue.getSymbolicPrefix(),
                Long::parseLong, Type.LONG_TYPE);
    }

    public static Long injectAssignment(Long value, long uid) {
        return injectAssignmentGeneric(uid, value, LongValue.getSymbolicPrefix(),
                Long::parseLong, Type.LONG_TYPE);
    }

    public static float injectAssignment(float value, long uid) {
        Function<String, Float> parseFunction = s ->  {
            int enc = Integer.parseUnsignedInt(s);
            return Float.intBitsToFloat(enc);
        };
        return injectAssignmentGeneric(uid, value, FloatValue.getSymbolicPrefix(),
                parseFunction, Type.FLOAT_TYPE);
    }

    public static Float injectAssignment(Float value, long uid) {
        Function<String, Float> parseFunction = s ->  {
            int enc = Integer.parseUnsignedInt(s);
            return Float.intBitsToFloat(enc);
        };
        return injectAssignmentGeneric(uid, value, FloatValue.getSymbolicPrefix(),
                parseFunction, Type.FLOAT_TYPE);
    }

    public static double injectAssignment(double value, long uid) {
        Function<String, Double> parseFunction = s ->  {
            long enc = Long.parseUnsignedLong(s);
            return Double.longBitsToDouble(enc);
        };
        return injectAssignmentGeneric(uid, value, DoubleValue.getSymbolicPrefix(),
                parseFunction, Type.DOUBLE_TYPE);
    }

    public static Double injectAssignment(Double value, long uid) {
        Function<String, Double> parseFunction = s ->  {
            long enc = Long.parseUnsignedLong(s);
            return Double.longBitsToDouble(enc);
        };
        return injectAssignmentGeneric(uid, value, DoubleValue.getSymbolicPrefix(),
                parseFunction, Type.DOUBLE_TYPE);
    }

    public static Object injectAssignment(Object value, long uid) {
        // For now, just return the original value - assignment injection for lists is complex
        logger.info("[DSE] Assignment injection for Object (returning original)");
        return value;
    }
    // List injectAssignment methods
    public static java.util.List injectAssignment(java.util.List value, long uid) {
        // For now, just return the original value - assignment injection for lists is complex
        logger.info("[DSE] Assignment injection for List (returning original): {}", value);
        return value;
    }

    public static java.util.ArrayList injectAssignment(java.util.ArrayList value, long uid) {
        // For now, just return the original value - assignment injection for lists is complex  
        logger.info("[DSE] Assignment injection for ArrayList (returning original): {}", value);
        return value;
    }

    public static java.util.LinkedList injectAssignment(java.util.LinkedList value, long uid) {
        // For now, just return the original value - assignment injection for lists is complex
        logger.info("[DSE] Assignment injection for LinkedList (returning original): {}", value);
        return value;
    }

    // Array injection methods
    public static int[] injectAssignment(int[] value, long uid) {
        return injectAssignmentGeneric(uid, value, "[I",
                Intrinsics::parseIntArray, Type.getType(int[].class));
    }

    public static long[] injectAssignment(long[] value, long uid) {
        return injectAssignmentGeneric(uid, value, "[J",
                Intrinsics::parseLongArray, Type.getType(long[].class));
    }

    public static boolean[] injectAssignment(boolean[] value, long uid) {
        return injectAssignmentGeneric(uid, value, "[Z",
                Intrinsics::parseBooleanArray, Type.getType(boolean[].class));
    }

    public static byte[] injectAssignment(byte[] value, long uid) {
        return injectAssignmentGeneric(uid, value, "[B",
                Intrinsics::parseByteArray, Type.getType(byte[].class));
    }

    public static char[] injectAssignment(char[] value, long uid) {
        return injectAssignmentGeneric(uid, value, "[C",
                Intrinsics::parseCharArray, Type.getType(char[].class));
    }

    public static short[] injectAssignment(short[] value, long uid) {
        return injectAssignmentGeneric(uid, value, "[S",
                Intrinsics::parseShortArray, Type.getType(short[].class));
    }

    public static float[] injectAssignment(float[] value, long uid) {
        return injectAssignmentGeneric(uid, value, "[F",
                Intrinsics::parseFloatArray, Type.getType(float[].class));
    }

    public static double[] injectAssignment(double[] value, long uid) {
        return injectAssignmentGeneric(uid, value, "[D",
                Intrinsics::parseDoubleArray, Type.getType(double[].class));
    }

    public static String[] injectAssignment(String[] value, long uid) {
        return injectAssignmentGeneric(uid, value, "[Ljava/lang/String;",
                Intrinsics::parseStringArray, Type.getType(String[].class));
    }

    // Shared ObjectMapper instance for JSON parsing (thread-safe)
    private static final ObjectMapper JSON_MAPPER = new ObjectMapper();

    // Array parsing helper methods using Jackson for proper JSON parsing
    private static int[] parseIntArray(String json) {
        try {
            // Use Jackson to parse JSON array into String array
            String[] parts = JSON_MAPPER.readValue(json, String[].class);
            int[] result = new int[parts.length];
            // Use existing proven parsing logic for each string element
            for (int i = 0; i < parts.length; i++) {
                result[i] = Integer.parseInt(parts[i].trim());
            }
            return result;
        } catch (Exception e) {
            throw new RuntimeException("Failed to parse int array from JSON: " + json, e);
        }
    }

    private static long[] parseLongArray(String json) {
        try {
            String[] parts = JSON_MAPPER.readValue(json, String[].class);
            long[] result = new long[parts.length];
            for (int i = 0; i < parts.length; i++) {
                result[i] = Long.parseLong(parts[i].trim());
            }
            return result;
        } catch (Exception e) {
            throw new RuntimeException("Failed to parse long array from JSON: " + json, e);
        }
    }

    private static boolean[] parseBooleanArray(String json) {
        try {
            String[] parts = JSON_MAPPER.readValue(json, String[].class);
            boolean[] result = new boolean[parts.length];
            for (int i = 0; i < parts.length; i++) {
                result[i] = Boolean.parseBoolean(parts[i].trim());
            }
            return result;
        } catch (Exception e) {
            throw new RuntimeException("Failed to parse boolean array from JSON: " + json, e);
        }
    }

    private static byte[] parseByteArray(String json) {
        try {
            String[] parts = JSON_MAPPER.readValue(json, String[].class);
            byte[] result = new byte[parts.length];
            for (int i = 0; i < parts.length; i++) {
                result[i] = Byte.parseByte(parts[i].trim());
            }
            return result;
        } catch (Exception e) {
            throw new RuntimeException("Failed to parse byte array from JSON: " + json, e);
        }
    }

    private static char[] parseCharArray(String json) {
        try {
            String[] parts = JSON_MAPPER.readValue(json, String[].class);
            char[] result = new char[parts.length];
            for (int i = 0; i < parts.length; i++) {
                String part = parts[i].trim();
                if (part.length() == 1) {
                    result[i] = part.charAt(0);
                } else {
                    result[i] = (char) Integer.parseInt(part);
                }
            }
            return result;
        } catch (Exception e) {
            throw new RuntimeException("Failed to parse char array from JSON: " + json, e);
        }
    }

    private static short[] parseShortArray(String json) {
        try {
            String[] parts = JSON_MAPPER.readValue(json, String[].class);
            short[] result = new short[parts.length];
            for (int i = 0; i < parts.length; i++) {
                result[i] = Short.parseShort(parts[i].trim());
            }
            return result;
        } catch (Exception e) {
            throw new RuntimeException("Failed to parse short array from JSON: " + json, e);
        }
    }

    private static float[] parseFloatArray(String json) {
        try {
            String[] parts = JSON_MAPPER.readValue(json, String[].class);
            float[] result = new float[parts.length];
            for (int i = 0; i < parts.length; i++) {
                result[i] = Float.parseFloat(parts[i].trim());
            }
            return result;
        } catch (Exception e) {
            throw new RuntimeException("Failed to parse float array from JSON: " + json, e);
        }
    }

    private static double[] parseDoubleArray(String json) {
        try {
            String[] parts = JSON_MAPPER.readValue(json, String[].class);
            double[] result = new double[parts.length];
            for (int i = 0; i < parts.length; i++) {
                result[i] = Double.parseDouble(parts[i].trim());
            }
            return result;
        } catch (Exception e) {
            throw new RuntimeException("Failed to parse double array from JSON: " + json, e);
        }
    }

    private static String[] parseStringArray(String json) {
        try {
            // Parse JSON array directly into String array
            // Jackson handles proper JSON string escaping (quotes, commas, etc.)
            return JSON_MAPPER.readValue(json, String[].class);
        } catch (Exception e) {
            throw new RuntimeException("Failed to parse String array from JSON: " + json, e);
        }
    }

    // Lift methods simply log that symbolic tracking is being initialized
    public static String liftValue(String value, long uid) {
        logger.info("[DSE] Initializing symbolic tracking for String: {}", value);
        return value;
    }

    public static IASString liftValue(IASString value, long uid) {
        logger.info("[DSE] Initializing symbolic tracking for String: {}", value);
        return value;
    }

    public static int liftValue(int value, long uid) {
        logger.info("[DSE] Initializing symbolic tracking for Integer: {}", value);
        return value;
    }

    public static Integer liftValue(Integer value, long uid) {
        logger.info("[DSE] Initializing symbolic tracking for Integer: {}", value);
        return value;
    }

    public static boolean liftValue(boolean value, long uid) {
        logger.info("[DSE] Initializing symbolic tracking for Boolean: {}", value);
        return value;
    }

    public static Boolean liftValue(Boolean value, long uid) {
        logger.info("[DSE] Initializing symbolic tracking for Boolean: {}", value);
        return value;
    }

    public static byte liftValue(byte value, long uid) {
        logger.info("[DSE] Initializing symbolic tracking for Byte: {}", value);
        return value;
    }

    public static Byte liftValue(Byte value, long uid) {
        logger.info("[DSE] Initializing symbolic tracking for Byte: {}", value);
        return value;
    }

    public static char liftValue(char value, long uid) {
        logger.info("[DSE] Initializing symbolic tracking for Character: {}", value);
        return value;
    }

    public static Character liftValue(Character value, long uid) {
        logger.info("[DSE] Initializing symbolic tracking for Character: {}", value);
        return value;
    }

    public static short liftValue(short value, long uid) {
        logger.info("[DSE] Initializing symbolic tracking for Short: {}", value);
        return value;
    }

    public static Short liftValue(Short value, long uid) {
        logger.info("[DSE] Initializing symbolic tracking for Short: {}", value);
        return value;
    }

    public static long liftValue(long value, long uid) {
        logger.info("[DSE] Initializing symbolic tracking for Long: {}", value);
        return value;
    }

    public static Long liftValue(Long value, long uid) {
        logger.info("[DSE] Initializing symbolic tracking for Long: {}", value);
        return value;
    }

    public static float liftValue(float value, long uid) {
        logger.info("[DSE] Initializing symbolic tracking for Float: {}", value);
        return value;
    }


    public static Float liftValue(Float value, long uid) {
        logger.info("[DSE] Initializing symbolic tracking for Float: {}", value);
        return value;
    }

    public static double liftValue(double value, long uid) {
        logger.info("[DSE] Initializing symbolic tracking for Double: {}", value);
        return value;
    }

    public static Double liftValue(Double value, long uid) {
        logger.info("[DSE] Initializing symbolic tracking for Double: {}", value);
        return value;
    }

    // Lift methods simply log that symbolic tracking is being initialized
    public static String liftValue(String value, String prefix, long uid) {
        logger.info("[DSE] Initializing symbolic tracking for String: {}", value);
        return value;
    }

    public static int liftValue(int value, String prefix, long uid) {
        logger.info("[DSE] Initializing symbolic tracking for Integer: {}", value);
        return value;
    }

    public static Integer liftValue(Integer value, String prefix, long uid) {
        logger.info("[DSE] Initializing symbolic tracking for Integer: {}", value);
        return value;
    }

    public static boolean liftValue(boolean value, String prefix, long uid) {
        logger.info("[DSE] Initializing symbolic tracking for Boolean: {}", value);
        return value;
    }

    public static Boolean liftValue(Boolean value, String prefix, long uid) {
        logger.info("[DSE] Initializing symbolic tracking for Boolean: {}", value);
        return value;
    }

    public static byte liftValue(byte value, String prefix, long uid) {
        logger.info("[DSE] Initializing symbolic tracking for Byte: {}", value);
        return value;
    }

    public static Byte liftValue(Byte value, String prefix, long uid) {
        logger.info("[DSE] Initializing symbolic tracking for Byte: {}", value);
        return value;
    }

    public static char liftValue(char value, String prefix, long uid) {
        logger.info("[DSE] Initializing symbolic tracking for Character: {}", value);
        return value;
    }

    public static Character liftValue(Character value, String prefix, long uid) {
        logger.info("[DSE] Initializing symbolic tracking for Character: {}", value);
        return value;
    }

    public static short liftValue(short value, String prefix, long uid) {
        logger.info("[DSE] Initializing symbolic tracking for Short: {}", value);
        return value;
    }

    public static Short liftValue(Short value, String prefix, long uid) {
        logger.info("[DSE] Initializing symbolic tracking for Short: {}", value);
        return value;
    }

    public static long liftValue(long value, String prefix, long uid) {
        logger.info("[DSE] Initializing symbolic tracking for Long: {}", value);
        return value;
    }

    public static Long liftValue(Long value, String prefix, long uid) {
        logger.info("[DSE] Initializing symbolic tracking for Long: {}", value);
        return value;
    }

    public static float liftValue(float value, String prefix, long uid) {
        logger.info("[DSE] Initializing symbolic tracking for Float: {}", value);
        return value;
    }

    public static Float liftValue(Float value, String prefix, long uid) {
        logger.info("[DSE] Initializing symbolic tracking for Float: {}", value);
        return value;
    }

    public static double liftValue(double value, String prefix, long uid) {
        logger.info("[DSE] Initializing symbolic tracking for Double: {}", value);
        return value;
    }


    public static Object liftValue(Object value, long uid) {
        logger.info("[DSE] (Potentially) initializing symbolic tracking for Object : {}", value );
        return value;
    }
    public static Object liftValue(Object value, String prefix, long uid) {
        logger.info("[DSE] (Potentially) initializing symbolic tracking for Object : {}", value );
        return value;
    }
    // List lifting methods
    public static java.util.List liftValue(java.util.List value, long uid) {
        logger.info("[DSE] Initializing symbolic tracking for List with size: {}", value != null ? value.size() : 0);
        return value;
    }

    public static java.util.ArrayList liftValue(java.util.ArrayList value, long uid) {
        logger.info("[DSE] Initializing symbolic tracking for ArrayList with size: {}", value != null ? value.size() : 0);
        return value;
    }

    public static java.util.LinkedList liftValue(java.util.LinkedList value, long uid) {
        logger.info("[DSE] Initializing symbolic tracking for LinkedList with size: {}", value != null ? value.size() : 0);
        return value;
    }

    public static java.util.List liftValue(java.util.List value, String prefix, long uid) {
        logger.info("[DSE] Initializing symbolic tracking for List with prefix '{}' and size: {}", prefix, value != null ? value.size() : 0);
        return value;
    }

    public static java.util.ArrayList liftValue(java.util.ArrayList value, String prefix, long uid) {
        logger.info("[DSE] Initializing symbolic tracking for ArrayList with prefix '{}' and size: {}", prefix, value != null ? value.size() : 0);
        return value;
    }

    public static java.util.LinkedList liftValue(java.util.LinkedList value, String prefix, long uid) {
        logger.info("[DSE] Initializing symbolic tracking for LinkedList with prefix '{}' and size: {}", prefix, value != null ? value.size() : 0);
        return value;
    }

    // Array lifting methods
    public static int[] liftValue(int[] value, long uid) {
        logger.info("[DSE] Initializing symbolic tracking for int[] with length: {}", value != null ? value.length : 0);
        return value;
    }

    public static long[] liftValue(long[] value, long uid) {
        logger.info("[DSE] Initializing symbolic tracking for long[] with length: {}", value != null ? value.length : 0);
        return value;
    }

    public static boolean[] liftValue(boolean[] value, long uid) {
        logger.info("[DSE] Initializing symbolic tracking for boolean[] with length: {}", value != null ? value.length : 0);
        return value;
    }

    public static byte[] liftValue(byte[] value, long uid) {
        logger.info("[DSE] Initializing symbolic tracking for byte[] with length: {}", value != null ? value.length : 0);
        return value;
    }

    public static char[] liftValue(char[] value, long uid) {
        logger.info("[DSE] Initializing symbolic tracking for char[] with length: {}", value != null ? value.length : 0);
        return value;
    }

    public static short[] liftValue(short[] value, long uid) {
        logger.info("[DSE] Initializing symbolic tracking for short[] with length: {}", value != null ? value.length : 0);
        return value;
    }

    public static float[] liftValue(float[] value, long uid) {
        logger.info("[DSE] Initializing symbolic tracking for float[] with length: {}", value != null ? value.length : 0);
        return value;
    }

    public static double[] liftValue(double[] value, long uid) {
        logger.info("[DSE] Initializing symbolic tracking for double[] with length: {}", value != null ? value.length : 0);
        return value;
    }

    public static String[] liftValue(String[] value, long uid) {
        logger.info("[DSE] Initializing symbolic tracking for String[] with length: {}", value != null ? value.length : 0);
        return value;
    }

    // Array lifting methods with prefix
    public static int[] liftValue(int[] value, String prefix, long uid) {
        logger.info("[DSE] Initializing symbolic tracking for int[] with prefix '{}' and length: {}", prefix, value != null ? value.length : 0);
        return value;
    }

    public static long[] liftValue(long[] value, String prefix, long uid) {
        logger.info("[DSE] Initializing symbolic tracking for long[] with prefix '{}' and length: {}", prefix, value != null ? value.length : 0);
        return value;
    }

    public static boolean[] liftValue(boolean[] value, String prefix, long uid) {
        logger.info("[DSE] Initializing symbolic tracking for boolean[] with prefix '{}' and length: {}", prefix, value != null ? value.length : 0);
        return value;
    }

    public static byte[] liftValue(byte[] value, String prefix, long uid) {
        logger.info("[DSE] Initializing symbolic tracking for byte[] with prefix '{}' and length: {}", prefix, value != null ? value.length : 0);
        return value;
    }

    public static char[] liftValue(char[] value, String prefix, long uid) {
        logger.info("[DSE] Initializing symbolic tracking for char[] with prefix '{}' and length: {}", prefix, value != null ? value.length : 0);
        return value;
    }

    public static short[] liftValue(short[] value, String prefix, long uid) {
        logger.info("[DSE] Initializing symbolic tracking for short[] with prefix '{}' and length: {}", prefix, value != null ? value.length : 0);
        return value;
    }

    public static float[] liftValue(float[] value, String prefix, long uid) {
        logger.info("[DSE] Initializing symbolic tracking for float[] with prefix '{}' and length: {}", prefix, value != null ? value.length : 0);
        return value;
    }

    public static double[] liftValue(double[] value, String prefix, long uid) {
        logger.info("[DSE] Initializing symbolic tracking for double[] with prefix '{}' and length: {}", prefix, value != null ? value.length : 0);
        return value;
    }

    public static String[] liftValue(String[] value, String prefix, long uid) {
        logger.info("[DSE] Initializing symbolic tracking for String[] with prefix '{}' and length: {}", prefix, value != null ? value.length : 0);
        return value;
    }

    /**
     * Stub function, call is added during instrumentation
     *
     * @param arg The value (argument) to check
     * @param identifier The type identifier of the arg
     * @param sink The identifier of the sink
     */
    @SuppressWarnings("unused")
    public static void checkSink(Object arg, String identifier, String sink) {}

    /**
     * Stub function, call is added during instrumentation
     *
     * @param arg1 The first value (argument) to check
     * @param arg2 The second value (argument) to check
     * @param identifier The type identifier of the arguments (arg1, arg2)
     * @param sink The identifier of the sink
     */
    @SuppressWarnings("unused")
    public static void checkSink(Object arg1, Object arg2, String identifier, String sink) {}

    /**
     * Stub function, call is added during instrumentation
     *
     * @param arg1 The first value (argument) to check
     * @param arg2 The second value (argument) to check
     * @param arg3 The third value (argument) to check
     * @param identifier The type identifier of the arguments (arg1, arg2, arg3)
     * @param sink The identifier of the sink
     */
    @SuppressWarnings("unused")
    public static void checkSink(
            Object arg1, Object arg2, Object arg3, String identifier, String sink) {}

    /**
     * Stub function, call is added during instrumentation
     *
     * @param arg1 The first value (argument) to check
     * @param arg2 The second value (argument) to check
     * @param arg3 The third value (argument) to check
     * @param arg4 The fourth value (argument) to check
     * @param identifier The type identifier of the arguments (arg1, arg2, arg3, arg4)
     * @param sink The identifier of the sink
     */
    @SuppressWarnings("unused")
    public static void checkSink(
            Object arg1, Object arg2, Object arg3, Object arg4, String identifier, String sink) {}

    /**
     * Stub function, call is added during instrumentation
     *
     * @param arg1 The first value (argument) to check
     * @param arg2 The second value (argument) to check
     * @param arg3 The third value (argument) to check
     * @param arg4 The fourth value (argument) to check
     * @param arg5 The fifth value (argument) to check
     * @param identifier The type identifier of the arguments (arg1, arg2, arg3, arg4, arg5)
     * @param sink The identifier of the sink
     */
    @SuppressWarnings("unused")
    public static void checkSink(
            Object arg1,
            Object arg2,
            Object arg3,
            Object arg4,
            Object arg5,
            String identifier,
            String sink) {}

    /**
     * Stub function, call is added during instrumentation
     *
     * @param arg1 The first value (argument) to check
     * @param arg2 The second value (argument) to check
     * @param arg3 The third value (argument) to check
     * @param arg4 The fourth value (argument) to check
     * @param arg5 The fifth value (argument) to check
     * @param arg6 The sixth value (argument) to check
     * @param identifier The type identifier of the arguments (arg1, arg2, arg3, arg4, arg5, arg6)
     * @param sink The identifier of the sink
     */
    @SuppressWarnings("unused")
    public static void checkSink(
            Object arg1,
            Object arg2,
            Object arg3,
            Object arg4,
            Object arg5,
            Object arg6,
            String identifier,
            String sink) {}
}
