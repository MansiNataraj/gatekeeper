package io.gatekeeper.limiter;

import java.util.ArrayList;
import java.util.List;

/** Hand-written stand-in for Redis: records the call and returns whatever the test configured. */
class FakeScriptRunner implements ScriptRunner {

    String lastScript;
    String lastKey;
    List<String> lastArgs = new ArrayList<>();
    long[] result = {1, 0, 0};
    RuntimeException failure;
    int calls;

    @Override
    public long[] run(String script, String key, String... args) {
        calls++;
        if (failure != null) {
            throw failure;
        }
        lastScript = script;
        lastKey = key;
        lastArgs = List.of(args);
        return result;
    }
}
