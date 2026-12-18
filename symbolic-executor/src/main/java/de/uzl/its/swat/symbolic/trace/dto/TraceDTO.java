package de.uzl.its.swat.symbolic.trace.dto;

import java.util.ArrayList;

public class TraceDTO {
    @SuppressWarnings("unused")
    private ArrayList<BranchDTO> trace;

    @SuppressWarnings("unused")
    private ArrayList<InputDTO> inputs;

    @SuppressWarnings("unused")
    private ArrayList<UFDTO> ufs;

    // The methods encountered during execution that could not be modelled symbolically. The
    // superset of all missing invocations; entries with contextLoss=true are the dangerous subset.
    @SuppressWarnings("unused")
    private ArrayList<InvocationDTO> missingInvocations;

    // The values returned by Verifier.nondet*() calls with their call locations (witness data)
    @SuppressWarnings("unused")
    private ArrayList<NondetReturnDTO> nondetReturns;

    // The throwable that escaped the entry method, null if the execution ended normally
    @SuppressWarnings("unused")
    private ViolationDTO violation;

    @SuppressWarnings("unused")
    private boolean symbolicContextLoss = false;
    @SuppressWarnings("unused")
    private boolean symbolicPrecisionLoss = false;
    @SuppressWarnings("unused")
    private boolean referenceSemanticChange = false;
    // Whether an approximate model was used that is precision loss wherever it is used (e.g. object
    // array elements at the concrete index). Unlike symbolicPrecisionLoss, which also covers exact
    // UF-based models, solutions from such a trace are only guesses. Sampled Math functions are
    // recognised per query instead, by their function names.
    @SuppressWarnings("unused")
    private boolean approximateModel = false;
    // A StackOverflowError reached the target's code: the path depends on the JVM's stack size,
    // so a violation of this execution is not a verdict (see TrackingGuard)
    @SuppressWarnings("unused")
    private boolean stackOverflow = false;
    // SWAT failed while tracking (exitOnError=false) and stopped tracking: the trace ends there and
    // is context loss as well (see TrackingGuard). abortReason says why tracking stopped (also
    // after a stack overflow); diagnostics only.
    @SuppressWarnings("unused")
    private boolean internalError = false;
    @SuppressWarnings("unused")
    @com.fasterxml.jackson.annotation.JsonInclude(com.fasterxml.jackson.annotation.JsonInclude.Include.NON_NULL)
    private String abortReason = null;

    public TraceDTO trackingStopped(boolean internalError, String abortReason) {
        this.internalError = internalError;
        this.abortReason = abortReason;
        return this;
    }

    // The hand-written facts this execution relied on (see de.uzl.its.swat.facts.UserFacts)
    @SuppressWarnings("unused")
    @com.fasterxml.jackson.annotation.JsonInclude(com.fasterxml.jackson.annotation.JsonInclude.Include.NON_EMPTY)
    private java.util.List<String> userFacts = java.util.List.of();

    public TraceDTO userFacts(java.util.List<String> userFacts) {
        this.userFacts = userFacts;
        return this;
    }

    // The callbacks from library code into application code: "<owner.name(desc)> <call site key or ->",
    // "* *" if there were too many (SymbolicTraceHandler.recordCallback)
    @SuppressWarnings("unused")
    @com.fasterxml.jackson.annotation.JsonInclude(com.fasterxml.jackson.annotation.JsonInclude.Include.NON_EMPTY)
    private java.util.List<String> callbacks = java.util.List.of();

    public TraceDTO callbacks(java.util.List<String> callbacks) {
        this.callbacks = callbacks;
        return this;
    }

    // The parameters of a PARAMETER/SPRING_ENDPOINT window that stayed concrete because SWAT cannot
    // lift them, as "#<position> <descriptor>" (Intrinsics.unliftedParameter). A diagnostic, not a
    // loss: a verdict holds for the symbolic parameters, with these fixed.
    @SuppressWarnings("unused")
    @com.fasterxml.jackson.annotation.JsonInclude(com.fasterxml.jackson.annotation.JsonInclude.Include.NON_EMPTY)
    private java.util.List<String> unliftedParameters = java.util.List.of();

    public TraceDTO unliftedParameters(java.util.List<String> unliftedParameters) {
        this.unliftedParameters = unliftedParameters;
        return this;
    }

    public TraceDTO(ArrayList<InputDTO> inputs, ArrayList<BranchDTO> trace, ArrayList<UFDTO> ufs, ArrayList<InvocationDTO> missingInvocations, ArrayList<NondetReturnDTO> nondetReturns, ViolationDTO violation, boolean symbolicContextLoss, boolean symbolicPrecisionLoss, boolean referenceSemanticChange, boolean approximateModel, boolean stackOverflow) {
        this.trace = trace;
        this.inputs = inputs;
        this.ufs = ufs;
        this.missingInvocations = missingInvocations;
        this.nondetReturns = nondetReturns;
        this.violation = violation;
        this.symbolicContextLoss = symbolicContextLoss;
        this.symbolicPrecisionLoss = symbolicPrecisionLoss;
        this.referenceSemanticChange = referenceSemanticChange;
        this.approximateModel = approximateModel;
        this.stackOverflow = stackOverflow;

    }

    @SuppressWarnings("unused")
    public TraceDTO() {}
}
