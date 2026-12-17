-- Token bucket, evaluated atomically inside Redis.
-- KEYS[1]  bucket key (hash with fields: tokens, ts)
-- ARGV[1]  capacity (max tokens, i.e. the burst size)
-- ARGV[2]  refill rate in tokens per second
-- ARGV[3]  tokens requested (1 per request)
-- Returns {allowed (1/0), whole tokens remaining, retry-after in ms (0 when allowed)}
-- Time comes from Redis (TIME), not from the caller, so gateway instances with skewed clocks agree.
local key = KEYS[1]
local capacity = tonumber(ARGV[1])
local refill_per_sec = tonumber(ARGV[2])
local requested = tonumber(ARGV[3])

local t = redis.call('TIME')
local now_ms = tonumber(t[1]) * 1000 + math.floor(tonumber(t[2]) / 1000)

local state = redis.call('HMGET', key, 'tokens', 'ts')
local tokens = tonumber(state[1])
local ts = tonumber(state[2])
if tokens == nil or ts == nil then
  tokens = capacity
  ts = now_ms
end

local elapsed_ms = math.max(0, now_ms - ts)
tokens = math.min(capacity, tokens + (elapsed_ms / 1000) * refill_per_sec)

local allowed = 0
local retry_ms = 0
if tokens >= requested then
  tokens = tokens - requested
  allowed = 1
else
  retry_ms = math.ceil(((requested - tokens) / refill_per_sec) * 1000)
end

redis.call('HSET', key, 'tokens', string.format('%.6f', tokens), 'ts', string.format('%.0f', now_ms))
-- Once the bucket would be full again the state is redundant, so let it expire.
redis.call('PEXPIRE', key, math.ceil((capacity / refill_per_sec) * 1000) + 1000)

return {allowed, math.floor(tokens), retry_ms}
