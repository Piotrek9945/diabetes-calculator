package pl.diabetes.calculator.bolus;

import jakarta.persistence.PostPersist;
import jakarta.persistence.PostRemove;
import jakarta.persistence.PostUpdate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/** Entity listener of {@code MealHistory}: signals [MealChangeSignal] once the change is committed. */
@Component
public class MealHistoryChangeListener {

    private final MealChangeSignal signal;

    public MealHistoryChangeListener(MealChangeSignal signal) {
        this.signal = signal;
    }

    @PostPersist
    @PostUpdate
    @PostRemove
    void changed(Object row) {
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    signal.bump();
                }
            });
        } else {
            signal.bump();
        }
    }
}
