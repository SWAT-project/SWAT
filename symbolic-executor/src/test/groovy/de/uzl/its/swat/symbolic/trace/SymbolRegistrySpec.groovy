package de.uzl.its.swat.symbolic.trace

import de.uzl.its.swat.symbolic.invoke.java.lang.SampledMath
import de.uzl.its.swat.symbolic.value.Value
import de.uzl.its.swat.symbolic.value.primitive.numeric.floatingpoint.DoubleValue
import de.uzl.its.swat.symbolic.value.primitive.numeric.integral.IntValue
import de.uzl.its.swat.symbolic.value.reference.array.IntArrayValue
import de.uzl.its.swat.symbolic.value.reference.lang.StringValue
import de.uzl.its.swat.thread.ThreadHandler
import com.microsoft.z3.Native
import org.objectweb.asm.Type
import org.sosy_lab.java_smt.api.BooleanFormula
import org.sosy_lab.java_smt.api.FormulaManager
import org.sosy_lab.java_smt.api.FormulaType
import org.sosy_lab.java_smt.api.SolverContext
import spock.lang.Specification

import static java.lang.Thread.currentThread

class SymbolRegistrySpec extends Specification {

    SolverContext context
    FormulaManager fmgr

    def setup() {
        if (ThreadHandler.hasThreadContext(currentThread().id)) {
            ThreadHandler.removeThreadContext(currentThread().id)
        }
        ThreadHandler.addThreadContext(currentThread().id, "Test-Thread", -2)
        context = ThreadHandler.getSolverContext(currentThread().id)
        fmgr = context.formulaManager
    }

    def cleanup() {
        context.close()
        ThreadHandler.removeThreadContext(currentThread().id)
    }

    private String dump(f) {
        FormulaDumper.of(fmgr).dump(f)
    }

    /** The term (an AST, not a symbol), kept alive: Z3 frees a term nobody holds a reference to. */
    private long held(long term) {
        Native.incRef(fmgr.formulaCreator.env as long, term)
        term
    }

    private boolean tracePrecisionLoss() {
        ThreadHandler.getSymbolicTraceHandler(currentThread().id).symbolicTrace.symbolicPrecisionLoss
    }

    def "an input and an allocated array's base symbol are precise"() {
        given:
        IntValue i = new IntValue(context, 1)
        String name = i.MAKE_SYMBOLIC(7L)
        ThreadHandler.getSymbolicTraceHandler(currentThread().id).addInput(name, i)
        // A lifted array: its concrete elements stored over a base symbol
        IntArrayValue arr = new IntArrayValue(context, [0, 0, 0] as int[], 1)
        // A fresh array is a constant array without symbols
        IntArrayValue fresh = new IntArrayValue(context, new IntValue(context, 3), 1)

        when:
        def read = arr.getElement(i)
        def f = fmgr.bitvectorFormulaManager.equal(read.formula, fmgr.bitvectorFormulaManager.makeBitvector(32, 0))
        def base = fmgr.extractVariables(arr.formula).keySet()

        then:
        SymbolRegistry.kindOf(name) == SymbolRegistry.Kind.INPUT
        fmgr.extractVariables(fresh.formula).isEmpty()
        base.size() == 1
        SymbolRegistry.kindOf(base[0]) == SymbolRegistry.Kind.ARRAY_BASE
        // outside the input namespace, so an input array [I_<n> cannot share it
        !(base[0] ==~ /\[I_\d+/)
        !DTOBuilder.hasImpreciseSymbol(fmgr, f, dump(f))
    }

    def "an exact String model function is precise"() {
        given:
        StringValue s = new StringValue(context, " a ", 1)
        s.MAKE_SYMBOLIC(3L)

        when:
        StringValue t = s.invokeMethod("trim", [] as Type[], [] as IntValue[]) as StringValue
        def f = fmgr.stringFormulaManager.equal(t.formula, fmgr.stringFormulaManager.makeString("a"))

        then:
        fmgr.extractVariablesAndUFs(f).keySet().containsAll(["trimStart", "trimEnd"])
        !DTOBuilder.hasImpreciseSymbol(fmgr, f, dump(f))
        !tracePrecisionLoss()
    }

    def "an approximate model function is a precision loss once a branch mentions it"() {
        given:
        DoubleValue d = new DoubleValue(context, 0.5d)
        d.MAKE_SYMBOLIC(4L)

        when:
        def sth = ThreadHandler.getSymbolicTraceHandler(currentThread().id)
        def sin = SampledMath.unary("sin", false, [d] as Value[], sth)
        def name = fmgr.extractVariablesAndUFs(sin.formula).keySet().find { it.startsWith("math_sin_") }
        def f = fmgr.floatingPointFormulaManager.lessThan(sin.formula, fmgr.floatingPointFormulaManager.makeNumber(0.1d, DoubleValue.precision))

        then:
        name != null
        SymbolRegistry.kindOf(name) == SymbolRegistry.Kind.APPROXIMATE_MODEL_FUNCTION
        DTOBuilder.hasImpreciseSymbol(fmgr, f, dump(f))
    }

    def "an undeclared function is a precision loss"() {
        given:
        def uf = fmgr.UFManager.declareUF("someUndeclaredFunction", FormulaType.IntegerType, FormulaType.IntegerType)
        IntValue i = new IntValue(context, 1)
        i.MAKE_SYMBOLIC(5L)

        when:
        def call = fmgr.UFManager.callUF(uf, i.asIntegerFormula())
        def f = fmgr.integerFormulaManager.equal(call, fmgr.integerFormulaManager.makeNumber(0))

        then:
        DTOBuilder.hasImpreciseSymbol(fmgr, f, dump(f))
    }

    def "a constraint java-smt cannot visit takes its symbols from its dump"() {
        given: 'str.prefixof (seq.unit (_ Char 80)) s: java-smt has no type for the Char sort'
        long ctx = fmgr.formulaCreator.env as long
        long s = held(Native.mkConst(ctx, Native.mkStringSymbol(ctx, name), held(Native.mkStringSort(ctx))))
        long p = held(Native.mkSeqUnit(ctx, held(Native.mkChar(ctx, 80))))
        BooleanFormula f = fmgr.formulaCreator.encapsulateBoolean(held(Native.mkSeqPrefix(ctx, p, s)))
        SymbolRegistry.declare(name, kind)

        when:
        fmgr.extractVariablesAndUFs(f)

        then:
        thrown(UnsupportedOperationException)
        DTOBuilder.declaredSymbols(dump(f)) == [name]
        DTOBuilder.hasImpreciseSymbol(fmgr, f, dump(f)) == imprecise

        where:
        name                     | kind                                           | imprecise
        "java/lang/String_90001" | SymbolRegistry.Kind.INPUT                      | false
        "java/lang/String_90002" | SymbolRegistry.Kind.APPROXIMATE_MODEL_FUNCTION | true
    }

    def "a constraint without symbols java-smt cannot visit is imprecise"() {
        given:
        long ctx = fmgr.formulaCreator.env as long
        long p = held(Native.mkSeqUnit(ctx, held(Native.mkChar(ctx, 80))))
        BooleanFormula f = fmgr.formulaCreator.encapsulateBoolean(held(Native.mkSeqPrefix(ctx, p, p)))

        expect:
        DTOBuilder.hasImpreciseSymbol(fmgr, f, "(assert (str.prefixof (seq.unit (_ Char 80)) (seq.unit (_ Char 80))))")
    }

    def "an input or approximate declaration is not weakened by a later one"() {
        when:
        SymbolRegistry.declare("Spec_input_0", SymbolRegistry.Kind.INPUT)
        SymbolRegistry.declare("Spec_input_0", SymbolRegistry.Kind.VALUE)
        SymbolRegistry.declare("specApprox", SymbolRegistry.Kind.APPROXIMATE_MODEL_FUNCTION)
        SymbolRegistry.declare("specApprox", SymbolRegistry.Kind.MODEL_FUNCTION)

        then:
        SymbolRegistry.kindOf("Spec_input_0") == SymbolRegistry.Kind.INPUT
        !SymbolRegistry.isPrecise("specApprox")
    }
}
