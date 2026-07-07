package com.hmdp.service.impl;

import cn.hutool.core.bean.BeanUtil;
import com.hmdp.dto.Result;
import com.hmdp.entity.SeckillVoucher;
import com.hmdp.entity.VoucherOrder;
import com.hmdp.mapper.VoucherOrderMapper;
import com.hmdp.service.ISeckillVoucherService;
import com.hmdp.service.IVoucherOrderService;
import com.baomidou.mybatisplus.extension.service.impl.ServiceImpl;
import com.hmdp.utils.RedisIdWorker;
import com.hmdp.utils.RedisLock;
import com.hmdp.utils.UserHolder;
import org.redisson.api.RLock;
import org.redisson.api.RedissonClient;
import org.springframework.aop.framework.AopContext;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.io.ClassPathResource;
import org.springframework.data.redis.connection.stream.*;
import org.springframework.data.redis.core.RedisCallback;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import javax.annotation.PostConstruct;
import javax.annotation.PreDestroy;
import javax.annotation.Resource;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.concurrent.*;

/**
 * <p>
 *  服务实现类
 * </p>
 *
 * @author 虎哥
 * @since 2021-12-22
 */
@Service
public class VoucherOrderServiceImpl extends ServiceImpl<VoucherOrderMapper, VoucherOrder> implements IVoucherOrderService {

    @Autowired
    private ISeckillVoucherService seckillVoucherService;

    @Autowired
    private RedisIdWorker redisIdWorker;

    @Resource
    private RedissonClient redissonClient;

    @Autowired
    private StringRedisTemplate stringRedisTemplate;

    private static final DefaultRedisScript<Long> SECKILL_SCRIPT;

    private static final String STREAM_KEY = "stream.orders";

    private static final String GROUP_NAME = "g1";

    static {
        SECKILL_SCRIPT = new DefaultRedisScript<>();
        SECKILL_SCRIPT.setLocation(new ClassPathResource("seckill.lua"));
        SECKILL_SCRIPT.setResultType(Long.class);
    }



    //创建阻塞队列
    private BlockingQueue<VoucherOrder> orderTasks = new ArrayBlockingQueue<>(1024 * 1024);

    //创建异步线程池
    private static final ExecutorService SECKILL_ORDER_EXECUTOR = Executors.newSingleThreadExecutor();

    private IVoucherOrderService proxy;

    @PostConstruct
    private void init() {
        createConsumerGroupIfNecessary();
        SECKILL_ORDER_EXECUTOR.submit(new VoucherOrderHandler());
    }

    @PreDestroy
    private void destroy() {
        SECKILL_ORDER_EXECUTOR.shutdown();
        try{
            if(!SECKILL_ORDER_EXECUTOR.awaitTermination(5, TimeUnit.SECONDS))
                log.warn("订单线程池未及时关闭");
        }catch (InterruptedException e){
            Thread.currentThread().interrupt();
        }
    }

    private void createConsumerGroupIfNecessary() {
        try {
            stringRedisTemplate.execute((RedisCallback<Object>) connection -> {
                connection.execute(
                        "XGROUP",
                        "CREATE".getBytes(),
                        STREAM_KEY.getBytes(),
                        GROUP_NAME.getBytes(),
                        "0".getBytes(),
                        "MKSTREAM".getBytes()
                );
                return null;
            });
        } catch (Exception e) {
            if (e.getMessage() == null || !e.getMessage().contains("BUSYGROUP")) {
                throw e;
            }
        }
    }

    private class VoucherOrderHandler implements Runnable {

        @Override
        public void run() {
            while (true) {
                try {
                    // 1.获取消息队列中的订单信息 XREADGROUP GROUP g1 c1 COUNT 1 BLOCK 2000 STREAMS s1 >
                    List<MapRecord<String, Object, Object>> list = stringRedisTemplate.opsForStream().read(
                            //Consumer.from("g1", "c1")
                            //表示：
                            //消费者组：g1
                            //消费者：c1
                            //也就是当前这个后台线程以 g1 组里的 c1 消费者身份去读取消息。
                            Consumer.from("g1", "c1"),
                            //如果现在没有新消息，就最多阻塞等待 2 秒
                            StreamReadOptions.empty().count(1).block(Duration.ofSeconds(2)),
                            //ReadOffset.lastConsumed()
                            //在消费者组模式下，它对应的是：
                            //>
                            //也就是：
                            //读取从未被投递给消费者组的新消息
                            //所以这段代码读取的是新订单消息，不是 pending-list。
                            StreamOffset.create("stream.orders", ReadOffset.lastConsumed())
                    );
                    // 2.判断订单信息是否为空
                    if (list == null || list.isEmpty()) {
                        // 如果为null，说明没有消息，继续下一次循环
                        continue;
                    }
                    // 解析数据
                    MapRecord<String, Object, Object> record = list.get(0);
                    //Map<Object, Object> value = record.getValue();
                    //这个 value 记录的是消息体里的字段和值。
                    //比如：
                    //{
                    //    "id"        -> "1001",
                    //    "userId"    -> "10",
                    //    "voucherId" -> "5"
                    //}
                    //也就是你 Lua 脚本或者 Java 代码往 Stream 里放进去的订单信息。
                    Map<Object, Object> value = record.getValue();
                    VoucherOrder voucherOrder = BeanUtil.fillBeanWithMap(value, new VoucherOrder(), true);
                    // 3.创建订单
                    proxy.createOrder(voucherOrder);
                    // 4.确认消息 XACK
                    stringRedisTemplate.opsForStream().acknowledge("stream.orders", "g1", record.getId());
                } catch (Exception e) {
                    log.error("处理订单异常", e);
                    //处理异常消息
                    handlePendingList();
                }
            }
        }

        private void handlePendingList() {
            while (true) {
                try {
                    // 1.获取pending-list中的订单信息 XREADGROUP GROUP g1 c1 COUNT 1 BLOCK 2000 STREAMS s1 0
                    List<MapRecord<String, Object, Object>> list = stringRedisTemplate.opsForStream().read(
                            Consumer.from("g1", "c1"),
                            StreamReadOptions.empty().count(1),
                            StreamOffset.create("stream.orders", ReadOffset.from("0"))
                    );
                    // 2.判断订单信息是否为空
                    if (list == null || list.isEmpty()) {
                        // 如果为null，说明没有异常消息，结束循环
                        break;
                    }
                    // 解析数据
                    MapRecord<String, Object, Object> record = list.get(0);
                    Map<Object, Object> value = record.getValue();
                    VoucherOrder voucherOrder = BeanUtil.fillBeanWithMap(value, new VoucherOrder(), true);
                    // 3.创建订单
                    proxy.createOrder(voucherOrder);
                    // 4.确认消息 XACK
                    stringRedisTemplate.opsForStream().acknowledge("stream.orders", "g1", record.getId());
                } catch (Exception e) {
                    log.error("处理pendding订单异常", e);
                    try{
                        //万一出现反复处理失败的情况这样可以防止 CPU 和日志爆炸。
                        Thread.sleep(20);
                    }catch(Exception ex){
                        ex.printStackTrace();
                    }
                }
            }
        }
    }

    @Override
    public Result seckillVoucher(Long voucherId) {
        //获取用户
        Long userId = UserHolder.getUser().getId();
        Long voucherOrderId = redisIdWorker.nextId("voucherOrder");
        //执行lua脚本
        Long result = stringRedisTemplate.execute(
                SECKILL_SCRIPT,
                Collections.emptyList(),
                voucherId.toString(),
                userId.toString(),
                voucherOrderId.toString(),
                Long.toString(System.currentTimeMillis())
                );

        //判断返回结果是否为0
        int r = result.intValue();
        if(r != 0){
            switch (r) {
                case 1:
                    return Result.fail("库存不足");
                case 2:
                    return Result.fail("不可重复下单");
                case 3:
                    return Result.fail("活动尚未开始");
                case 4:
                    return Result.fail("活动已结束");
            }
        }

        //TODO 保存阻塞队列
        VoucherOrder voucherOrder = new VoucherOrder();
        voucherOrder.setUserId(userId);

        voucherOrder.setId(voucherOrderId);
        voucherOrder.setCreateTime(LocalDateTime.now());
        voucherOrder.setVoucherId(voucherId);
        //交由请求线程处理
        proxy = (IVoucherOrderService) AopContext.currentProxy();
        orderTasks.add(voucherOrder);
        //返回订单id
        return Result.ok(voucherOrderId);

//        //1.查询优惠券
//        SeckillVoucher seckillVoucher = seckillVoucherService.getById(voucherId);
//        //2.判断秒杀活动是否有效
//        if(seckillVoucher.getBeginTime().isAfter(LocalDateTime.now())){
//            //尚未开始
//            return Result.fail("秒杀活动尚未开始");
//        }
//        else if(seckillVoucher.getEndTime().isBefore(LocalDateTime.now())){
//            //已经结束
//            return Result.fail("秒杀活动已经结束");
//        }
//        //3.判断库存是否足够
//        Integer stock = seckillVoucher.getStock();
//        if(stock < 1){
//            //已经没有库存
//            return Result.fail("秒杀优惠券已售空");
//        }
//        //需要对同一个对象进行加锁，如果只是userId.toString()，在不同的线程中实际上得到的是相同值的不同对象
//        //inter()则是返回常量池中具有该值的对象的唯一引用
//        //悲观锁防止同一用               户多次下单，乐观锁防止不同用户下单冲突
//        //悲观锁必须加载事务的外面，以防锁释放的时候事务还没有提交，其他线程获得锁并修改数据
//        RLock lock = redissonClient.getLock("Lock:order:");
//        Boolean success = lock.tryLock();
//        //在集群模式下当目前用户的锁由于事务过长过期了，如果不对锁的value进行区分，在线程完成事务后有可能会误删别的服务器的锁
//        if(success){
//            //spring的事务注解实际是基于Ioc里的代理对象实现的，如果直接return createOrder(voucherId)的话
//            //实际是this调用的，而不是代理对象，所以需要获取容器里的代理对象
//            IVoucherOrderService proxy = (IVoucherOrderService) AopContext.currentProxy();
//            lock.unlock();
//            return proxy.createOrder(voucherId);
//        }
//
//        return Result.fail("同一用户不可重复下单");

    }

    //加入事务注解，以免中途出现问题
    @Transactional
    public Result createOrder(VoucherOrder voucherOrder) {
        //判断用户是否已经下单过了
            int count = query().eq("voucher_id", voucherOrder.getVoucherId()).eq("user_id",voucherOrder.getUserId()).count();
            if(count > 0){
                return Result.fail("不可重复下单");
            }
            //4.扣减库存
            boolean success = seckillVoucherService.update()
                    .setSql("stock = stock - 1")
                    .eq("voucher_id", voucherOrder.getVoucherId())
                    //把检查条件和扣减操作放到同一条 SQL 里，让数据库保证原子性
                    //数据库在执行一条sql语句的时候会进行加锁，不允许其他线程对同一行数据进行修改
                    //这里没有使用 eq("stock", voucher.getStock())（CAS），
                    // 因为在极高并发下，大量线程同时竞争相同库存值，成功率会极低。stock > 0 是更宽松也更实用的条件。
                    .gt("stock", 0)
                    .update();
            if(!success){
                return Result.fail("秒杀优惠券已售空");
            }
            //5.创建订单
            save(voucherOrder);

            return Result.ok();
    }
}
