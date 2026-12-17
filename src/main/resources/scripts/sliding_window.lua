-- Sliding window log, evaluated atomically inside Redis.
-- KEYS[1]  sorted set of request timestamps (score = ms, member = unique id)
-- ARGV[1]  limit (max requests inside any window)
-- ARGV[2]  window length in ms
-- ARGV[3]  unique member for this request
-- Returns {allowed (1/0), requests remaining, retry-after in ms (0 when allowed)}
local key = KEYS[1]
local limit = tonumber(ARGV[1])
local window_ms = tonumber(ARGV[2])
local member = ARGV[3]

local t = redis.call('TIME')
local now_ms = tonumber(t[1]) * 1000 + math.floor(tonumber(t[2]) / 1000)

redis.call('ZREMRANGEBYSCORE', key, '-inf', now_ms - window_ms)
local count = redis.call('ZCARD', key)

if count < limit then
  redis.call('ZADD', key, now_ms, member)
  redis.call('PEXPIRE', key, window_ms + 1000)
  return {1, limit - count - 1, 0}
end

-- Full: the oldest request leaving the window frees the next slot.
local oldest = redis.call('ZRANGE', key, 0, 0, 'WITHSCORES')
local retry_ms = tonumber(oldest[2]) + window_ms - now_ms
if retry_ms < 1 then
  retry_ms = 1
end
return {0, 0, retry_ms}
