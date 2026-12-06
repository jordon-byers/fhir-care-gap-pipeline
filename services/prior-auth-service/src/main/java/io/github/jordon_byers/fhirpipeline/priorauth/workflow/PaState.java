package io.github.jordon_byers.fhirpipeline.priorauth.workflow;

import java.util.Collections;
import java.util.EnumMap;
import java.util.EnumSet;
import java.util.Map;
import java.util.Set;

/**
 * The bounded graph a prior-auth run moves through. Every allowed transition
 * is listed here; anything else throws. The model appears in exactly one
 * state ({@link #PREFILL}), and nothing downstream of it trusts its output
 * without {@link #VALIDATION} and {@link #HUMAN_REVIEW}.
 *
 * <pre>
 * CREATED → COVERAGE_CHECK → NO_PA_REQUIRED
 *                          → PREFILL → VALIDATION → HUMAN_REVIEW → SUBMITTED → APPROVED | DENIED | PENDED
 *                                    → HUMAN_REVIEW (pre-fill failed)       → FAILED
 * </pre>
 */
public enum PaState {
    CREATED(Kind.DETERMINISTIC),
    COVERAGE_CHECK(Kind.DETERMINISTIC),
    NO_PA_REQUIRED(Kind.TERMINAL),
    PREFILL(Kind.MODEL),
    VALIDATION(Kind.DETERMINISTIC),
    HUMAN_REVIEW(Kind.HUMAN),
    SUBMITTED(Kind.DETERMINISTIC),
    APPROVED(Kind.TERMINAL),
    DENIED(Kind.TERMINAL),
    PENDED(Kind.TERMINAL),
    FAILED(Kind.TERMINAL);

    /** Who acts in a state: rules, the model, a person, or nobody (the run is over). */
    public enum Kind { DETERMINISTIC, MODEL, HUMAN, TERMINAL }

    private static final Map<PaState, Set<PaState>> NEXT = new EnumMap<>(PaState.class);

    static {
        NEXT.put(CREATED, EnumSet.of(COVERAGE_CHECK));
        NEXT.put(COVERAGE_CHECK, EnumSet.of(NO_PA_REQUIRED, PREFILL, FAILED));
        NEXT.put(PREFILL, EnumSet.of(VALIDATION, HUMAN_REVIEW));
        NEXT.put(VALIDATION, EnumSet.of(HUMAN_REVIEW));
        NEXT.put(HUMAN_REVIEW, EnumSet.of(SUBMITTED));
        NEXT.put(SUBMITTED, EnumSet.of(APPROVED, DENIED, PENDED, FAILED));
        for (PaState s : values()) {
            NEXT.putIfAbsent(s, EnumSet.noneOf(PaState.class));
        }
    }

    private final Kind kind;

    PaState(Kind kind) {
        this.kind = kind;
    }

    public Kind kind() {
        return kind;
    }

    public Set<PaState> next() {
        return Collections.unmodifiableSet(NEXT.get(this));
    }

    public boolean canMoveTo(PaState target) {
        return NEXT.get(this).contains(target);
    }

    public boolean terminal() {
        return kind == Kind.TERMINAL;
    }
}
