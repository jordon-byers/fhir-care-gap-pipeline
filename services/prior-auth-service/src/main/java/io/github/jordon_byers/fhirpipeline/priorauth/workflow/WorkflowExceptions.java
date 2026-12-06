package io.github.jordon_byers.fhirpipeline.priorauth.workflow;

import io.github.jordon_byers.fhirpipeline.priorauth.questionnaire.ValidationIssue;
import java.util.List;
import java.util.UUID;

/** Request-level failures, each mapped to one HTTP status by the API layer. */
public final class WorkflowExceptions {

    private WorkflowExceptions() {
    }

    /** 400: no coverage policy for the requested service code. */
    public static class UnknownServiceException extends RuntimeException {
        public UnknownServiceException(String code) {
            super("Unknown orderable service '" + code + "'");
        }
    }

    /** 404 */
    public static class RunNotFoundException extends RuntimeException {
        public RunNotFoundException(UUID id) {
            super("No prior-auth run " + id);
        }
    }

    /** 409: the run isn't in a state that accepts this action. */
    public static class RunStateConflictException extends RuntimeException {
        public RunStateConflictException(String message) {
            super(message);
        }
    }

    /** 422: the confirmed answers don't satisfy the questionnaire; the run stays in review. */
    public static class InvalidAnswersException extends RuntimeException {
        private final List<ValidationIssue> issues;

        public InvalidAnswersException(List<ValidationIssue> issues) {
            super(issues.size() + " answer issue(s)");
            this.issues = List.copyOf(issues);
        }

        public List<ValidationIssue> issues() {
            return issues;
        }
    }
}
