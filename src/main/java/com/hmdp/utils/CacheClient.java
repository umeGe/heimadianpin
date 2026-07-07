package com.hmdp.utils;

import cn.hutool.core.util.BooleanUtil;
import cn.hutool.core.util.RandomUtil;
import cn.hutool.core.util.StrUtil;
import cn.hutool.json.JSONUtil;
import com.hmdp.dto.Result;
import com.hmdp.entity.Shop;
import com.hmdp.service.IShopService;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;

import javax.annotation.Resource;
import java.util.concurrent.TimeUnit;

import static com.hmdp.utils.RedisConstants.CACHE_SHOP_KEY;
import static com.hmdp.utils.RedisConstants.CACHE_SHOP_TTL;

@Component
public class CacheClient {
    @Resource
    private StringRedisTemplate stringRedisTemplate;

    @Resource
    private IShopService shopService;

    //这是自定义的锁，在Redis中setIfAbsent是给不存在的key赋值，如果key已经存在，那只会返回false，从而实现互斥锁
    private boolean tryLock(String key){
        //这里的Boolean是基础类型boolean的包装类，如果在上锁期间发生网络错误或者其他问题，有可能会让flag为null
        Boolean flag = stringRedisTemplate.opsForValue().setIfAbsent(key,"1",CACHE_SHOP_TTL, TimeUnit.MINUTES);
        //所以返回的时候不能直接返回flag，而是使用系统提供的工具类里的方法
        return BooleanUtil.isTrue(flag);
    }

    //用删除key来充当释放锁的操作
    private void releaseLock(String key){
        stringRedisTemplate.delete(key);
    }

    private Long getRandomTtl(long baseTime){
        return baseTime + RandomUtil.randomLong(1,10);
    }

    public Result queryById(Long id) {
        //1.得到商户id
        String shopId = CACHE_SHOP_KEY+id;
        //2.从缓存中查找
        String shopJSON = stringRedisTemplate.opsForValue().get(shopId);
        //3.判断缓存是否命中
        if(StrUtil.isNotEmpty(shopJSON)){
            //4.如果存在，就把JSON转对象
            Shop shop = JSONUtil.toBean(shopJSON, Shop.class);
            return Result.ok(shop);
        }
        //5.未命中就根据id查询数据库
        Shop shop = shopService.getById(id);
        //6.判断商户是否存在
        if(shop == null){
            //把错误商户id存储缓存，防止发生穿透，同时设置过期时间，以免以后数据库里录入了对应商户
            stringRedisTemplate.opsForValue().set(shopId,"",CACHE_SHOP_TTL, TimeUnit.MINUTES);
            return Result.fail("商户不存在");
        }
        //7.存在就存入缓存
        shopJSON = JSONUtil.toJsonStr(shop);
        stringRedisTemplate.opsForValue().set(shopId,shopJSON
                //设置随机失效时间，打乱key失效时间，以免发生缓存雪崩
                ,getRandomTtl(CACHE_SHOP_TTL), TimeUnit.MINUTES);
        return Result.ok(shop);
    }

    public Result queryWithMutex(Long id) throws InterruptedException {
        //1.得到商户id
        String shopId = CACHE_SHOP_KEY+id;
        Shop shop = new Shop();
        //2.从缓存中查找
        String shopJSON = stringRedisTemplate.opsForValue().get(shopId);
        //3.判断缓存是否命中
        if(StrUtil.isNotBlank(shopJSON)){
            //4.如果存在，就把JSON转对象
            shop = JSONUtil.toBean(shopJSON, Shop.class);
            return Result.ok(shop);
        }
        //防止穿透
        if(shopJSON != null){
            return Result.fail("商户不存在");
        }
        try {        //5.未命中就申请互斥锁
            boolean mutex = tryLock(shopId);
            if (!mutex) {
                //申请互斥锁失败就休眠之后重试
                Thread.sleep(50);
                return queryWithMutex(id);
            }
            //6.申请成功后查询数据库
            shop = shopService.getById(id);
            //7.判断商户是否存在
            if (shop == null) {
                //把错误商户id存储缓存，防止发生穿透，同时设置过期时间，以免以后数据库里录入了对应商户
                stringRedisTemplate.opsForValue().set(shopId, "", CACHE_SHOP_TTL, TimeUnit.MINUTES);
                return Result.fail("商户不存在");
            }
            //8.存在就存入缓存
            shopJSON = JSONUtil.toJsonStr(shop);
            stringRedisTemplate.opsForValue().set(shopId, shopJSON
                    //设置随机失效时间，打乱key失效时间，以免发生缓存雪崩
                    , getRandomTtl(CACHE_SHOP_TTL), TimeUnit.MINUTES);
        } catch (InterruptedException e) {
            throw new RuntimeException(e);
        }
        //9.释放锁
        releaseLock(shopId);
        return Result.ok(shop);
    }
}
