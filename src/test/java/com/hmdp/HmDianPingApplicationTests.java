package com.hmdp;

import com.hmdp.entity.Shop;
import com.hmdp.service.IShopService;
import com.hmdp.service.impl.ShopServiceImpl;
import com.hmdp.utils.RedisConstants;
import com.hmdp.utils.RedisIdWorker;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.data.geo.Point;
import org.springframework.data.redis.connection.RedisGeoCommands;
import org.springframework.data.redis.core.StringRedisTemplate;

import javax.annotation.Resource;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.stream.Collectors;

@SpringBootTest
class HmDianPingApplicationTests {
    @Resource
    private ShopServiceImpl shopService;
    @Resource
    private RedisIdWorker redisIdWorker;
    @Resource
    private StringRedisTemplate stringRedisTemplate;

    private static final ExecutorService es= Executors.newFixedThreadPool(10);
   /*缓存热点key到redis，并设置逻辑过期时间，预防缓存击穿*/
    @Test
    void saveShopRedisWithLogicalExpire() {
        shopService.saveShopRedisLogicalExpire(1L, 20L);
        shopService.saveShopRedisLogicalExpire(2L, 20L);
        shopService.saveShopRedisLogicalExpire(3L, 20L);
        shopService.saveShopRedisLogicalExpire(4L, 20L);
        shopService.saveShopRedisLogicalExpire(5L, 20L);
        shopService.saveShopRedisLogicalExpire(6L, 20L);
        shopService.saveShopRedisLogicalExpire(7L, 20L);
        shopService.saveShopRedisLogicalExpire(8L, 20L);
        shopService.saveShopRedisLogicalExpire(9L, 20L);
        shopService.saveShopRedisLogicalExpire(10L, 20L);
        shopService.saveShopRedisLogicalExpire(11L, 20L);
        shopService.saveShopRedisLogicalExpire(12L, 20L);
        shopService.saveShopRedisLogicalExpire(13L, 20L);
        shopService.saveShopRedisLogicalExpire(14L, 20L);
    }
    /*将店铺GEO信息导入redis*/
    @Test
    void loadShopGro(){
        //1.查询店铺信息
        List<Shop> list = shopService.list();
        //2.将店铺信息按照typeId分组
        Map<Long, List<Shop>> map = list.stream().collect(Collectors.groupingBy(Shop::getTypeId));
        //3.分批写入redis中
        Set<Map.Entry<Long, List<Shop>>> entries = map.entrySet();
        for (Map.Entry<Long, List<Shop>> entry : entries) {
            //3.1获取店铺类型id，转化为redis中存储同一类型商铺GEO信息的key
            Long typeId = entry.getKey();
            String key="shop:geo:"+typeId;
            //3.2添加商铺的Geo信息到redis
            List<Shop> shops = entry.getValue();
            List<RedisGeoCommands.GeoLocation<String>> locations=new ArrayList<>(shops.size());
            for (Shop shop : shops) {
                locations.add(new RedisGeoCommands.GeoLocation<>(shop.getId().toString(),new Point(shop.getX(),shop.getY())));
            }
            stringRedisTemplate.opsForGeo().add(key,locations);
        }

    }

    @Test
    void getTimeStamp() {

        LocalDateTime standard = LocalDateTime.parse("2025-09-09 00:00:00", DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss"));
        long nowSecond = standard.toEpochSecond(ZoneOffset.UTC);
        System.out.println(nowSecond);
    }

    @Test
    void getRedisId() throws InterruptedException {
        CountDownLatch countDownLatch = new CountDownLatch(300);

        Runnable task = () -> {
            for (int i = 0; i < 100; i++) {
                long order = redisIdWorker.nextId("order");
                System.out.println("ID=" + order);
            }
           countDownLatch.countDown();
        };
        long begin = System.currentTimeMillis();
        for (int i = 0; i < 300; i++) {
            es.submit(task);
        }
        countDownLatch.await();
        long end = System.currentTimeMillis();
        System.out.println(end - begin);

    }


}