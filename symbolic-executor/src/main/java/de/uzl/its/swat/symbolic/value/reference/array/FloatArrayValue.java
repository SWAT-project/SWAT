package de.uzl.its.swat.symbolic.value.reference.array;

import de.uzl.its.swat.symbolic.value.primitive.numeric.floatingpoint.FloatValue;
import de.uzl.its.swat.symbolic.value.primitive.numeric.integral.IntValue;
import lombok.Getter;

import org.sosy_lab.java_smt.api.*;

public class FloatArrayValue
        extends AbstractArrayValue<
                NumeralFormula.IntegerFormula,
                FloatingPointFormula,
                IntValue,
                FloatValue,
                float[]> {


    private static final String symbolicPrefix = AbstractArrayValue.getSymbolicArrayPrefix() + FloatValue.getSymbolicPrefix();

    public FloatArrayValue(SolverContext context, IntValue size, int address) {
        super(context, FormulaType.IntegerType, FloatValue.precision, symbolicPrefix, size, address);
        concrete = new float[size.concrete];
        initArray(size.concrete);
    }

    public FloatArrayValue(
            SolverContext context,
            IntValue size,
            int address,
            IntValue parentRefIdx,
            ArrayArrayValue parentRef) {
        this(context, size, address);
        this.parentRefIdx = parentRefIdx;
        this.parentRef = parentRef;
    }

    public FloatArrayValue(SolverContext context, float[] concrete, int address) {
        super(
                context,
                FormulaType.IntegerType,
                FloatValue.precision,
                symbolicPrefix,
                new IntValue(context, concrete.length),
                address);
        this.concrete = concrete;
        initArray(concrete);
    }

    @Override
    FloatingPointFormula getDefaultValue() {
        return context.getFormulaManager()
                .getFloatingPointFormulaManager()
                .makeNumber(0.0, FloatValue.precision);
    }

    @Override
    NumeralFormula.IntegerFormula getIndex(int i) {
        return context.getFormulaManager().getIntegerFormulaManager().makeNumber(i);
    }

    @Override
    public FloatValue getElement(IntValue idx) {
        return new FloatValue(context, concrete[idx.concrete], amgr.select(formula, idx.asIntegerFormula()));
    }

    @Override
    public void storeElement(IntValue idx, FloatValue val) {
        formula = amgr.store(formula, idx.asIntegerFormula(), val.formula);
        concrete[idx.concrete] = val.concrete;
        if (parentRef != null) {
            parentRef.updateFormula(parentRefIdx, formula);
        }
    }

    @Override
    protected void initArray(int size) {
        // A fresh array: Java's default in every element, as one constant array instead of a
        // store per element (new float[3][160000] made 480000 solver calls and a constraint as
        // long, Vul4J 13). The concrete array is already zeroed.
        formula = amgr.makeArray(formulaType, getDefaultValue());
    }

    protected void initArray(float[] array) {
        FloatingPointFormulaManager fmgr =
                context.getFormulaManager().getFloatingPointFormulaManager();

        for (int i = 0; i < array.length; i++) {
            formula =
                    amgr.store(
                            formula,
                            getIndex(i),
                            fmgr.makeNumber(concrete[i], FloatValue.precision));
        }
    }

    @Override
    public FloatArrayValue asFloatArrayValue() {
        return this;
    }

 

    @Override
    public String getSymbolicPrefix() {
        return symbolicPrefix;
    }


    /**
     * Returns the string representation of the value used to visualize the stack. The
     * representation is not complete.
     *
     * @return the string representation of the value.
     */
    @Override
    public String toString() {
        return genericToString("[F");
    }
}
