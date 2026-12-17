package io.gatekeeper.limiter;

/** Runs one of the limiter Lua scripts atomically on the shared store. Exists so limiters can be unit-tested. */
public interface ScriptRunner {

    String TOKEN_BUCKET = "token_bucket";
    String SLIDING_WINDOW = "sliding_window";

    /**
     * @return the script's three result values: allowed (1/0), remaining, retry-after in ms
     * @throws RuntimeException if the store cannot be reached
     */
    long[] run(String script, String key, String... args);
}
