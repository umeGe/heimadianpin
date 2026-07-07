-- 获取当前锁的值，以免当前线程的锁已经过期，误删别的线程的锁
-- KEYS[1]: 锁的key， ARGV[1]: 当前线程标识
if(redis.call('get',KEYS[1]) == ARGV[1])then
    return redis.call('del',KEYS[1])
end
    return 0