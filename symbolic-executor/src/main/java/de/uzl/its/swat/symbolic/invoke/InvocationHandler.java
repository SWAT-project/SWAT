package de.uzl.its.swat.symbolic.invoke;

import de.uzl.its.swat.symbolic.value.reference.array.ObjectArrayValue;
import ch.qos.logback.classic.Logger;
import de.uzl.its.swat.common.exceptions.NoThreadContextException;
import de.uzl.its.swat.common.exceptions.NotImplementedException;
import de.uzl.its.swat.common.exceptions.ValueConversionException;
import de.uzl.its.swat.common.logging.GlobalLogger;
import de.uzl.its.swat.common.logging.records.InvocationEntry;
import de.uzl.its.swat.symbolic.invoke.java.util.CollectionInvocation;
import de.uzl.its.swat.symbolic.trace.SymbolicTraceHandler;
import de.uzl.its.swat.symbolic.value.PlaceHolder;
import de.uzl.its.swat.symbolic.value.Value;
import de.uzl.its.swat.symbolic.value.VoidValue;
import de.uzl.its.swat.symbolic.value.reference.ObjectValue;
import de.uzl.its.swat.thread.ThreadHandler;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.stream.Collectors;

import org.objectweb.asm.Type;

public class InvocationHandler {
    private static final Logger logger = GlobalLogger.getSymbolicExecutionLogger();

    private static final ArrayList<String> IGNORED_INVOCATIONS =
            new ArrayList<>(
                    Arrays.asList(
                            "java/io/PrintStream/println",
                            "de/uzl/its/swat/instrument/Intrinsics",
                            "de/uzl/its/swat/common/UtilInstrumented",
                            "de/uzl/its/swat/common/RefIdentity",
                            "de/uzl/its/swat/witness/Witness",
                            "de/uzl/its/swat/instrument/svcomp/Verifier",
                            "java/io/PrintStream",
                            "java/lang/Class",
                            "java/io/BufferedReader",
                            "java/io/InputStream",
                            "java/util/Scanner"));

    /**
     * Library classes whose methods only read the objects they are given: passing them a hash
     * container does not end the exact record of its entries (see CollectionInvocation).
     */
    private static final java.util.Set<String> READS_ITS_ARGUMENTS = java.util.Set.of(
            "java/util/Objects", "java/lang/String", "java/lang/StringBuilder", "java/lang/StringBuffer",
            "java/io/PrintStream", "java/lang/System");

    // The concatenation keeps the ShadowJar relocation from rewriting the owner
    private static final String OBJECT_FACTORY = "org/".concat("sosy_lab/sv_benchmarks/ObjectFactory");

    /**
     * Whether this is the factory call that SV-COMP's {@code Verifier.nondetObject} is rewritten to.
     * If it reaches the uninstrumented path, the factory implementation is not instrumented: its
     * nondeterministic choices are concrete, so the objects it could have returned are not
     * explored, which is a context loss even though no argument is symbolic.
     */
    public static boolean isUninstrumentedObjectFactory(String owner, String name) {
        return owner.equals(OBJECT_FACTORY) && name.equals("createObject");
    }

    /**
     * Whether {@code v} is an object array holding a symbolic value, e.g. the boxed arguments of
     * {@code Method.invoke} or of any other varargs method. The array's own formula does not show
     * that: its elements are stored as fields.
     */
    private static boolean hasSymbolicElement(Value<?, ?> v) throws NotImplementedException {
        if (!(v instanceof ObjectArrayValue) || ((ObjectArrayValue) v).getFields() == null) {
            return false;
        }
        for (Value<?, ?> element : ((ObjectArrayValue) v).getFields()) {
            if (element != null && element.isSymbolic()) {
                return true;
            }
        }
        return false;
    }

    /**
     * An ignored call drops its arguments without a trace: the loop summaries whose merged values
     * reach them are undone for this execution (see Merger, "Merged values that escape"). Output
     * ({@code PrintStream}) and the witness only record values; reference comparisons
     * ({@code UtilInstrumented}, {@code RefIdentity}) only look at identities.
     */
    private static void concretizes(String owner, java.util.List<Value<?, ?>> arguments, Value<?, ?> instance) {
        if (owner.equals("java/io/PrintStream") || owner.equals("de/uzl/its/swat/witness/Witness")) {
            return;
        }
        de.uzl.its.swat.symbolic.summary.Merger merger;
        try {
            merger = ThreadHandler.getSymbolicVisitor(Thread.currentThread().getId()).getMerger();
        } catch (NoThreadContextException e) {
            return;
        }
        if (merger == null || !merger.hasSummaries()) {
            return;
        }
        java.util.List<Value<?, ?>> values = new ArrayList<>(arguments);
        if (instance != null) {
            values.add(instance);
        }
        boolean identities = owner.equals("de/uzl/its/swat/common/UtilInstrumented")
                || owner.equals("de/uzl/its/swat/common/RefIdentity");
        merger.concretized(values, !identities);
    }

    public static Value<?, ?> invoke(
            SymbolicTraceHandler symbolicTraceHandler,
            String desc,
            String owner,
            String name,
            long invokeId,
            ArrayList<Value<?, ?>> arguments,
            boolean isInstance,
            ObjectValue<?, ?> instance) throws NoThreadContextException, ValueConversionException, NotImplementedException {

        Value<?, ?> retValue;
        Type[] types = Type.getArgumentTypes(desc);
        logger.trace("Invoking method {} in class {} with arguments {}", name, owner, arguments);

        // JDK containers: modelled calls only move references, see CollectionInvocation
        Value<?, ?> containerResult = CollectionInvocation.invoke(
                owner, name, desc, arguments.toArray(new Value[0]), isInstance, instance, invokeId);
        if (containerResult != null) {
            return containerResult;
        }
        boolean ignored = IGNORED_INVOCATIONS.contains(owner + "/" + name)
                || IGNORED_INVOCATIONS.contains(owner);
        if (ignored) {
            concretizes(owner, arguments, isInstance ? instance : null);
        }

        // A call the container models do not cover may change the containers it is given (not
        // SWAT's own helpers, e.g. the reference comparison RefIdentity.same, nor the ignored sinks)
        if (!ignored && !owner.startsWith("de/uzl/its/swat/") && !READS_ITS_ARGUMENTS.contains(owner)) {
            for (Value<?, ?> argument : arguments) {
                CollectionInvocation.escaped(argument, owner, name, desc, invokeId);
            }
        }

        // We do that first to include the pointer in instance invocation cases. Ignored
        // invocations are never recorded, so their arguments need no (possibly deep) scan.
        boolean containsSymbolicArgument = !ignored && arguments.stream().anyMatch(v -> {
            try {
                return v.isSymbolic() || hasSymbolicElement(v);
            } catch (NotImplementedException e) {
                // either handle, or wrap in an unchecked exception:
                throw new RuntimeException(e);
            }
        });

        if (isInstance) {
            containsSymbolicArgument = containsSymbolicArgument || (!ignored && instance.isSymbolic());
            retValue = instance.invokeMethod(name, types, arguments.toArray(new Value[0]));
            if (instance.valueUnknown && name.equals("<init>") && !(retValue instanceof PlaceHolder)) {
                instance.valueUnknown = false; // the constructor's model has set the shadow value
            }
        } else {
            retValue =
                    StaticInvocation.invokeMethod(
                            owner,
                            name,
                            types,
                            arguments.toArray(new Value[0]),
                            symbolicTraceHandler);
        }

        // When the method is not implemented and its not on the ignore list, we record it
        if (retValue instanceof PlaceHolder && !ignored) {

            if(isInstance) arguments.add(0, instance);

            if(containsSymbolicArgument) {
                logger.warn(
                        "Missing invocation of symbolic method {} in class {} with arguments {}",
                        name,
                        owner,
                        desc
                );
            } else {
                logger.trace(
                        "Missing invocation of method {} in class {} with arguments {}",
                        name,
                        owner,
                        desc
                );
            }


            long threadId = Thread.currentThread().getId();
            InvocationEntry entry = new InvocationEntry(
                    owner,
                    name,
                    desc,
                    isInstance,
                    invokeId,
                    containsSymbolicArgument);
            ThreadHandler.recordMissingInvocation(threadId, entry);

            if(
                    ((retValue.equals(PlaceHolder.instance) // To detect a missing implementation
                    || retValue instanceof VoidValue vv && !vv.isSymbolic())  // To detect a missing implementation that returns nothing
                            && containsSymbolicArgument)
                    || isUninstrumentedObjectFactory(owner, name)) {
                // Too strict? What about void methods that always have return value PlaceHolder.instance?
                logger.warn("Invocation of method {} in class {} with arguments {} cases context loss",
                        name,
                        owner,
                        desc);
                symbolicTraceHandler.recordSymbolicContextLoss();
                // Record the culprit so the explorer can compute the context-loss subset of the
                // missing invocations without scraping logs.
                ThreadHandler.recordContextLossInvocation(threadId, entry);
            }

        }
        return retValue;
    }

}
