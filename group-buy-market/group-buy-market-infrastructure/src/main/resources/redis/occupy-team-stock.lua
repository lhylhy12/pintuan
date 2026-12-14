-- KEYS: occupied counter, recovery counter (same hash slot)
-- ARGV: target, ttl milliseconds, DB baseline (-1 means not loaded)
local ttl = tonumber(ARGV[2])
if redis.call('exists', KEYS[1]) == 0 or redis.call('exists', KEYS[2]) == 0 then
    local baseline = tonumber(ARGV[3])
    if baseline < 0 then return -1 end
    redis.call('set', KEYS[1], baseline, 'PX', ttl)
    redis.call('set', KEYS[2], 0, 'PX', ttl)
end
local occupied = tonumber(redis.call('get', KEYS[1]))
local recovery = tonumber(redis.call('get', KEYS[2]))
if occupied - recovery >= tonumber(ARGV[1]) then return 0 end
redis.call('incr', KEYS[1])
redis.call('pexpire', KEYS[1], ttl)
redis.call('pexpire', KEYS[2], ttl)
return 1
