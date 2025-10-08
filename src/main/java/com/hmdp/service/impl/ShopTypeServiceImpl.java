package com.hmdp.service.impl;

import cn.hutool.core.util.StrUtil;
import cn.hutool.json.JSONUtil;
import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.hmdp.dto.Result;
import com.hmdp.entity.ShopType;
import com.hmdp.mapper.ShopTypeMapper;
import com.hmdp.service.IShopTypeService;
import com.baomidou.mybatisplus.extension.service.impl.ServiceImpl;
import com.hmdp.utils.RedisConstants;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;

import javax.annotation.Resource;
import java.util.List;
import java.util.Set;

/**
 * <p>
 *  服务实现类
 * </p>
 *
 * @author 虎哥
 * @since 2021-12-22
 */
@Service
public class ShopTypeServiceImpl extends ServiceImpl<ShopTypeMapper, ShopType> implements IShopTypeService {

    @Resource
    StringRedisTemplate stringRedisTemplate;
    @Resource
    ShopTypeMapper shopTypeMapper;
    @Override
    public Result queryTypeList() {
        //1. 在redis查询店铺类型信息
        String shopTypeJson = stringRedisTemplate.opsForValue().get(RedisConstants.CACHE_SHOP_TYPE);
        //2.判断是否存在
        if (StrUtil.isNotBlank(shopTypeJson)) {
            //3.存在，直接返回结果
            return Result.ok(JSONUtil.toList(shopTypeJson, ShopType.class));
        }

        //4.不存在，到数据库中去查询
        List<ShopType> shopTypes = shopTypeMapper.selectList(new QueryWrapper<>());
        //5.存在，将数据库中店铺类型信息添加的到redis缓存中
        if (shopTypes.size() > 0) {
            stringRedisTemplate.opsForValue().set(RedisConstants.CACHE_SHOP_TYPE, JSONUtil.toJsonStr(shopTypes));
            //5.1 返回店铺类型
            return Result.ok(shopTypes);
        }

        //6.不存在，返回404
        return Result.fail("404店铺类型不存在");
    }
}
