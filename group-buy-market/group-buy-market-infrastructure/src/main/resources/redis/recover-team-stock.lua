-- KEYS: occupied counter, recovery counter, idempotency marker
-- ARGV: marker ttl milliseconds
if redis.call('exists', KEYS[3]) == 1 then return 0 end
-- Do not resurrect expired counters: the next reservation reloads the DB baseline.
local ttl = redis.call('pttl', KEYS[1])
if ttl > 0 and redis.call('exists', KEYS[2]) == 1 then
    redis.call('incr', KEYS[2])
    redis.call('pexpire', KEYS[2], ttl)
end
redis.call('set', KEYS[3], '1', 'PX', ARGV[1])
return 1
