package com.hmdp.service.impl;

import cn.hutool.core.bean.BeanUtil;
import cn.hutool.core.bean.copier.CopyOptions;
import cn.hutool.core.lang.UUID;
import cn.hutool.core.util.RandomUtil;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.service.impl.ServiceImpl;
import com.hmdp.dto.LoginFormDTO;
import com.hmdp.dto.Result;
import com.hmdp.dto.UserDTO;
import com.hmdp.entity.User;
import com.hmdp.mapper.UserMapper;
import com.hmdp.service.IUserService;
import com.hmdp.utils.RedisConstants;
import com.hmdp.utils.RegexUtils;
import com.hmdp.utils.SystemConstants;
import com.hmdp.utils.UserHolder;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.web.format.DateTimeFormatters;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;

import javax.annotation.Resource;
import javax.servlet.http.HttpSession;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.HashMap;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.TimeUnit;

/**
 * <p>
 * 服务实现类
 * </p>
 *
 * @author chu26
 * @since 2025-10-3
 */
@Service
public class UserServiceImpl extends ServiceImpl<UserMapper, User> implements IUserService {

    @Resource
    private StringRedisTemplate stringRedisTemplate;
    @Autowired
    private UserMapper userMapper;

    @Override
    public Result sendCode(String phone, HttpSession session) {
        //1.校验手机号，看是否符合手机号的正则
        if (RegexUtils.isPhoneInvalid(phone)) {
            //2.如果不符合，返回错误信息
            return Result.fail("手机号格式错误！");
        }
        //3.符合生成验证码
        String code = RandomUtil.randomNumbers(6);
        //4.保存验证码到session
        //修改后保存的redis数据库中
        // session.setAttribute("code",code);
        //建议加上业务前缀,在实际业务中，通常会专门定义工具类来定义redis中的一些常量，如key的业务前缀，有效时间等
        stringRedisTemplate.opsForValue().set(RedisConstants.LOGIN_CODE_KEY + phone, code, RedisConstants.LOGIN_CODE_TTL, TimeUnit.MINUTES);

        //5.发送验证码
        /*需要调用第三方的短信平台，比如阿里云的短信平台*/
        log.debug("发送短信验证码成功，验证码：{" + code + "}");
        return Result.ok(code);
    }

    @Override
    public Result login(LoginFormDTO loginForm, HttpSession session) {
        //1.用户提交手机号和验证码
        //2.校验手机号，防止用户发验证码时用一个手机号，登入时又瞎编一个
        String phone = loginForm.getPhone();
        if (RegexUtils.isPhoneInvalid(phone)) {
            //2.如果不符合，返回错误信息
            return Result.fail("手机号格式错误！");
        }
        //3.校验验证码
       /* //从session中获取验证码
        Object cacheCode = session.getAttribute("code");*/
        //修改后从redis中去
        String cacheCode = stringRedisTemplate.opsForValue().get(RedisConstants.LOGIN_CODE_KEY + phone);
        String code = loginForm.getCode();
        if (cacheCode == null || !cacheCode.equals(code)) {
            //4.不一致，报错
            return Result.fail("验证码错误");
        }

        //5.一致，根据手机号查询用户
        LambdaQueryWrapper<User> wrapper = new LambdaQueryWrapper<User>().eq(User::getPhone, loginForm.getPhone());
        User user = query().eq("phone", phone).one();

        if (user == null) {
            //6.不存在，创建新用户并保存
            user = createUserWithPhone(phone);

        }
        //7.保存用户信息到session
        //session.setAttribute("user", BeanUtil.copyProperties(user, UserDTO.class));
        //TODO 修改后保存用户信息到redis

        // 7.1随机生成token
        String token = UUID.randomUUID().toString(true);
        // 7.2User对象转换称Hash存储
        UserDTO userDTO = BeanUtil.copyProperties(user, UserDTO.class);
        Map<String, Object> userMap = BeanUtil.beanToMap(userDTO, new HashMap<>(),
                CopyOptions.create()
                        .setIgnoreNullValue(true)
                        .setFieldValueEditor((fieldName, filedValue) -> filedValue.toString()));
        // 7.3存储
        stringRedisTemplate.opsForHash().putAll(RedisConstants.LOGIN_USER_KEY + token, userMap);
        // 7.4设置token有效期
        // 一般业务中是30min不操作才删除token，这里是30min无论操作与否均退出，如何实现30min分钟只要操作就一直延续登录登入状态呢？
        //通过登入拦截器
        stringRedisTemplate.expire(RedisConstants.LOGIN_USER_KEY + token, RedisConstants.LOGIN_USER_TTL, TimeUnit.MINUTES);

        return Result.ok(token);
    }

    @Override
    public Result sign() {
        //1.获取登入用户
        UserDTO user = UserHolder.getUser();
        //2.获取当前日期
        LocalDateTime now = LocalDateTime.now();
        //3.获取具体签到天
        int day = now.getDayOfMonth() - 1;//bitmap中偏移量是从0到30
        //4.存入redis
        String ketSuffix = now.format(DateTimeFormatter.ofPattern(":yyyyMM"));
        stringRedisTemplate.opsForValue().setBit(RedisConstants.USER_SIGN_KEY + user.getId() + ketSuffix
                , day, true);

        return Result.ok("签到成功");
    }

    @Override
    public Result logOut() {
        stringRedisTemplate.expire(RedisConstants.LOGIN_USER_KEY + UserHolder.getUser().getId(), -1, TimeUnit.MINUTES);
        UserHolder.removeUser();
        return Result.ok("退出成功");
    }

    private User createUserWithPhone(String phone) {
        User user = new User().setPhone(phone).setNickName(SystemConstants.USER_NICK_NAME_PREFIX + RandomUtil.randomString(10));
        save(user);
        return user;
    }
}
