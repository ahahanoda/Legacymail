package io.github.ahahanoda.legacymail.net;

/** Progress/diagnostic sink, so that the protocol code has no Android dependency. */
public interface Log {
    void line(String s);

    Log NONE = new Log() {
        public void line(String s) {
        }
    };
}
