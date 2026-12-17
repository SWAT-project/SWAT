package de.uzl.its.swat.instrument;

import ch.qos.logback.classic.Logger;
import de.uzl.its.swat.common.PrintBox;
import de.uzl.its.swat.common.Util;
import de.uzl.its.swat.common.logging.GlobalLogger;
import de.uzl.its.swat.config.Config;
import de.uzl.its.swat.instrument.springendpoint.SpringEndpointTransformer;

import java.lang.reflect.Method;
import java.lang.reflect.InvocationTargetException;
import java.util.ArrayList;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import lombok.Getter;
import lombok.Setter;
import org.objectweb.asm.Label;
import org.objectweb.asm.MethodVisitor;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.Type;
import org.objectweb.asm.tree.InsnList;

@Setter
@Getter
public abstract class AbstractMethodAdapter extends MethodVisitor {

    private static final Logger logger = GlobalLogger.getSymbolicExecutionLogger();

    private static final String METHOD_DESC_REGEX = "\\((.*?)\\)";
    private static final char ARRAY = '[';
    private static final char OBJECT = 'L';
    private static final char METHOD = '(';
    private final String desc;
    private final String name;
    private final Config config = Config.instance();

    protected static final Map<DataType, String> dataTypeString;
    static {
        dataTypeString =
                Map.ofEntries(
                        Map.entry(DataType.BOOLEAN_TYPE, "Z"),
                        Map.entry(DataType.BYTE_TYPE, "B"),
                        Map.entry(DataType.CHAR_TYPE, "C"),
                        Map.entry(DataType.DOUBLE_TYPE, "D"),
                        Map.entry(DataType.FLOAT_TYPE, "F"),
                        Map.entry(DataType.INTEGER_TYPE, "I"),
                        Map.entry(DataType.LONG_TYPE, "J"),
                        Map.entry(DataType.SHORT_TYPE, "S"),
                        Map.entry(DataType.VOID_TYPE, "V"),
                        Map.entry(DataType.STRING_TYPE, "Ljava/lang/String;"),
                        Map.entry(DataType.OBJECT_TYPE, "Ljava/lang/Object;"));
    }

    /**
     * Constructor that calls the super from the default MethodVisitor
     *
     * @param mv Parent MethodVisitor
     * @param name The method name
     * @param desc A string description of the parameters of the method
     */
    public AbstractMethodAdapter(MethodVisitor mv, String name, String desc) {
        super(Opcodes.ASM9, mv);
        this.desc = desc;
        this.name = name;
    }

    protected boolean shouldInstrument(String cname, String name) {
        switch (config.getInstrumentationTransformer()) {
            case NONE, WEB_SERVLET -> {
                return false;
            }
            case SV_COMP -> {
                return name.equals("main");
            }
            case ANNOTATION -> {
                String pattern =
                        config.getInstrumentationAnnotationSymbolicMethodName() == null ?
                                "main" :
                                config.getInstrumentationAnnotationSymbolicMethodName();
                return Pattern.matches(pattern, name);
            }
            case PARAMETER -> {
                return Util.isSymbolicMethod(cname, name);
            }
            case SPRING_ENDPOINT -> {
                return SpringEndpointTransformer.getInstrumentedEndpoints()
                        .contains(cname + ":" + name);
            }
        }
        return false;
    }

    /**
     * Given the string description of parameters of type (arg1arg2..argn)ret1 this method extracts
     * the parameters
     *
     * @param desc The method description in standard format
     * @return An ArrayList of parametes ([arg1, arg2, .., argn])
     */
    protected ArrayList<String> splitParameters(String desc) {
        ArrayList<String> params = new ArrayList<>();
        Matcher matcher = Pattern.compile(METHOD_DESC_REGEX).matcher(desc);
        if (matcher.find()) {
            desc = matcher.group(1);
            int i = 0;
            while (i < desc.length()) {
                StringBuilder param = new StringBuilder();
                i = parseParam(desc, i, param);
                params.add(param.toString());
            }
        }
        return params;
    }

    /**
     * Parses a single parameter from the description
     *
     * @param desc The description of the method in standard format
     * @param start The start index of the parameter that should be extracted
     * @param param A stringbuilder, to which the paramter will be written
     * @return The offset where the next parameter begins
     */
    private int parseParam(String desc, int start, StringBuilder param) {
        int i = start;
        while (desc.charAt(i) == ARRAY) {
            param.append(ARRAY);
            i++;
        }
        if (desc.charAt(i) == OBJECT) {
            int end = desc.indexOf(";", i);
            param.append(desc, i, end + 1);
            return end + 1;
        } else if (desc.charAt(i) == METHOD) {
            int end = desc.indexOf(")", i);
            param.append(desc, i, end + 1);
            return end + 1;
        } else {
            param.append(desc.charAt(i));
            return i + 1;
        }
    }

    /**
     * Handles the instrumentation of method parameters and prevents interning.
     * This method needs te be called first (at the beginning of visitCode) to prevent interned values
     *
     *
     * @param access The access flags of the method
     * @param printBox A PrintBox to log messages
     * @param addAssignment Whether to add an assignment to a fresh variable
     */
    public void handleMethodParameters(int access, PrintBox printBox, boolean addAssignment) {
        // The prologue lifts only in the outermost window. A window entered from within a running
        // one (recursion, or an overload the pattern also matches) is a plain call: its parameters
        // keep the caller's values, symbolic or concrete. Lifting them again would rename a value
        // the caller still uses (MAKE_SYMBOLIC replaces its formula in place), inject a solution
        // meant for the outer window, and record FreshCopy of a symbolic String as context loss.
        // The prologue is not in the original bytecode (nor the graph): its branches, this check
        // included, are reported like a SWAT helper's. Emitted before the first line number, it
        // is keyed on line -1 and shifts no ordinal of the method's own branches.
        String intrinsics = Type.getInternalName(Intrinsics.class);
        Label lifted = new Label();
        visitMethodInsn(Opcodes.INVOKESTATIC, intrinsics, "enterInlinedSwatCode", "()V", false);
        visitMethodInsn(Opcodes.INVOKESTATIC, intrinsics, "isNestedEndpoint", "()Z", false);
        visitJumpInsn(Opcodes.IFNE, lifted);
        liftParameters(access, printBox, addAssignment);
        visitLabel(lifted);
        visitMethodInsn(Opcodes.INVOKESTATIC, intrinsics, "leaveInlinedSwatCode", "()V", false);
    }

    private void liftParameters(int access, PrintBox printBox, boolean addAssignment) {
        instrumentEntryPointParameters(access, desc);

        boolean isStatic = (access & Opcodes.ACC_STATIC) != 0;
        int paramIdx = isStatic ? 0 : 1;

        ArrayList<String> parameters = splitParameters(desc);
        int position = 0;
        for (String param : parameters) {
            position++;
            DataType type = DataType.getDataType(param);
            InsnList paramInstrumentation = new InsnList();
            boolean isSymbolic = false;
            // A parameter SWAT cannot lift: it keeps its concrete value (TraceDTO unliftedParameters)
            boolean unlifted = false;
            String uids = null;
            switch (type) {
                case INTEGER_TYPE:
                    paramInstrumentation.add(Utils.liftLocalVariable(paramIdx, Opcodes.ILOAD, Opcodes.ISTORE, Type.INT_TYPE, addAssignment));
                    paramIdx++;
                    isSymbolic = true;
                    break;
                case BOOLEAN_TYPE:
                    paramInstrumentation.add(Utils.liftLocalVariable(paramIdx, Opcodes.ILOAD, Opcodes.ISTORE, Type.BOOLEAN_TYPE, addAssignment));
                    paramIdx++;
                    isSymbolic = true;
                    break;
                case BYTE_TYPE:
                    paramInstrumentation.add(Utils.liftLocalVariable(paramIdx, Opcodes.ILOAD, Opcodes.ISTORE, Type.BYTE_TYPE, addAssignment));
                    paramIdx++;
                    isSymbolic = true;
                    break;
                case CHAR_TYPE:
                    paramInstrumentation.add(Utils.liftLocalVariable(paramIdx, Opcodes.ILOAD, Opcodes.ISTORE, Type.CHAR_TYPE, addAssignment));
                    paramIdx++;
                    isSymbolic = true;
                    break;
                case SHORT_TYPE:
                    paramInstrumentation.add(Utils.liftLocalVariable(paramIdx, Opcodes.ILOAD, Opcodes.ISTORE, Type.SHORT_TYPE, addAssignment));
                    paramIdx++;
                    isSymbolic = true;
                    break;
                case LONG_TYPE:
                    paramInstrumentation.add(Utils.liftLocalVariable(paramIdx, Opcodes.LLOAD, Opcodes.LSTORE, Type.LONG_TYPE, addAssignment));
                    paramIdx += 2;
                    isSymbolic = true;
                    break;
                case FLOAT_TYPE:
                    paramInstrumentation.add(Utils.liftLocalVariable(paramIdx, Opcodes.FLOAD, Opcodes.FSTORE, Type.FLOAT_TYPE, addAssignment));
                    paramIdx++;
                    isSymbolic = true;
                    break;
                case DOUBLE_TYPE:
                    paramInstrumentation.add(Utils.liftLocalVariable(paramIdx, Opcodes.DLOAD, Opcodes.DSTORE, Type.DOUBLE_TYPE, addAssignment));
                    paramIdx += 2;
                    isSymbolic = true;
                    break;
                case STRING_TYPE:
                    paramInstrumentation.add(Utils.liftLocalVariable(paramIdx, Opcodes.ALOAD, Opcodes.ASTORE, Type.getType(DataType.STRING_TYPE.getIdentifier()), addAssignment)); //
                    paramIdx++;
                    isSymbolic = true;
                    break;
                case OBJECT_TYPE:
                    Type t = switch (param) { // Todo: Use Type.getObjectType () also in AnnotationMethodNode -> Type.getObjectType(param.substring(1, param.length() - 1));
                        case "Ljava/lang/Integer;" -> Type.getType(Integer.class);
                        case "Ljava/lang/Boolean;" -> Type.getType(Boolean.class);
                        case "Ljava/lang/Byte;" -> Type.getType(Byte.class);
                        case "Ljava/lang/Character;" -> Type.getType(Character.class);
                        case "Ljava/lang/Short;" -> Type.getType(Short.class);
                        case "Ljava/lang/Long;" -> Type.getType(Long.class);
                        case "Ljava/lang/Float;" -> Type.getType(Float.class);
                        case "Ljava/lang/Double;" -> Type.getType(Double.class);
                        default -> null;
                    };
                    if (t != null) {
                        // Todo: How to handle assignment of objects?
                        paramInstrumentation.add(Utils.liftLocalVariable(paramIdx, Opcodes.ALOAD, Opcodes.ASTORE, t, false));
                        isSymbolic = true;
                    } else {
                        unlifted = !handleObjectType(param, paramIdx); //Todo also provide InsnList?
                    }
                    paramIdx++;
                    break;
                case LIST_TYPE:
                case ARRAYLIST_TYPE:
                case LINKEDLIST_TYPE:
                    handleListType(param, paramIdx, addAssignment);
                    paramIdx++;
                    isSymbolic = true;
                    break;
                case ARRAY_TYPE:
                    // Intrinsics lifts the 1-D primitive arrays (their shadows are XArrayValues with
                    // a symbolic length); a String[] is lifted element by element, its length stays
                    // concrete. Any other array (T[], boxed, multi-dimensional) stays concrete:
                    // Intrinsics has no overload for it (a NoSuchMethodError before), and its shadow
                    // would be a plain ObjectValue, which a trace cannot encode as an input.
                    if (PRIMITIVE_ARRAYS.contains(param)) {
                        paramInstrumentation.add(Utils.liftLocalVariable(paramIdx, Opcodes.ALOAD, Opcodes.ASTORE, Type.getType(param), addAssignment)); //
                        isSymbolic = true;
                    } else if (param.equals("[Ljava/lang/String;")) {
                        paramInstrumentation.add(Utils.liftStringArrayElements(paramIdx, addAssignment,
                                unliftedLabel(position, param)));
                        long next = Intrinsics.peekCurrentUid();
                        uids = "uids " + (next - Intrinsics.MAX_LIFTED_STRING_ELEMENTS) + "-" + (next - 1)
                                + " (elements)";
                        isSymbolic = true;
                    } else {
                        logger.warn("Parameter #{} ({}) is an array SWAT cannot lift: it stays concrete", position, param);
                        unlifted = true;
                    }
                    paramIdx++;
                    break;

                default:
                    logger.warn("Unknown DataType in Parameter #{} -> {}", paramIdx, param);
                    unlifted = true;
                    paramIdx++;
            }
            if (isSymbolic){
                printBox.addMsg("    => Parameter #" + paramIdx + " -> symbolic "
                        + (uids != null ? uids : "uid " + (Intrinsics.peekCurrentUid() - 1)) + ": " + type + " (" + param + ")");

            } else {
                printBox.addMsg("    => Parameter #" + paramIdx + ": " + type + " (" + param + ")"
                        + (unlifted ? " not symbolic" : ""));
            }
            if (unlifted) {
                paramInstrumentation.add(Utils.recordUnliftedParameter(unliftedLabel(position, param)));
            }
            printBox.setContentPresent(true);
            if (paramInstrumentation.size() > 0) {
                paramInstrumentation.accept(this);
            }
        }
    }

    /** How TraceDTO.unliftedParameters names a parameter: its position (from 1) and descriptor. */
    private static String unliftedLabel(int position, String param) {
        return "#" + position + " " + param;
    }

    /** The arrays Intrinsics.injectAssignment and liftValue have overloads for, as descriptors. */
    private static final java.util.Set<String> PRIMITIVE_ARRAYS =
            java.util.Set.of("[I", "[J", "[Z", "[B", "[C", "[S", "[F", "[D");

    /** @return whether the object is lifted (field by field), false if it stays concrete */
    private boolean handleObjectType(String param, int paramIdx) {
        String paramCname = param.substring(1, param.length() - 1);
        if (Util.shouldInstrument(paramCname)) {
            Transformer.retransform(paramCname, true);
            visitVarInsn(Opcodes.ALOAD, paramIdx);
            // visitMethodInsn(
            //         Opcodes.INVOKEVIRTUAL,
            //         paramCname,
            //         config.getInstrumentationPrefix(),
            //         "()V",
            //         false);
            String paramCnameDot = paramCname.replace("/", ".");
            visitLdcInsn(paramCnameDot);
            visitLdcInsn(config.getInstrumentationPrefix());
            visitInsn(Opcodes.ACONST_NULL);
            visitMethodInsn(Opcodes.INVOKESTATIC, "de/uzl/its/swat/common/UtilInstrumented",
                    "liftClass", "(Ljava/lang/Object;Ljava/lang/String;Ljava/lang/String;Ljava/lang/String;)V",
                    false);

            return true;
        }  else {
            logger.warn("Unknown DataType in Parameter #{} -> {}", paramIdx, param);
            return false;
        }
    }

    private void handleListType(String param, int paramIdx, boolean addAssignment) {
        logger.info("[DSE] Handling List parameter #{} -> {}", paramIdx, param);

        // Create instrumentation for the list itself
        InsnList listInstrumentation = Utils.liftListVariable(paramIdx, addAssignment, false);

        // Apply the instrumentation. Its loop over the elements has branches the original method
        // (and so the SA graph) does not have: like all of the prologue, it runs inside
        // handleMethodParameters' inlined-SWAT-code region.
        listInstrumentation.accept(this);
    }

    private void instrumentEntryPointParameters(int access, String descriptor) {
        // This needs to be called right at method entry to prevent interned values
        // from being used in symbolic execution
        Type[] argTypes = Type.getArgumentTypes(descriptor);
        int localIndex = (access & Opcodes.ACC_STATIC) != 0 ? 0 : 1; // Skip 'this' if non-static

        for (Type argType : argTypes) {
            if (needsFreshCopy(argType)) {
                createFreshParameterCopy(argType, localIndex);
            }
            localIndex += argType.getSize();
        }
    }
    private boolean needsFreshCopy(Type type) {
        String typeName = type.getClassName();
        return typeName.equals("java.lang.String") ||
                typeName.equals("java.lang.Integer") ||
                typeName.equals("java.lang.Long") ||
                typeName.equals("java.lang.Short") ||
                typeName.equals("java.lang.Byte") ||
                typeName.equals("java.lang.Character") ||
                typeName.equals("java.lang.Boolean");
    }


    private void createFreshParameterCopy(Type type, int localIndex) {
        // param = FreshCopy.of<Type>(param), which keeps null (see FreshCopy for why the check is
        // not inlined here)
        String simpleName = type.getClassName().substring("java.lang.".length());
        mv.visitVarInsn(Opcodes.ALOAD, localIndex);
        mv.visitMethodInsn(Opcodes.INVOKESTATIC, "de/uzl/its/swat/common/FreshCopy", "of" + simpleName,
                "(" + type.getDescriptor() + ")" + type.getDescriptor(), false);
        mv.visitVarInsn(Opcodes.ASTORE, localIndex);
    }
}
