package com.hmdp.utils;

import cn.hutool.core.util.BooleanUtil;
import org.springframework.core.io.ClassPathResource;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.stereotype.Component;

import javax.annotation.Resource;
import java.util.Collections;
import java.util.UUID;
import java.util.concurrent.TimeUnit;


public class RedisLock {
    @Resource
    private StringRedisTemplate stringRedisTemplate;

    private final String LOCK_KEY;
    //同一个jvm的线程的UUID相同
    private static final String Id_Prefix = UUID.randomUUID().toString()+"_";
    private static final DefaultRedisScript<Long> UNLOCK_SCRIPT;
    private static final DefaultRedisScript<Long> SECKILL_SCRIPT;

    static {
        UNLOCK_SCRIPT = new DefaultRedisScript<>();
        UNLOCK_SCRIPT.setLocation(new ClassPathResource("unlock.lua"));
        UNLOCK_SCRIPT.setResultType(Long.class);

        SECKILL_SCRIPT = new DefaultRedisScript<>();
        SECKILL_SCRIPT.setLocation(new ClassPathResource("seckill.lua"));
        SECKILL_SCRIPT.setResultType(Long.class);
    }

    public RedisLock(String name) {
        LOCK_KEY = "lock:order:"+ name;
    }

    public boolean tryLock(){
        String threadId = String.valueOf(Thread.currentThread().getId());
        Boolean success = stringRedisTemplate.opsForValue().setIfAbsent(LOCK_KEY,Id_Prefix+threadId,1L, TimeUnit.MINUTES);
        return BooleanUtil.isTrue(success);
    }
    public void unlock(){
        //使用这种方式去解锁已经有可能会误删，因为它没有原子性，在判断完执行删除锁之前jvm会阻塞线程
        //获取当前锁的值，以免当前线程的锁已经过期，误删别的线程的锁
//        String currentId = stringRedisTemplate.opsForValue().get(LOCK_KEY);
//        //判断和当前线程记录的值是否一致
//        if(currentId == Id_Prefix){
//            stringRedisTemplate.delete(LOCK_KEY);
//        }
        //调用lua脚本
        stringRedisTemplate.execute(UNLOCK_SCRIPT,
                Collections.singletonList(LOCK_KEY),
                Id_Prefix+Thread.currentThread().getId());
    }


}
