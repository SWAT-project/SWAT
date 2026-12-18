package de.uzl.its.swat.instrument.rewrite;

import de.uzl.its.cfg.sinks.SinkList;
import de.uzl.its.swat.common.ErrorHandler;
import de.uzl.its.swat.common.Util;
import de.uzl.its.swat.config.Config;
import de.uzl.its.swat.instrument.SafeClassWriter;
import java.io.IOException;
import java.lang.instrument.ClassFileTransformer;
import java.nio.charset.StandardCharsets;
import java.security.ProtectionDomain;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.Handle;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.Type;
import org.objectweb.asm.tree.AbstractInsnNode;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.InsnList;
import org.objectweb.asm.tree.InsnNode;
import org.objectweb.asm.tree.InvokeDynamicInsnNode;
import org.objectweb.asm.tree.LabelNode;
import org.objectweb.asm.tree.LdcInsnNode;
import org.objectweb.asm.tree.LineNumberNode;
import org.objectweb.asm.tree.MethodInsnNode;
import org.objectweb.asm.tree.MethodNode;
import org.objectweb.asm.tree.TypeInsnNode;
import org.objectweb.asm.tree.VarInsnNode;

/**
 * The sink rewrite (one of SWAT's rewrites, see {@link Rewrites}; only with {@code sinks}
 * configured): before each call to a listed sink (cfg-extraction's SinkList, matched by the owner,
 * name and descriptor the instruction names) it calls the oracle {@code
 * de.uzl.its.sinkcheck.SinkChecks} on each checked argument, which throws an AssertionError
 * ("SWAT sink violation") when the argument is an attack. The arguments are stored into fresh
 * locals (above the method's own) and reloaded, and the sink call stays. The canary and the
 * sink's id ({@code owner.name(desc) in Class.method line n}) are constants of the call.
 *
 * <p>A lambda or method reference whose implementation is a listed sink ({@code File::new},
 * {@code base::resolve}) has no call instruction in the class: the sink runs wherever the lambda
 * is called, library code included. Its implementation handle is redirected to a bridge, a
 * private static synthetic method {@code swat$sink$<n>} of the class that checks and then calls
 * the sink (the receiver of an instance method is its first parameter).
 *
 * <p>Deterministic (prepared classes equal load-time output): ids and bridge numbers depend only
 * on the class. The calls are a new call kind on the sink's line, so the branch keys of the
 * method's other branches and calls keep their ordinals.
 */
public class SinkTransformer implements ClassFileTransformer {

    /** The prefix of the bridge methods. */
    public static final String BRIDGE_PREFIX = "swat$sink$";

    private static SinkList configured;
    private static String configuredSpec;

    private final SinkList sinks;
    private final List<String> owners;

    public SinkTransformer(SinkList sinks) {
        this.sinks = sinks;
        Set<String> o = new LinkedHashSet<>();
        sinks.sinks().forEach(s -> o.add(s.owner()));
        this.owners = new ArrayList<>(o);
    }

    /**
     * The configured sink list ({@code sinks}: a file or {@code default}), or null if none. A list
     * that cannot be read is an error: a run that was asked for sink checks must not go without.
     */
    public static synchronized SinkList configured() {
        String spec = Config.instance().getSinks();
        if (spec == null || spec.isBlank()) {
            return null;
        }
        if (configured == null || !spec.equals(configuredSpec)) {
            try {
                configured = SinkList.load(spec);
                configuredSpec = spec;
            } catch (IOException | IllegalArgumentException e) {
                throw new IllegalStateException("Cannot read the sink list '" + spec + "': " + e.getMessage(), e);
            }
        }
        return configured;
    }

    @Override
    public byte[] transform(ClassLoader loader, String cname, Class<?> classBeingRedefined, ProtectionDomain d,
                            byte[] cbuf) {
        if (classBeingRedefined != null || cname == null || cname.equals(SinkList.ORACLE_CLASS)
                || !Util.shouldInstrument(cname) || !mentionsSinkOwner(cbuf)) {
            return null;
        }
        try {
            ClassReader cr = new ClassReader(cbuf);
            ClassNode cn = new ClassNode();
            cr.accept(cn, ClassReader.SKIP_FRAMES);
            if (!rewrite(cn)) {
                return null;
            }
            ClassWriter cw = new SafeClassWriter(cr, loader, ClassWriter.COMPUTE_FRAMES);
            cn.accept(cw);
            return cw.toByteArray();
        } catch (RuntimeException e) {
            new ErrorHandler().handleException("[SINKS] Error while rewriting class: " + cname, e);
            return null;
        }
    }

    private boolean mentionsSinkOwner(byte[] cbuf) {
        String text = new String(cbuf, StandardCharsets.ISO_8859_1);
        for (String owner : owners) {
            if (text.contains(owner)) {
                return true;
            }
        }
        return false;
    }

    /** Inserts the checks into {@code cn}; whether anything changed. */
    boolean rewrite(ClassNode cn) {
        boolean changed = false;
        List<MethodNode> bridges = new ArrayList<>();
        boolean isInterface = (cn.access & Opcodes.ACC_INTERFACE) != 0;
        for (MethodNode mn : cn.methods) {
            int line = -1;
            for (AbstractInsnNode insn : mn.instructions.toArray()) {
                if (insn instanceof LineNumberNode ln) {
                    line = ln.line;
                } else if (insn instanceof MethodInsnNode call) {
                    List<SinkList.Check> checks = sinks.checks(call.owner, call.name, call.desc);
                    if (!checks.isEmpty()) {
                        insertChecks(mn, call, checks, id(call.owner, call.name, call.desc, cn, mn, line));
                        changed = true;
                    }
                } else if (insn instanceof InvokeDynamicInsnNode indy && isLambdaMetafactory(indy.bsm)
                        && indy.bsmArgs.length > 1 && indy.bsmArgs[1] instanceof Handle impl) {
                    List<SinkList.Check> checks = sinks.checks(impl.getOwner(), impl.getName(), impl.getDesc());
                    if (checks.isEmpty()) {
                        continue;
                    }
                    MethodNode bridge = bridge(impl, checks, BRIDGE_PREFIX + bridges.size(),
                            id(impl.getOwner(), impl.getName(), impl.getDesc(), cn, mn, line) + " (method reference)", line);
                    if (bridge != null) {
                        bridges.add(bridge);
                        indy.bsmArgs[1] = new Handle(Opcodes.H_INVOKESTATIC, cn.name, bridge.name, bridge.desc, isInterface);
                        changed = true;
                    }
                }
            }
        }
        cn.methods.addAll(bridges);
        return changed;
    }

    private static boolean isLambdaMetafactory(Handle bsm) {
        return bsm.getOwner().equals("java/lang/invoke/LambdaMetafactory");
    }

    private static String id(String owner, String name, String desc, ClassNode cn, MethodNode mn, int line) {
        return owner + "." + name + desc + " in " + cn.name.replace('/', '.') + "." + mn.name + " line " + line;
    }

    /** The oracle calls for {@code checks}, each on the value in local {@code slots[index]}. */
    private InsnList oracleCalls(List<SinkList.Check> checks, int[] slots, String id) {
        InsnList calls = new InsnList();
        for (SinkList.Check check : checks) {
            calls.add(new VarInsnNode(Opcodes.ALOAD, slots[check.index()]));
            calls.add(new LdcInsnNode(sinks.canary()));
            calls.add(new LdcInsnNode(id));
            calls.add(new MethodInsnNode(Opcodes.INVOKESTATIC, SinkList.ORACLE_CLASS, check.method(), check.desc(), false));
        }
        return calls;
    }

    /** Stores the call's arguments into fresh locals, checks them and reloads them before the call. */
    private void insertChecks(MethodNode mn, MethodInsnNode call, List<SinkList.Check> checks, String id) {
        Type[] args = Type.getArgumentTypes(call.desc);
        int[] slots = new int[args.length];
        int next = mn.maxLocals;
        for (int i = 0; i < args.length; i++) {
            slots[i] = next;
            next += args[i].getSize();
        }
        mn.maxLocals = next;
        InsnList code = new InsnList();
        for (int i = args.length - 1; i >= 0; i--) {
            code.add(new VarInsnNode(args[i].getOpcode(Opcodes.ISTORE), slots[i]));
        }
        code.add(oracleCalls(checks, slots, id));
        for (int i = 0; i < args.length; i++) {
            code.add(new VarInsnNode(args[i].getOpcode(Opcodes.ILOAD), slots[i]));
        }
        mn.instructions.insertBefore(call, code);
    }

    /**
     * A static method that checks the arguments and runs {@code impl}: the lambda's new
     * implementation. Null for a handle kind it does not cover ({@code invokespecial} of a private
     * or super method, field handles), which the rewrite then leaves alone.
     */
    private MethodNode bridge(Handle impl, List<SinkList.Check> checks, String name, String id, int line) {
        Type[] params = Type.getArgumentTypes(impl.getDesc());
        Type ret = Type.getReturnType(impl.getDesc());
        Type owner = Type.getObjectType(impl.getOwner());
        boolean receiver;
        String desc;
        switch (impl.getTag()) {
            case Opcodes.H_INVOKESTATIC:
                receiver = false;
                desc = impl.getDesc();
                break;
            case Opcodes.H_NEWINVOKESPECIAL:
                receiver = false;
                desc = Type.getMethodDescriptor(owner, params);
                break;
            case Opcodes.H_INVOKEVIRTUAL:
            case Opcodes.H_INVOKEINTERFACE:
                receiver = true;
                Type[] all = new Type[params.length + 1];
                all[0] = owner;
                System.arraycopy(params, 0, all, 1, params.length);
                desc = Type.getMethodDescriptor(ret, all);
                break;
            default:
                return null;
        }
        MethodNode b = new MethodNode(Opcodes.ASM9, Opcodes.ACC_PRIVATE | Opcodes.ACC_STATIC | Opcodes.ACC_SYNTHETIC,
                name, desc, null, null);
        int[] slots = new int[params.length];
        int next = receiver ? 1 : 0;
        for (int i = 0; i < params.length; i++) {
            slots[i] = next;
            next += params[i].getSize();
        }
        InsnList code = b.instructions;
        if (line > 0) {
            LabelNode start = new LabelNode();
            code.add(start);
            code.add(new LineNumberNode(line, start));
        }
        code.add(oracleCalls(checks, slots, id));
        if (impl.getTag() == Opcodes.H_NEWINVOKESPECIAL) {
            code.add(new TypeInsnNode(Opcodes.NEW, impl.getOwner()));
            code.add(new InsnNode(Opcodes.DUP));
        }
        if (receiver) {
            code.add(new VarInsnNode(Opcodes.ALOAD, 0));
        }
        for (int i = 0; i < params.length; i++) {
            code.add(new VarInsnNode(params[i].getOpcode(Opcodes.ILOAD), slots[i]));
        }
        int opcode = switch (impl.getTag()) {
            case Opcodes.H_INVOKESTATIC -> Opcodes.INVOKESTATIC;
            case Opcodes.H_NEWINVOKESPECIAL -> Opcodes.INVOKESPECIAL;
            case Opcodes.H_INVOKEINTERFACE -> Opcodes.INVOKEINTERFACE;
            default -> Opcodes.INVOKEVIRTUAL;
        };
        code.add(new MethodInsnNode(opcode, impl.getOwner(), impl.getName(), impl.getDesc(), impl.isInterface()));
        Type result = impl.getTag() == Opcodes.H_NEWINVOKESPECIAL ? owner : ret;
        code.add(new InsnNode(result.getOpcode(Opcodes.IRETURN)));
        b.maxLocals = next;
        return b;
    }
}
