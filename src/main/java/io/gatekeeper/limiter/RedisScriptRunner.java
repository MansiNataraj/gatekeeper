package io.gatekeeper.limiter;

import java.util.List;
import java.util.Map;

import org.springframework.core.io.ClassPathResource;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.stereotype.Component;

@Component
public class RedisScriptRunner implements ScriptRunner {

    private final StringRedisTemplate redis;
    private final Map<String, DefaultRedisScript<List>> scripts;

    public RedisScriptRunner(StringRedisTemplate redis) {
        this.redis = redis;
        this.scripts = Map.of(
                TOKEN_BUCKET, load("scripts/token_bucket.lua"),
                SLIDING_WINDOW, load("scripts/sliding_window.lua"));
    }

    @SuppressWarnings("rawtypes")
    private static DefaultRedisScript<List> load(String path) {
        DefaultRedisScript<List> script = new DefaultRedisScript<>();
        script.setLocation(new ClassPathResource(path));
        script.setResultType(List.class);
        return script;
    }

    @Override
    @SuppressWarnings("rawtypes")
    public long[] run(String script, String key, String... args) {
        DefaultRedisScript<List> redisScript = scripts.get(script);
        if (redisScript == null) {
            throw new IllegalArgumentException("unknown script " + script);
        }
        List result = redis.execute(redisScript, List.of(key), (Object[]) args);
        if (result == null || result.size() < 3) {
            throw new IllegalStateException("unexpected script result: " + result);
        }
        return new long[] {
                ((Number) result.get(0)).longValue(),
                ((Number) result.get(1)).longValue(),
                ((Number) result.get(2)).longValue()
        };
    }
}
