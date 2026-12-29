package de.uzl.its.swat.symbolic.trace;

import static java.lang.Thread.currentThread;

import ch.qos.logback.classic.Logger;
import com.fasterxml.jackson.annotation.JsonAutoDetect;
import com.fasterxml.jackson.annotation.PropertyAccessor;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import de.uzl.its.swat.common.ErrorHandler;
import de.uzl.its.swat.common.TrackingGuard;
import de.uzl.its.swat.common.exceptions.NoThreadContextException;
import de.uzl.its.swat.common.exceptions.NotImplementedException;
import de.uzl.its.swat.common.logging.GlobalLogger;
import de.uzl.its.swat.common.logging.StatsStorage;
import de.uzl.its.swat.common.logging.records.InvocationEntry;
import de.uzl.its.swat.config.Config;
import de.uzl.its.swat.solver.SolverMode;
import de.uzl.its.swat.coverage.InstrCoverage;
import de.uzl.its.swat.symbolic.trace.dto.*;
import de.uzl.its.swat.thread.ThreadHandler;
import de.uzl.its.swat.witness.Witness;
import de.uzl.its.swat.symbolic.value.reference.lang.StringValue;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashSet;
import java.util.Set;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.sosy_lab.java_smt.api.BooleanFormula;
import org.sosy_lab.java_smt.api.Formula;
import org.sosy_lab.java_smt.api.FormulaManager;

/**
 * Builds a data transfer object (DTO) from the {@link SymbolicTrace SuymbolicState} for
 * transportation to the Symbolic Explorer. The trace is encoded as a JSON string.
 */
class DTOBuilder {
    private static final Logger logger = GlobalLogger.getSymbolicExecutionLogger();
    private static final Pattern INPUT_NAME = Pattern.compile("[A-Z].*_[0-9].*");
    /**
     * Encodes the symbolic trace as a JSON string.
     *
     * @param symbolicTrace The symbolic trace to be encoded.
     * @param statsStorage The per-execution statistics of the thread.
     * @param threadId The thread whose solver context the formulas belong to.
     * @return The symbolic trace encoded as a JSON string.
     */
    protected static String encodeTrace(SymbolicTrace symbolicTrace, StatsStorage statsStorage, long threadId) throws NoThreadContextException, JsonProcessingException, NotImplementedException {
        return buildRequestBody(buildTraceDTO(symbolicTrace, statsStorage, threadId));
    }

    /**
     * Builds the list of missing-invocation DTOs from the per-execution statistics. The full set of
     * missing invocations is the superset; entries present in the context-loss set are flagged so
     * the explorer can compute the context-loss subset without log scraping.
     *
     * @param statsStorage The per-execution statistics accumulator.
     * @return The missing invocations encoded as DTOs.
     */
    private static ArrayList<InvocationDTO> buildMissingInvocations(StatsStorage statsStorage) {
        ArrayList<InvocationDTO> missingInvocations = new ArrayList<>();
        for (Map.Entry<InvocationEntry, Integer> e : statsStorage.getInvocations().entrySet()) {
            InvocationEntry entry = e.getKey();
            missingInvocations.add(
                    new InvocationDTO(
                            entry.owner(),
                            entry.name(),
                            entry.desc(),
                            entry.isInstance(),
                            entry.isSymbolic(),
                            statsStorage.getContextLossInvocations().contains(entry),
                            e.getValue()));
        }
        return missingInvocations;
    }

    /**
     * Constructs a data transfer object (DTO) from the {@link SymbolicTrace SuymbolicState}
     *
     * @param symbolicTrace The {@link SymbolicTrace SymbolicState} that contains symbolic
     *     information
     * @return A {@link TraceDTO ConstraintDTO} that contains relevant all relevant information
     *     to transfer symbolic traces
     */
    private static TraceDTO buildTraceDTO(SymbolicTrace symbolicTrace, StatsStorage statsStorage, long threadId) throws NoThreadContextException, NotImplementedException {
        ArrayList<InputDTO> inputs = new ArrayList<>();
        ArrayList<UFDTO> ufs = new ArrayList<>();
        ArrayList<BranchDTO> trace = new ArrayList<>();

        FormulaManager fmgr =
                ThreadHandler.getSolverContext(threadId).getFormulaManager();
        FormulaDumper dumper = FormulaDumper.of(fmgr);
        for (InputElement ie : symbolicTrace.getInputs()) {
            String lowerBound = dumper.dump(ie.getValue().getBounds(false));
            String upperBound = dumper.dump(ie.getValue().getBounds(true));
            InputDTO iDto =
                    new InputDTO(
                            ie.getName(),
                            ie.getValue().getConcreteEncoded(),
                            ie.getValue().getType(),
                            lowerBound,
                            upperBound);
            inputs.add(iDto);
        }
        for (BooleanFormula uf : symbolicTrace.getConstraints()) {
            String formula = dumper.dump(uf);
            ufs.add(new UFDTO(formula));
        }
        logger.trace("Parsing constraints...");
        // A constraint over an approximate model function, or over a symbol no model declared,
        // means the encoding may be imprecise (see SymbolRegistry).
        boolean symbolicPrecisionLoss = symbolicTrace.isSymbolicPrecisionLoss();
        for (Element el : symbolicTrace.getTrace()) {
            if (el instanceof BranchElement be) {
                String constraint;
                try {
                    BooleanFormula f = fmgr.simplify(be.getConstraint());
                    // Todo or go back to extracting variables and UFs?
                    if(fmgr.getBooleanFormulaManager().isTrue(f) || fmgr.getBooleanFormulaManager().isFalse(f)){
                        constraint = "(assert true)";
                    } else {
                        constraint = dumper.dump(f);
                        symbolicPrecisionLoss |= hasImpreciseSymbol(fmgr, f, constraint);
                    }
                } catch (InterruptedException e) {
                    BooleanFormula f = be.getConstraint();
                    logger.warn("Error while simplifying formula", e);
                    constraint = dumper.dump(f);
                    symbolicPrecisionLoss |= hasImpreciseSymbol(fmgr, f, constraint);
                }
                trace.add(new BranchDTO(be.getIid(), constraint, be.isBranched(), be.isConcreteOnly())
                        .place(be.getKey(), be.getPops(), be.getPushes(), be.isCallback())
                        .choice(be.isChoice())
                        .merged(be.isMerged())
                        .mergedConditional(be.isMergedConditional())
                        .userFact(be.getUserFact())
                        .loopStates(be.getLoopStates()));
            } else if (el instanceof SpecialElement se) {
                trace.add(new BranchDTO(se.getIid(), se.getInst()));
            }
        }
        // Symbolic tracking stopped at a stack overflow or an internal error: the rest of the
        // execution is not in the trace
        boolean stopped = TrackingGuard.isStopped();
        if (stopped) {
            logger.warn("Symbolic tracking stopped during the execution ({}): recording symbolic context loss",
                    TrackingGuard.reason());
        }
        return new TraceDTO(inputs, trace, ufs, buildMissingInvocations(statsStorage), Witness.getNondetReturns(), Witness.getViolation(), symbolicTrace.isSymbolicContextLoss() || stopped, symbolicPrecisionLoss, symbolicTrace.isReferenceSemanticChange(),
                symbolicTrace.isSymbolicPrecisionLoss(), TrackingGuard.targetOverflowed)
                .trackingStopped(TrackingGuard.internalError, TrackingGuard.reason())
                .userFacts(de.uzl.its.swat.facts.UserFacts.used())
                .callbacks(callbacksOf(symbolicTrace))
                .unliftedParameters(ThreadHandler.getUnliftedParameters(threadId));
    }

    /** The trace's callbacks (SymbolicTraceHandler.recordCallback), with the overflow marker last. */
    static java.util.List<String> callbacksOf(SymbolicTrace symbolicTrace) {
        java.util.List<String> callbacks = new java.util.ArrayList<>(symbolicTrace.getCallbacks());
        if (symbolicTrace.isCallbacksOverflowed()) {
            callbacks.add(SymbolicTraceHandler.CALLBACKS_OVERFLOWED);
        }
        return callbacks;
    }

    /** Symbols already reported as undeclared, so each is logged once. */
    private static final Set<String> reportedUndeclared = java.util.concurrent.ConcurrentHashMap.newKeySet();

    /** A declaration in an SMT-LIB dump, (declare-fun name ...), the name maybe quoted as |name|. */
    private static final Pattern DECLARATION = Pattern.compile("\\(declare-fun (\\|[^|]*\\||[^\\s()|]+)");

    /**
     * Whether the formula mentions a symbol whose constraints are not encoded precisely: an
     * approximate model function, or a symbol that was never declared in the {@link SymbolRegistry}.
     * The symbols come from java-smt, or from the formula's SMT-LIB dump where java-smt cannot visit
     * the formula; if neither works, the formula counts as imprecise.
     */
    static boolean hasImpreciseSymbol(FormulaManager fmgr, Formula f, String dump) {
        Collection<String> names;
        try {
            names = fmgr.extractVariablesAndUFs(f).keySet();
        } catch (UnsupportedOperationException e) {
            // java-smt cannot map some sorts that Z3's simplifier introduces, e.g. the Char sort of
            // a one-char literal (seq.unit (_ Char 80)); the dump declares the same symbols
            names = declaredSymbols(dump);
            if (names.isEmpty()) {
                logger.warn("Cannot read the symbols of a branch constraint ({}); treating it as imprecise", e.getMessage());
                return true;
            }
            logger.debug("java-smt cannot visit a branch constraint ({}); its symbols are taken from its dump", e.getMessage());
        }
        boolean imprecise = false;
        for (String name : names) {
            if (SymbolRegistry.isPrecise(name)) continue;
            if (SymbolRegistry.kindOf(name) == null && reportedUndeclared.add(name)) {
                logger.warn("Undeclared symbol {} in a branch constraint; treating it as imprecise", name);
            }
            imprecise = true;
        }
        return imprecise;
    }

    /** The symbols an SMT-LIB dump declares. */
    static List<String> declaredSymbols(String dump) {
        List<String> names = new ArrayList<>();
        Matcher m = DECLARATION.matcher(dump);
        while (m.find()) {
            String name = m.group(1);
            names.add(name.startsWith("|") ? name.substring(1, name.length() - 1) : name);
        }
        return names;
    }

    protected static String encodeCoverage(InstrCoverage instrCoverage) throws JsonProcessingException {
            return buildRequestBody(buildInstrCoverageDTO(instrCoverage));
    }

    private static CoverageDTO buildInstrCoverageDTO(InstrCoverage instrCoverage)
            throws JsonProcessingException {
        HashSet<Long> ids = instrCoverage.getCoverage();
        long totalInstructions = InstrCoverage.numInstructions;
        return buildDTO(ids.stream().toList(), totalInstructions);
    }

    private static CoverageDTO buildDTO(List<Long> ids, long total) {

        return new CoverageDTO(ids, total);
    }

    /**
     * Transforms DTO into JSON string for transportation
     *
     * @param payload The DTO to be transformed
     * @return The JSON string
     * @throws JsonProcessingException If the transformation fails
     */
    private static String buildRequestBody(Object payload) throws JsonProcessingException {

        ObjectMapper objectMapper = new ObjectMapper();
        objectMapper.setVisibility(PropertyAccessor.FIELD, JsonAutoDetect.Visibility.ANY);
        // Indented only where a person reads it (PRINT); the explorer gets the compact form.
        if (Config.instance().getSolverMode() == SolverMode.PRINT) {
            return objectMapper.writerWithDefaultPrettyPrinter().writeValueAsString(payload);
        }
        return objectMapper.writeValueAsString(payload);
    }
}
