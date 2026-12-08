package ru.ofd.agent.collect;

/** Чем закончился один запуск сбора — для интервала и досрочного повтора. */
public record RunOutcome(boolean saw429, boolean gaveUp, boolean network, boolean success, boolean aborted) {
    public static RunOutcome abortedRun() {
        return new RunOutcome(false, false, false, false, true);
    }
}
