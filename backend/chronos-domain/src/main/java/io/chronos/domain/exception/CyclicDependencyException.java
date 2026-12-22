package io.chronos.domain.exception;

public class CyclicDependencyException extends ChronosException {
    public CyclicDependencyException(String message) {
        super("CYCLIC_DEPENDENCY", message);
    }
}
