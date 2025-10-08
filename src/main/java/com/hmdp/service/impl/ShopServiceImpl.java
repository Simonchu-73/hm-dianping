package com.hmdp.service.impl;

import cn.hutool.core.bean.BeanUtil;
import cn.hutool.core.util.BooleanUtil;
import cn.hutool.core.util.StrUtil;
import cn.hutool.json.JSONObject;
import cn.hutool.json.JSONUtil;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.hmdp.dto.Result;
import com.hmdp.entity.Shop;
import com.hmdp.mapper.ShopMapper;
import com.hmdp.service.IShopService;
import com.baomidou.mybatisplus.extension.service.impl.ServiceImpl;
import com.hmdp.utils.RedisConstants;
import com.hmdp.utils.RedisData;
import com.hmdp.utils.SystemConstants;
import org.springframework.data.geo.*;
import org.springframework.data.redis.connection.RedisGeoCommands;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.domain.geo.GeoReference;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import javax.annotation.Resource;
import java.time.LocalDateTime;
import java.util.*;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

/**
 * <p>
 * 服务实现类
 * </p>
 *
 * @author 虎哥
 * @since 2021-12-22
 */
@Service
public class ShopServiceImpl extends ServiceImpl<ShopMapper, Shop> implements IShopService {

    @Resource
    private StringRedisTemplate stringRedisTemplate;

    @Resource
    private ShopMapper shopMapper;

    /**
     * TODO 添加redis缓存
     */
    @Override
    public Result queryById(Long id) {
        //  TODO 缓存穿透解决方案
    /*   Shop shop=queryWithPassThrough(id);
        if(shop==null){
            return Result.fail("404店铺不存在");
        }else {
            return Result.ok(shop);
        }*/
        //TODO 互斥锁解决缓存击穿问题
     /* Shop shop = queryWithMutex(id);
        if (shop == null) {
            return  Result.fail("404店铺不存在");
        }else {
            return Result.ok(shop);
        }*/
        // TODO 逻辑过期解决缓存击穿问题
        Shop shop = queryWithLogicalExpire(id);
        if (shop == null) {
            return Result.fail("404店铺不存在");
        } else {
            return Result.ok(shop);

        }
    }

    //缓存预热
    public void saveShopRedisLogicalExpire(Long id, Long expireSeconds) {
        //1.按照id查询数据库中数据
        Shop shop = getById(id);
        //2.封装逻辑过期时间
        RedisData shopRedis = new RedisData();
        shopRedis.setData(shop);
        shopRedis.setExpireTime(LocalDateTime.now().plusSeconds(expireSeconds));
        //3.写入redis缓存
        System.out.print("缓存重建");
        System.out.println(shopRedis);
        stringRedisTemplate.opsForValue().set(RedisConstants.CACHE_SHOP_KEY + id, JSONUtil.toJsonStr(shopRedis));
    }

    private static final ExecutorService CACHE_REBUILD_EXECUTOR = Executors.newFixedThreadPool(10);

    //TODO 逻辑过期时间解决缓存穿透问题
    private Shop queryWithLogicalExpire(Long id) {
        //1. 查询带有逻辑过期时间的商铺缓存
        String shopRedis = stringRedisTemplate.opsForValue().get(RedisConstants.CACHE_SHOP_KEY + id);
        if (StrUtil.isBlank(shopRedis)) {
            //2.未命中，直接返回空
            return null;
        }
        //3.命中，判断商铺缓存是否过期
        RedisData redisData = JSONUtil.toBean(shopRedis, RedisData.class);
        Shop shop = JSONUtil.toBean((JSONObject) redisData.getData(), Shop.class);
        if (redisData.getExpireTime().isAfter(LocalDateTime.now())) {
            //3.1 未过期，返回最新商铺信息
            return shop;
        }
        //3.2 过期，尝试获取互斥锁
        boolean isLock = tryLock(RedisConstants.LOCK_SHOP_KEY + id);
        //4.判断是否获取成功
        if (!isLock) {
            //4.1获取失败，返回过期商铺信息
            return shop;
        }
        //4.2 获取成功，开启独立线程
        CACHE_REBUILD_EXECUTOR.submit(() -> {
            try {
                //重建缓存
                this.saveShopRedisLogicalExpire(id, 20L);
                Thread.sleep(100);
            } catch (Exception e) {
                throw new RuntimeException(e);
            } finally {
                unlock(RedisConstants.LOCK_SHOP_KEY + id);
            }

        });
        //返回过期数据
        return shop;
    }

    private boolean tryLock(String key) {
        Boolean flag = stringRedisTemplate.opsForValue().setIfAbsent(key, "1", RedisConstants.LOCK_SHOP_TTL, TimeUnit.SECONDS);
        String s = stringRedisTemplate.opsForValue().get(key);
        return BooleanUtil.isTrue(flag);

    }

    private void unlock(String key) {
        stringRedisTemplate.delete(key);
    }

    private Shop queryWithMutex(Long id) {
        //1. 按照id查询商铺具体信息的redis缓存
        String shopRedis = stringRedisTemplate.opsForValue().get(RedisConstants.CACHE_SHOP_KEY + id);
        //2. 是否命中缓存
        if (StrUtil.isNotBlank(shopRedis)) {
            //3. 若命中返回商铺信息
            return JSONUtil.toBean(shopRedis, Shop.class);
        }
        if (shopRedis != null) {
            return null;
        }
        //4. 若未命中，尝试获取互斥锁
        Shop shop = null;
        try {
            boolean isLock = tryLock(RedisConstants.LOCK_SHOP_KEY + id);
            if (!isLock) {
                //6.  获取锁失败，休眠一段时间，再次递归调用

                Thread.sleep(50);

                return queryWithMutex(id);
            }
            //5. 获取锁成功，按照id在数据库中查询商铺信息

            shop = getById(id);
            Thread.sleep(200);
            if (shop == null) {
                stringRedisTemplate.opsForValue().set(RedisConstants.CACHE_SHOP_KEY, "", RedisConstants.CACHE_NULL_TTL, TimeUnit.MINUTES);
                return null;
            }
            //5.1将商铺信息写入缓存
            String shopJson = JSONUtil.toJsonStr(shop);
            stringRedisTemplate.opsForValue().set(RedisConstants.CACHE_SHOP_KEY + id, shopJson, RedisConstants.CACHE_SHOP_TTL, TimeUnit.MINUTES);


        } catch (InterruptedException e) {
            throw new RuntimeException(e);
        } finally {
            //5.2释放锁
            unlock(RedisConstants.LOCK_SHOP_KEY + id);
        }

        //5.3返回数据
        return shop;


    }

    private Shop queryWithPassThrough(Long id) {
        //1.从redis查询商铺缓存
        String shopRedis = stringRedisTemplate.opsForValue().get(RedisConstants.CACHE_SHOP_KEY + id.toString());
        //2.判断是否存在
        if (StrUtil.isNotBlank(shopRedis)) {
            //3.存在，返回商品信息
            Shop shop = JSONUtil.toBean(shopRedis, Shop.class);
            return shop;
        }
        System.out.println(shopRedis);
        //3.1判断是否命中空对象
        if (shopRedis != null) {
            System.out.println(shopRedis);
            return null;
        }

        //4.不存在，从mysql数据库查询商铺信息
        Shop shopFromMySql = shopMapper.selectById(id);
        if (shopFromMySql != null) {
            //5.存在，将商铺信息存入缓存
            stringRedisTemplate.opsForValue().set(RedisConstants.CACHE_SHOP_KEY + id.toString(), JSONUtil.toJsonStr(shopFromMySql));
            //5.1 保证缓存数据库中数据一致性，设置超时时间
            stringRedisTemplate.expire(RedisConstants.CACHE_SHOP_KEY + id, RedisConstants.CACHE_SHOP_TTL, TimeUnit.MINUTES);
            //5.2返回商铺信息
            return shopFromMySql;
        }
        //6不存在返回404
        /*    return Result.fail("404店铺不存在");*/

        // 6.不存在，设置空对象于缓存中解决缓存穿透问题
        stringRedisTemplate.opsForValue().set(RedisConstants.CACHE_SHOP_KEY + id.toString(), "", RedisConstants.CACHE_NULL_TTL, TimeUnit.MINUTES);
        return null;
    }

    @Override
    @Transactional
    public Result updateShop(Shop shop) {
        //TODO  最大限度保证数据一致性，采用旁路缓存策略，具体实现步骤2
        // 更新操作时，先操作数据库，再删除缓存
        if (shop.getId() == null) {
            return Result.fail("店铺id不可为空");
        }
        //对于单体架构项目，实现旁路缓存策略十分容易，直接在本项目中操作数据库更新缓存，若是分布式项目，则需要操作数据库后，通过
        //MQ中间件去通知redis部分，进行删除操作
        //更新数据库
        shopMapper.updateById(shop);
        //删除缓存
        stringRedisTemplate.delete(RedisConstants.CACHE_SHOP_KEY + shop.getId());
        return Result.ok();
    }

    @Override
    public Result queryByShopType(Integer typeId, Integer current, Double x, Double y) {
        //1.判断是否需要根据坐标查询
        if (x == null || y == null) {
            //1.1.不需要按照地理坐标查询，按照数据库查询
            // 根据类型分页查询
            Page<Shop> page = query()
                    .eq("type_id", typeId)
                    .page(new Page<>(current, SystemConstants.DEFAULT_PAGE_SIZE));
            // 返回数据
            return Result.ok(page.getRecords());
        }
        //1.2需要按照地理坐标查询，进入下一步
        //2.计算分页参数
        int from = (current - 1) * SystemConstants.DEFAULT_PAGE_SIZE;
        int end = current * SystemConstants.DEFAULT_PAGE_SIZE;
        //3.查询redis、按照距离由近及远排序、分页。得出距离和店铺id
        // GEOSEARCH key BYLONLAT x y BYRADIUS 10 WITHDISTANCE
        GeoResults<RedisGeoCommands.GeoLocation<String>> results = stringRedisTemplate.opsForGeo().search(
                RedisConstants.SHOP_GEO_KEY + typeId,
                GeoReference.fromCoordinate(x, y),
                new Distance(5000),
                RedisGeoCommands.GeoSearchCommandArgs.newGeoSearchArgs().includeDistance().limit(end)
                //只能返回从第一条到count的这几条数据，若像分页，先查询出来，然后手动分页
        );

        //4.解析出店铺id
        //4.1截取from-end的部分
        if (results == null) {
            return Result.ok(Collections.emptyList());
        }
        List<GeoResult<RedisGeoCommands.GeoLocation<String>>> list = results.getContent();
        if (list.size() <= from) {
            //如果范围内店铺数量小于分页起始偏移量，返回下述内容，以免空指针异常
            return Result.ok(Collections.emptyList());
        }

        List<Long> ids = new ArrayList<>(list.size());
        Map<String,Distance> distanceMap = new HashMap<>(list.size());


        list.stream().skip(from).forEach(result -> {
            //4.2 获取店铺id
            String shopIdStr = result.getContent().getName();
            ids.add(Long.valueOf(shopIdStr));
            //4.3 获取店铺距离自身距离
            distanceMap.put(shopIdStr, result.getDistance());

        });
        //5.根据id查询shop
        String idsStr = StrUtil.join(",", ids);
        List<Shop> shopList = query().in("id", ids).last("ORDER BY FIELD(id," + idsStr + ")").list();
        //设置店铺的到当前位置距离字段（不在数据库中）
        for (Shop shop : shopList) {
            Distance distance = distanceMap.get(shop.getId().toString());
            shop.setDistance(distance.getValue());
        }
        return Result.ok(shopList);



    }
}