package com.hmdp.utils;

import cn.hutool.core.bean.BeanUtil;
import cn.hutool.core.util.StrUtil;
import com.hmdp.dto.UserDTO;
import com.hmdp.entity.User;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.web.servlet.HandlerInterceptor;

import javax.servlet.http.HttpServletRequest;
import javax.servlet.http.HttpServletResponse;
import javax.servlet.http.HttpSession;
import java.util.Map;
import java.util.concurrent.TimeUnit;

public class LoginInterceptor implements HandlerInterceptor {
    //拦截器生效需要在实现WebMvcConfigurer接口的webmvc配置类中进行注册

    //自己创建的类，没有加入Spring容器中，无法进行依赖注入，不可以用@Resource注解和@Autowire注解
    private StringRedisTemplate stringRedisTemplate;

    public LoginInterceptor(StringRedisTemplate stringRedisTemplate) {
        this.stringRedisTemplate = stringRedisTemplate;
    }
    @Override
    public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler) throws Exception {

        //1.判断threadLocal中是否又登入信息
        UserDTO user = UserHolder.getUser();
        //2.如果没有，没登入拦截
        if(user==null){
            response.setStatus(401);
            return false;
        }
        return true;
    }

    // TODO 用户数据存储在redis中，单拦截器版，操作无需登录验证的界面不会刷新token有效期，不合理
   /* @Override
    public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler) throws Exception {

        //TODO 1.获取请求头中用户登入信息token,通过前端得知
        String token = request.getHeader("authorization");
        //TODO 2.判断用户是否存在
        if (StrUtil.isBlank(token)) {
            //TODO 3.为空，为登入，拦截
            response.setStatus(401);
            return false;
        }

        //TODO 4.基于TOKEN获取redis中用户
        Map<Object, Object> userMap = stringRedisTemplate.opsForHash().entries(RedisConstants.LOGIN_USER_KEY + token);
        UserDTO userDTO = BeanUtil.fillBeanWithMap(userMap, new UserDTO(), false);

        //5.存在保存用户信息的ThreadLocal
            UserHolder.saveUser(userDTO);
        //6.刷新token有效期
        stringRedisTemplate.expire(RedisConstants.LOGIN_USER_KEY+token,RedisConstants.LOGIN_USER_TTL, TimeUnit.MINUTES);
        //7.放行
        return true;
    }*/
    // TODO 未使用redis版本代码，用户信息在session中
 /*   @Override
    public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler) throws Exception {
        //TODO 1.获取session
        HttpSession session = request.getSession();

        //TODO 2.获取session中的用户
        UserDTO user = (UserDTO) session.getAttribute("user");

        //TODO 3.判断用户是否存在
       if (user == null) {
            //TODO 4.不存在，拦截,返回401
            response.setStatus(401);
            return false;
        }
        //5.存在保存用户信息的ThreadLocal
        UserHolder.saveUser( user);
        //6.放行
        return true;
    }*/


}
