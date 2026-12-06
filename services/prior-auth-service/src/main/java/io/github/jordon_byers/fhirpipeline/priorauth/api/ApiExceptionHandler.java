package io.github.jordon_byers.fhirpipeline.priorauth.api;

import io.github.jordon_byers.fhirpipeline.priorauth.workflow.WorkflowExceptions.InvalidAnswersException;
import io.github.jordon_byers.fhirpipeline.priorauth.workflow.WorkflowExceptions.RunNotFoundException;
import io.github.jordon_byers.fhirpipeline.priorauth.workflow.WorkflowExceptions.RunStateConflictException;
import io.github.jordon_byers.fhirpipeline.priorauth.workflow.WorkflowExceptions.UnknownServiceException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

/** One HTTP status per workflow failure, as RFC 7807 problem details. */
@RestControllerAdvice
public class ApiExceptionHandler {

    @ExceptionHandler(UnknownServiceException.class)
    ProblemDetail unknownService(UnknownServiceException e) {
        return ProblemDetail.forStatusAndDetail(HttpStatus.BAD_REQUEST, e.getMessage());
    }

    @ExceptionHandler(RunNotFoundException.class)
    ProblemDetail notFound(RunNotFoundException e) {
        return ProblemDetail.forStatusAndDetail(HttpStatus.NOT_FOUND, e.getMessage());
    }

    @ExceptionHandler(RunStateConflictException.class)
    ProblemDetail conflict(RunStateConflictException e) {
        return ProblemDetail.forStatusAndDetail(HttpStatus.CONFLICT, e.getMessage());
    }

    /** The issues travel in the body so the review form can mark each item. */
    @ExceptionHandler(InvalidAnswersException.class)
    ProblemDetail invalidAnswers(InvalidAnswersException e) {
        ProblemDetail problem = ProblemDetail.forStatusAndDetail(HttpStatus.UNPROCESSABLE_ENTITY, e.getMessage());
        problem.setProperty("issues", e.issues());
        return problem;
    }
}
