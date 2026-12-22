package io.chronos.domain.policy;

import io.chronos.domain.exception.InvalidJobStateTransitionException;
import io.chronos.domain.model.JobStatus;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class JobStateMachineTest {

    @ParameterizedTest
    @CsvSource({
            "CREATED, QUEUED",
            "CREATED, CANCELLED",
            "QUEUED, RUNNING",
            "QUEUED, CANCELLED",
            "RUNNING, COMPLETED",
            "RUNNING, RETRY_WAIT",
            "RUNNING, FAILED",
            "RUNNING, CANCEL_REQUESTED",
            "RUNNING, QUEUED",
            "CANCEL_REQUESTED, CANCELLED",
            "CANCEL_REQUESTED, COMPLETED",
            "CANCEL_REQUESTED, FAILED",
            "CANCEL_REQUESTED, QUEUED",
            "RETRY_WAIT, QUEUED",
            "RETRY_WAIT, RUNNING",
            "RETRY_WAIT, CANCELLED",
            "FAILED, DEAD_LETTER",
            "FAILED, QUEUED",
            "DEAD_LETTER, QUEUED"
    })
    void allowsDocumentedTransitions(JobStatus from, JobStatus to) {
        assertThat(JobStateMachine.canTransition(from, to)).isTrue();
        assertThat(JobStateMachine.validateTransition(from, to)).isEqualTo(to);
    }

    @ParameterizedTest
    @CsvSource({
            "COMPLETED, QUEUED",
            "COMPLETED, RUNNING",
            "COMPLETED, CANCELLED",
            "COMPLETED, FAILED",
            "CANCELLED, QUEUED",
            "CANCELLED, RUNNING",
            "CANCELLED, COMPLETED",
            "CREATED, RUNNING",
            "CREATED, COMPLETED",
            "QUEUED, COMPLETED",
            "QUEUED, DEAD_LETTER",
            "RUNNING, DEAD_LETTER",
            "RETRY_WAIT, COMPLETED",
            "DEAD_LETTER, RUNNING",
            "DEAD_LETTER, COMPLETED"
    })
    void rejectsIllegalTransitions(JobStatus from, JobStatus to) {
        assertThat(JobStateMachine.canTransition(from, to)).isFalse();
        assertThatThrownBy(() -> JobStateMachine.validateTransition(from, to))
                .isInstanceOf(InvalidJobStateTransitionException.class)
                .hasMessageContaining(from.name())
                .hasMessageContaining(to.name());
    }

    @Test
    void terminalStatesHaveNoOutgoingTransitions() {
        assertThat(JobStateMachine.allowedTargets(JobStatus.COMPLETED)).isEmpty();
        assertThat(JobStateMachine.allowedTargets(JobStatus.CANCELLED)).isEmpty();
    }
}
