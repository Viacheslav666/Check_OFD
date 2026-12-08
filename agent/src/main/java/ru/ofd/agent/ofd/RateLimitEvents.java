package ru.ofd.agent.ofd;

import org.springframework.stereotype.Component;

/**
 * Признаки HTTP 429 в текущем запуске сбора. Клиент ОФД помечает их из того же потока,
 * в котором {@link #begin()} открыл запуск.
 */
@Component
public class RateLimitEvents {
    private final ThreadLocal<State> current = new ThreadLocal<>();

    public static final class State {
        private boolean saw429;
        private boolean gaveUp;

        public boolean saw429() { return saw429; }
        public boolean gaveUp() { return gaveUp; }
        void mark429() { saw429 = true; }
        void markGiveUp() { saw429 = true; gaveUp = true; }
    }

    public State begin() {
        State state = new State();
        current.set(state);
        return state;
    }

    public void end() {
        current.remove();
    }

    public void mark429() {
        State state = current.get();
        if (state != null) state.mark429();
    }

    public void markGiveUp() {
        State state = current.get();
        if (state != null) state.markGiveUp();
    }
}
