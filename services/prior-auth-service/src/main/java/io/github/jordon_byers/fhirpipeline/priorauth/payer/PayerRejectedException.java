package io.github.jordon_byers.fhirpipeline.priorauth.payer;

/** The payer could not process a submission at all (the in-process analogue of an HTTP 400). */
public class PayerRejectedException extends RuntimeException {

    public PayerRejectedException(String message) {
        super(message);
    }
}
