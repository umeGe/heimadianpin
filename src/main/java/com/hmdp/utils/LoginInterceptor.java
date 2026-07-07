package com.hmdp.utils;

import com.hmdp.dto.UserDTO;
import org.springframework.web.servlet.HandlerInterceptor;

import javax.servlet.http.HttpServletRequest;
import javax.servlet.http.HttpServletResponse;
import javax.servlet.http.HttpSession;
import javax.websocket.Session;

public class LoginInterceptor implements HandlerInterceptor {
    //preHandle：在业务处理器处理请求之前被调用。预处理，可以进行编码、安全控制、权限校验等处理；
    //postHandle：在业务处理器处理请求执行完成后，生成视图之前执行。后处理（调用了Service并返回ModelAndView，但未进行页面渲染），有机会修改ModelAndView （这个博主就基本不怎么用了）；
    //afterCompletion：在DispatcherServlet完全处理完请求后被调用，可用于清理资源等。返回处理（已经渲染了页面）；
    public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler) throws Exception {
        //判断目前的用户网页是否是在登录之后进入的，而不是判断这个用户是不是真的存在，因为这里是登录之后才能进入的页面
        //1.判断user是否存在
        if(UserHolder.getUser() == null){
            // 2. 不存在，拦截，设置 401 状态码
            response.setStatus(401);
            return false;
        }
        //3.放行
        return true;
    }

    public void afterCompletion(HttpServletRequest request, HttpServletResponse response, Object handler, Exception ex) throws Exception {
        //请求结束后移除threadlocal，避免内存泄露
        //内存泄露是指程序中已动态分配的堆内存由于某种原因未释放或无法释放，导致系统内存的浪费
        //这里实际是删除threadlocalmap里的记录
        //从ThreadLocalMap
        //├── tl -> UserDTO(张三)
        //变成ThreadLocalMap
        //空
        UserHolder.removeUser();
    }
}
