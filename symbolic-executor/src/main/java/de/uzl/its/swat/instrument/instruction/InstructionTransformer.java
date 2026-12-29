package de.uzl.its.swat.instrument.instruction;

import ch.qos.logback.classic.Logger;
import de.uzl.its.swat.common.ErrorHandler;
import de.uzl.its.swat.common.TrackingGuard;
import de.uzl.its.swat.common.PrintBox;
import de.uzl.its.swat.common.exceptions.SWATAssert;
import de.uzl.its.swat.common.Util;
import de.uzl.its.swat.common.logging.GlobalLogger;
import de.uzl.its.swat.config.Config;
import de.uzl.its.swat.instrument.GlobalStateForInstrumentation;
import de.uzl.its.swat.instrument.InternalTransformerType;
import de.uzl.its.swat.instrument.SafeClassWriter;
import de.uzl.its.swat.instrument.Transformer;
import java.io.*;
import java.lang.instrument.ClassFileTransformer;
import java.security.ProtectionDomain;
import java.util.Arrays;
import java.util.LinkedHashSet;
import java.util.Set;
import lombok.Getter;
import de.uzl.its.swat.metadata.ClassDepot;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassTooLargeException;
import org.objectweb.asm.ClassVisitor;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.MethodTooLargeException;
import org.objectweb.asm.util.CheckClassAdapter;

/**
 * An agent provides an implementation of this interface in order to transform class files. The
 * transformation occurs before the class is defined by the JVM.
 */
public class InstructionTransformer implements ClassFileTransformer {
    private static final Logger logger = GlobalLogger.getSymbolicExecutionLogger();


    private static final ThreadLocal<PrintBox> printBox = ThreadLocal.withInitial(() -> new PrintBox(60, "Transformer" + InstructionTransformer.class.getSimpleName()));

    public static PrintBox getPrintBox() {
        return printBox.get();
    }

    public InstructionTransformer() {
        Transformer.getPrintBox()
                .addMsg("Initializing Transformer: " + this.getClass().getSimpleName());
    }

    /**
     * The implementation of this method may transform the supplied class file and return a new
     * replacement class file. Addition: Adds the InstructionClassAdapter for modifying the
     * classFile
     *
     * @param loader the defining loader of the class to be transformed, may be null if the
     *     bootstrap loader
     * @param cname the name of the class in the internal form of fully qualified class and
     *     interface names as defined in The Java Virtual Machine Specification. For example,
     *     "java/util/List".
     * @param classBeingRedefined if this is triggered by a redefine or retransform, the class being
     *     redefined or retransformed; if this is a class load, null
     * @param d the protection domain of the class being defined or redefined
     * @param cbuf the input byte buffer in class file format - must not be modified
     * @return a well-formed class file buffer (the result of the transform), or null if no
     *     transform is performed.
     */
    @Override
    public byte[] transform(
            ClassLoader loader,
            String cname,
            Class<?> classBeingRedefined,
            ProtectionDomain d,
            byte[] cbuf) {
        try {

            if (classBeingRedefined != null || cname == null || !Util.shouldInstrument(cname)) return null;
            getPrintBox().addMsg("Class: " + cname);
            getPrintBox().setContentPresent(true);

            // A method that the instrumentation blows up beyond the JVM's 64 KB limit (it adds
            // about ten times the code) is left uninstrumented but for an entry probe, and the
            // class instrumented again (see UntrackedMethodAdapter). At most once per method.
            Set<String> untracked = new LinkedHashSet<>();
            while (true) {
                try {
                    byte[] out = instrument(cbuf, loader, cname, untracked);
                    Transformer.addInstrumentedClass(cname, InternalTransformerType.INSTRUCTION);
                    if (getPrintBox().isContentPresent()) logger.debug(getPrintBox().toString());
                    return out;
                } catch (MethodTooLargeException e) {
                    forget(cname);
                    String method = e.getMethodName() + e.getDescriptor();
                    if (!untracked.add(method)) {
                        // Too large even with only the probe
                        return untrackedClass(cname, "method " + method + " is too large even uninstrumented ("
                                + e.getCodeSize() + " bytes)");
                    }
                    logger.warn("[UNTRACKED] {}.{} is too large once instrumented ({} bytes): it runs"
                            + " uninstrumented, and every execution that enters it is a symbolic context loss",
                            cname, method, e.getCodeSize());
                    Transformer.addUntrackedMethod(cname, method);
                } catch (ClassTooLargeException e) {
                    forget(cname);
                    return untrackedClass(cname, "its constant pool is too large once instrumented ("
                            + e.getConstantPoolCount() + " entries)");
                }
            }

        } catch (Exception e) {
            // With exitOnError=false, handleException rethrows and the JVM loads the class as it
            // is: uninstrumented. Nothing would tell the trace, so tracking stops.
            TrackingGuard.stop("class " + cname + " could not be instrumented: " + e);
            new ErrorHandler()
                    .handleException("[INSTRUCTION TRANSFORMER] Error while instrumenting", e);
            System.err.println("HALT!");
            Runtime.getRuntime().halt(3742);
        }
        return null;
    }

    /** Instruments the class, leaving the methods in {@code untracked} uninstrumented. */
    private byte[] instrument(byte[] cbuf, ClassLoader loader, String cname, Set<String> untracked) throws Exception {
        ClassReader cr = new ClassReader(cbuf);
        ClassWriter cw =
                new SafeClassWriter(
                        cr, loader, ClassWriter.COMPUTE_FRAMES);
        ClassVisitor cv = new InstructionClassAdapter(Util.withCheckClassAdapter(cw, cname), cname, untracked);
        try {
            cr.accept(cv, ClassReader.SKIP_FRAMES);
        } catch (Exception e) {
            failed(cw, cname, e);
        }
        // Throws MethodTooLargeException / ClassTooLargeException
        byte[] out = cw.toByteArray();
        try {
            if (Config.instance().isUseCheckClassAdapter() && Util.useCheckClassAdapterForClass(cname)) {
                StringWriter stringWriter = new StringWriter();
                PrintWriter printWriter = new PrintWriter(stringWriter);
                CheckClassAdapter.verify(new ClassReader(out), false, printWriter);
                SWATAssert.enforce(stringWriter.toString().isEmpty(), "Instrumentation error: {}", stringWriter);
            }
        } catch (Exception e) {
            failed(cw, cname, e);
        }
        return out;
    }

    private void failed(ClassWriter cw, String cname, Exception e) throws Exception {
        try {
            saveClass(cw.toByteArray(), cname);
        } catch (Exception | Error ignored) {
            // e.g. the partial class is too large: nothing to save
        }
        logger.info("Error: " + e.getMessage());
        for (StackTraceElement ste : Arrays.stream(e.getStackTrace()).toList()) {
            logger.info("Error: " + ste.toString());
        }
        new ErrorHandler()
                .handleException("[INSTRUCTION TRANSFORMER] Error while instrumenting", e);
        throw e; // handleException halts or rethrows; not reached
    }

    /** Forgets the ids and keys the failed attempt registered for the class (same cid next time). */
    private static void forget(String cname) {
        long cid = ClassDepot.getInstrumentationInstance().getClassIndex(cname);
        GlobalStateForInstrumentation.instance.forgetClass(cid, cname);
    }

    /**
     * No probe fits: the class runs without instrumentation. Its code could change what the
     * target does without the trace knowing, so symbolic tracking stops for the rest of the
     * execution (every trace is then context loss, see TrackingGuard). Not a halt: the target
     * still runs, and a violation it reaches is still concrete.
     */
    private static byte[] untrackedClass(String cname, String why) {
        String reason = "class " + cname + " runs uninstrumented: " + why;
        logger.error("[UNTRACKED] {}; symbolic tracking stops", reason);
        TrackingGuard.stop(reason);
        Transformer.addUntrackedMethod(cname, "*");
        return null;
    }

    public void saveClass(byte[] transformedClass, String cname) throws Exception {
        String fullPath =
                Config.instance().getLoggingDirectory()
                        + "/"
                        + "instrumented"
                        + "/"
                        + cname.replace('.', '/')
                        + ".class";

        try {
            File file = new File(fullPath);
            File parent = new File(file.getParent());
            if (!parent.exists()) {
                parent.mkdirs();
            }

            try (FileOutputStream out = new FileOutputStream(file)) {
                out.write(transformedClass);
            }
        } catch (Exception e) {
            new ErrorHandler().handleException(e);
        }
    }
}
