package com.stockflow.monitoring.application.port.out;

import com.stockflow.monitoring.domain.model.ThresholdCrossing;

public interface ThresholdEvents {
    /** Records the crossing in the current transaction, to be published after it commits. */
    void append(ThresholdCrossing crossing);
}
