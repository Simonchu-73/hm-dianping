package com.hmdp.service.impl;


import cn.hutool.core.bean.BeanUtil;
import cn.hutool.core.lang.UUID;
import com.hmdp.dto.Result;
import com.hmdp.entity.VoucherOrder;
import com.hmdp.mapper.VoucherOrderMapper;
import com.hmdp.service.ISeckillVoucherService;
import com.hmdp.service.IVoucherOrderService;
import com.baomidou.mybatisplus.extension.service.impl.ServiceImpl;
import com.hmdp.utils.RedisConstants;
import com.hmdp.utils.RedisIdWorker;
import com.hmdp.utils.UserHolder;
import org.redisson.api.RLock;
import org.redisson.api.RedissonClient;
import org.springframework.aop.framework.AopContext;
import org.springframework.data.redis.connection.stream.*;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.stereotype.Service;
import org.springframework.core.io.ClassPathResource;
import org.springframework.transaction.annotation.Transactional;

import javax.annotation.PostConstruct;
import javax.annotation.Resource;
import java.time.Duration;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;


/**
 * <p>
 * 服务实现类
 * </p>
 *
 * @author 虎哥
 * @since 2021-12-22
 */
@Service
public class VoucherOrderServiceImpl extends ServiceImpl<VoucherOrderMapper, VoucherOrder> implements IVoucherOrderService {
    @Resource
    private RedisIdWorker redisIdWorker;
    @Resource
    private ISeckillVoucherService seckillVoucherService;
    @Resource
    private IVoucherOrderService voucherOrderService;
    @Resource
    private StringRedisTemplate stringRedisTemplate;
    @Resource
    private RedissonClient redissonClient;


    //VERSION 2.0 异步执行 购买资格查询的lua脚本预加载
    private static final String KEY_PREFIX = "lock:";
    private static final String ID_PREFIX = UUID.randomUUID().toString(true) + "-";
    // lua脚本文件预加载
    private static final DefaultRedisScript<Long> SECKILL_SCRIPT;
    static {
        SECKILL_SCRIPT =new DefaultRedisScript<>();
        SECKILL_SCRIPT.setLocation(new ClassPathResource("seckill.lua"));
        SECKILL_SCRIPT.setResultType(Long.class);
    }

    //异步处理线程池
    private static final ExecutorService SECKILL_ORDER_EXECUTOR = Executors.newSingleThreadExecutor();

    private IVoucherOrderService proxy;
    /*VERSION 2.0
       2.0版本下，判断是否具有购买资格与一人一单下单是异步执行
       * */
    private BlockingQueue<VoucherOrder> orderTasks =new ArrayBlockingQueue<>(1024 * 1024);
    @Override
    public Result seckillVoucher(Long voucherId) {
        //获取用户信息
        Long userId = UserHolder.getUser().getId();
        //为最终插入数据库的订单生成订单id
        long orderId = redisIdWorker.nextId("order");
        //1.执行lua脚本，判断用户是否具有购买资格
        Long result = stringRedisTemplate.execute(SECKILL_SCRIPT, Collections.emptyList(), String.valueOf(voucherId)
                , String.valueOf(userId), String.valueOf(orderId));
        int r = result.intValue();
        if(r!=0){
            return Result.fail(r==1?"优惠券库存不足":"一人只能下一单");
        }
        //VERSION 2.1 java原生阻塞队列形式 异步开启下单操作
        /*//2.将订单信息插入阻塞队列
        VoucherOrder voucherOrder = new VoucherOrder();
        voucherOrder.setUserId(userId);
        voucherOrder.setVoucherId(voucherId);
        voucherOrder.setId(orderId);
        orderTasks.add(voucherOrder);
        //3.获取代理对象
        proxy=(IVoucherOrderService) AopContext.currentProxy();
        //4.异步开启下单操作，不在此方法中*/

        //VERSION 2.2 Redis Stream消息队列的方式，开启异步下单操作
        //返回订单id
        return Result.ok(orderId);

    }

    @Transactional
    @Override
    public void createVoucherOrder(VoucherOrder voucherOrder) {
        Long userId = voucherOrder.getUserId();//无法通过threadlocal获取用户信息，也无法获取代理对象，线程隔离
        // 4.1查询订单
        int count = query().eq("user_id", userId).eq("voucher_id", voucherOrder.getVoucherId()).count();
        // 4.2判断是否存在
        if (count > 0) {
            // 用户已经购买过了
            log.error("用户已经购买过了");
            return ;
        }

        // 4.3扣减库存
        boolean success = seckillVoucherService.update()
                .setSql("stock = stock - 1") // set stock = stock - 1
                .eq("voucher_id", voucherOrder.getVoucherId()).gt("stock", 0) // where id = ? and stock > 0
                .update();
        if (!success) {
            // 扣减失败
            log.error("库存不足");
            return ;
        }
        save(voucherOrder);
    }

    private  void handleVoucherOrder(VoucherOrder voucherOrder) {
        //对异步调用的方法加锁
        Long userId = voucherOrder.getUserId();
        RLock lock = redissonClient.getLock(RedisConstants.LOCK_ORDER_KEY + userId);
        boolean isLock = lock.tryLock();
        if (!isLock) {
            log.error("不允许重复下单");
            return ;
        }
        //调用方法
        try {
            proxy.createVoucherOrder(voucherOrder);
        } finally {
            lock.unlock();
        }
    }

    @PostConstruct
    //在类初始化之后执行，因为当这个类初始化好了之后，随时都是有可能要执行的
    private void init() {
        SECKILL_ORDER_EXECUTOR.submit(new VoucherOrderHandler());
    }
    //VERSION 2版本中 异步调用创建订单的线程类
    private class VoucherOrderHandler implements Runnable {

        @Override
        public void run() {
            while (true) {

                try {
                    //VERSION 2.0 阻塞队列获取订单中信息
                   /* //4.1 从阻塞队列中获取订单信息
                    VoucherOrder voucherOrder = orderTasks.take();
                    //4.2下单
                    handleVoucherOrder(voucherOrder);*/
                    //VERSION 2.1 Stream消息队列获取订单信息
                        // 4.1.获取消息队列中的订单信息 XREADGROUP GROUP g1 c1 COUNT 1 BLOCK 2000 STREAMS s1 >
                    List<MapRecord<String, Object, Object>> list = stringRedisTemplate.opsForStream().read(
                            Consumer.from("g1", "c1"),
                            StreamReadOptions.empty().count(1).block(Duration.ofSeconds(2)),
                            StreamOffset.create("stream.orders", ReadOffset.lastConsumed())
                    );
                    //4.2 判断订单信息是否为空
                        if(list==null||list.isEmpty()){
                            //为空，进入下一次循环
                            continue;
                        }
                    //4.3 不为空，解析数据
                    MapRecord<String, Object, Object> record = list.get(0);
                    Map<Object, Object> value = record.getValue();
                    VoucherOrder voucherOrder = BeanUtil.fillBeanWithMap(value, new VoucherOrder(), true);
                    //4.4 创建订单
                    createVoucherOrder(voucherOrder);
                    //4.5 确认消息送达
                    stringRedisTemplate.opsForStream().acknowledge("s1","g1",record.getId());

                } catch (Exception e) {
                    log.error("处理订单异常",e);
                    handlePendingList();
                }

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
                        StreamOffset.create("stream.orders",  ReadOffset.from("0"))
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
                createVoucherOrder(voucherOrder);
                // 4.确认消息 XACK
                stringRedisTemplate.opsForStream().acknowledge("s1", "g1", record.getId());
            } catch (Exception e) {
                log.error("处理pendding订单异常", e);
                try{
                    Thread.sleep(20);
                }catch(Exception es){
                    es.printStackTrace();
                }
            }
        }
    }


    /*VERSION 1.0
    1.0版本下，判断是否具有购买资格与一人一单下单顺序执行
    * */
  /*  @Override
    public Result seckillVoucher(Long voucherId) {
        //1.查询优惠券信息
        SeckillVoucher seckillVoucher = seckillVoucherService.getById(voucherId);
        //2.判断秒杀是否已经结束
        if (LocalDateTime.now().isAfter(seckillVoucher.getEndTime())) {
            //2.1 已经结束，返回异常信息
            return Result.fail("秒杀活动已结束");
        }
        //2.2 未结束执行下一步
        //3.判断秒杀是否已经开始
        if (LocalDateTime.now().isBefore(seckillVoucher.getBeginTime())) {
            //3.1 未开始，返回异常信息
            return Result.fail("秒杀活动未开始");
        }
        //3.2 一开始执行下一步
        //4.判断秒杀券库存是否充足
        Integer stock = seckillVoucher.getStock();
        if (stock < 1) {
            //4.1 否，返回异常信息
            return Result.fail("特价券已售罄");
        }
        //4.2 是，进入下一步
        //VERSION 1.1 非集群环境下，一人一单秒杀券功能实现
        *//*
          //为保证Spring中事务不失效，获取代理对象,调用对应方法
        Long userId = UserHolder.getUser().getId();
        synchronized (userId.toString().intern()) {
            IVoucherOrderService proxy=(IVoucherOrderService) AopContext.currentProxy();
            return proxy.createVoucherOrder(voucherId);
        }*//*
        *//*VERSION 1.2 集群环境下一人一单功能实现 --redis分布式锁自定义的
                并且通过lua脚本解决了原子性问题
         *//*
       *//* Long userId = UserHolder.getUser().getId();
        SimpleRedisLock lock = new SimpleRedisLock(stringRedisTemplate, "order:" + userId);
        boolean b = lock.tryLock(1200);
        if (!b) {
            // 获取锁失败
            return Result.fail("一人只允许下一单");
        }
        try {
            IVoucherOrderService proxy=(IVoucherOrderService) AopContext.currentProxy();
            return proxy.createVoucherOrder(voucherId);
        } finally {
            lock.unlock();
        }
*//*
        //VERSION 1.3 集群环境下一人一单功能实现 --redisson分布式锁
        Long userId = UserHolder.getUser().getId();
        RLock lock = redissonClient.getLock(RedisConstants.LOCK_ORDER_KEY + userId);
        boolean success = lock.tryLock();
        if (!success) {
            return Result.fail("一人只能买一单");
        }
        try {
            IVoucherOrderService proxy=(IVoucherOrderService) AopContext.currentProxy();
            return proxy.createVoucherOrder(voucherId);
        } finally {
            lock.unlock();
        }

    }
*/

   /* @Transactional
    public Result createVoucherOrder(Long voucherId) {
        //5.判断订单是否存在(实现一人一单功能)
        int count = voucherOrderService.query().eq("voucher_id", voucherId).
                eq("user_id", UserHolder.getUser().getId()).count();
        if (count > 0) {
            //5.1 存在，不能再抢购了
            return Result.fail("你已经购买过一次！");
        }
        //5.2 不存在，扣减库存
        boolean b = seckillVoucherService.update()
                .setSql("stock= stock -1")
                .eq("voucher_id", voucherId)
                .gt("stock", 0)
                .update();
        if (!b) {
            return Result.fail("特价券已售罄");
        }
        //5.创建订单
        VoucherOrder voucherOrder = new VoucherOrder();
        voucherOrder.setId(redisIdWorker.nextId("order"));
        voucherOrder.setVoucherId(voucherId);
        voucherOrder.setUserId(UserHolder.getUser().getId());
        save(voucherOrder);
        //6.返回订单id
        return Result.ok(voucherOrder.getId());
    }*/

}
