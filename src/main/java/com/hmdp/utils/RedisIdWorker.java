package com.hmdp.utils;

//import jdk.vm.ci.meta.Local;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;

import javax.annotation.Resource;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.regex.Pattern;

@Component
public class RedisIdWorker {
    // 用        LocalDateTime time = LocalDateTime.of(2022,1,1,0,0,0);
    //        long nowSecond = time.toEpochSecond(ZoneOffset.UTC);
    //        把2022-01-01 00:00:00转换成时间戳
    public static final Long BEGIN_TIMESTAMP = LocalDateTime.of(2022,1,1,0,0)
            .atZone(ZoneId.of("Asia/Hong_Kong"))
            .toEpochSecond();

    @Resource
    private StringRedisTemplate stringRedisTemplate;

    public Long nextId(String keyPrefix){
        //序列号由两部分组成，时间戳和自增序列，各自占据16位
        //1，生成时间戳
        Long now = Instant.now().getEpochSecond();
        Long timeStamp = now - BEGIN_TIMESTAMP;

        //2.生成自增序列
        //同一key下的自增序列号的数量是有限制的，所以同一业务可以用日期来分组，既解决了容量问题，又方便管理
        String date = LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyy-MM-dd"));
        Long count = stringRedisTemplate.opsForValue().increment("icr:" + keyPrefix + ":" + date);

        //通过位运算实现序列号的拼接
        return timeStamp << 32 | count;
    }


}
