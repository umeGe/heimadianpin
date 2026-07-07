package com.hmdp.utils;

import cn.hutool.core.bean.BeanUtil;
import cn.hutool.core.util.StrUtil;
import com.hmdp.dto.UserDTO;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.web.servlet.HandlerInterceptor;

import javax.annotation.Resource;
import javax.servlet.http.HttpServletRequest;
import javax.servlet.http.HttpServletResponse;

import java.util.Map;
import java.util.concurrent.TimeUnit;

import static com.hmdp.utils.RedisConstants.LOGIN_CODE_TTL;
import static com.hmdp.utils.RedisConstants.LOGIN_USER_KEY;

//负责刷新 Token 有效期,优先级最高，Order(0)
public class RefreshTokenInterceptor implements HandlerInterceptor {

    private final StringRedisTemplate stringRedisTemplate;

    public RefreshTokenInterceptor(StringRedisTemplate stringRedisTemplate) {
        this.stringRedisTemplate = stringRedisTemplate;
    }

    public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler) throws Exception {
        //1.获取请求头中的token
        String  token = request.getHeader("authorization");
        if(StrUtil.isBlank(token)){
            //说明用户还没登录，没有他的信息，交给登录拦截器去处理
            return  true;
        }
        // 2. 基于 token 获取 redis 中的用户
        String tokenKey = LOGIN_USER_KEY + token;
        Map userMap = stringRedisTemplate.opsForHash().entries(tokenKey);
        //3.判断Token对应的登录状态是否存在，以防token已经过期或者token非法
        if(userMap == null || userMap.isEmpty()){
            return  true;
        }
        //4.把查询到的Map数据转换成UserDTO
        UserDTO user = BeanUtil.fillBeanWithMap(userMap,new UserDTO(),false);
        //5.把用户信息保存到threadlocal中
        //threadlocal不是为了减少Session数量，
        //也不是为了避免Session同步。
        //而是为了让Service层能够方便获取当前登录用户，
        //避免层层传递HttpServletRequest，
        //同时降低业务代码与Web层的耦合。
        UserHolder.saveUser(user);
        //6.刷新token有效期
        stringRedisTemplate.expire(tokenKey,LOGIN_CODE_TTL, TimeUnit.MINUTES);
        //7.放行
        return  true;
    }

}
