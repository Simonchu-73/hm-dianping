package com.hmdp.utils;

import cn.hutool.core.lang.UUID;
import cn.hutool.core.util.BooleanUtil;
import org.springframework.core.io.ClassPathResource;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;

import javax.annotation.Resource;
import java.util.Collections;
import java.util.concurrent.TimeUnit;

public class SimpleRedisLock implements ILock {
    private String name;
    @Resource
    private StringRedisTemplate stringRedisTemplate;

    public SimpleRedisLock(StringRedisTemplate redisTemplate, String name) {
        this.stringRedisTemplate = redisTemplate;
        this.name = name;
    }
    private static final String KEY_PREFIX = "lock:";
    private static final String ID_PREFIX = UUID.randomUUID().toString(true) + "-";
    // lua脚本文件预加载
    private static final DefaultRedisScript<Long> UNLOCK_SCRIPT ;
    static {
        UNLOCK_SCRIPT=new DefaultRedisScript<>();
        UNLOCK_SCRIPT.setLocation(new ClassPathResource("unlock.lua"));
        UNLOCK_SCRIPT.setResultType(Long.class);
    }

    @Override
    public boolean tryLock(long timeoutSec) {
        //1.获取线程标识
        String threadId = ID_PREFIX + Thread.currentThread().getId();
        //2.获取锁
        Boolean b = stringRedisTemplate.opsForValue().setIfAbsent(KEY_PREFIX + name, threadId, timeoutSec, TimeUnit.SECONDS);
        //Boolean是封装类，返回值是boolean，在返回时会进行自动拆箱，未避免空指针异常，建议用hutool工具包下的BooleanUtil
        return BooleanUtil.isTrue(b);

    }



    @Override
    public void unlock() {
        //TODO 基于lua脚本完成分布式锁的原子性问题——判断锁是否是自己的和删除锁操作一体化
        String threadId = ID_PREFIX + Thread.currentThread().getId();
        //Collections.singletonList(Object o)创建单元素集合
        stringRedisTemplate.execute(UNLOCK_SCRIPT, Collections.singletonList(KEY_PREFIX+name),threadId);


    }
}
