package com.hmdp.service.impl;

import cn.hutool.core.bean.BeanUtil;
import cn.hutool.core.bean.copier.CopyOptions;
import cn.hutool.core.util.RandomUtil;
import cn.hutool.core.util.StrUtil;
import com.baomidou.mybatisplus.extension.service.impl.ServiceImpl;
import com.hmdp.dto.LoginFormDTO;
import com.hmdp.dto.Result;
import com.hmdp.dto.UserDTO;
import com.hmdp.entity.User;
import com.hmdp.mapper.UserMapper;
import com.hmdp.service.IUserService;
import com.hmdp.utils.RegexPatterns;
import com.hmdp.utils.RegexUtils;
import com.hmdp.utils.UserHolder;
import org.redisson.RedissonLock;
import org.redisson.api.RLock;
import org.redisson.api.RedissonClient;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.redis.connection.BitFieldSubCommands;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;
import org.springframework.web.bind.annotation.RequestParam;

import javax.annotation.Resource;
import javax.servlet.http.HttpSession;

import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

import static com.hmdp.utils.RedisConstants.*;

/**
 * <p>
 * 服务实现类
 * </p>
 *
 * @author 虎哥
 * @since 2021-12-22
 */
@Service
public class UserServiceImpl extends ServiceImpl<UserMapper, User> implements IUserService {
    @Resource
    private StringRedisTemplate stringRedisTemplate;

    @Resource
    private IUserService userService;

    @Resource
    private RedissonClient redissonClient;

    @Override
    public Result sendCode(@RequestParam("phone") String phone, HttpSession session) {
        //1.校验手机号格式
        //2.如果不符合就返回错误信息
        if(RegexUtils.isPhoneInvalid(phone)) {
            return Result.fail("格式错误");
        }
        //3.符合就生成验证码
        String randomUtil = RandomUtil.randomNumbers(6);
        //4.在session中保存验证码
        session.setAttribute("code", randomUtil);
        stringRedisTemplate.opsForValue().set(LOGIN_CODE_KEY + phone,randomUtil,1, TimeUnit.MINUTES);
        //5.发生验证码，返回ok
        //这里没有真正实现发送验证码功能，只是在后端控制台中打印验证码
        log.debug("验证码发送成果,"+randomUtil);
        return Result.ok();
    }

    @Override
    public Result login(LoginFormDTO loginForm, HttpSession session) {
        //1.查看手机号
        String phone = loginForm.getPhone();
        //2.校验验证码
        String code = stringRedisTemplate.opsForValue().get(LOGIN_CODE_KEY + phone);
//        String code = session.getAttribute("code").toString();
        if(code == null|| !code.equals(loginForm.getCode())) {
            return Result.fail("验证码错误");
        }
        //3.查找用户手机号
        //query是mybatis-plus的条件构造器
        User user = query().eq("phone", phone).one();
        if(user == null) {
            //4.如果用户不存在就创建账号
            user = createUserWithPhone(phone);
            userService.save(user);
        }
        //5.生成随机token
        String token = UUID.randomUUID().toString();
        //6.将User对象转为HashMap存储
        UserDTO userDTO = BeanUtil.copyProperties(user, UserDTO.class);
        Map userMap = BeanUtil.beanToMap(userDTO,new HashMap<>(), CopyOptions.create()
                //忽略空值
                .setIgnoreNullValue(true)
                //确保所有的值都是string类型，因为Redis Hash只能保存String类型的数据
                //遍历UserDTO所有属性
                //id=1L
                //↓
                //转成 "1"
                //nickName=张三
                //↓
                //转成 "张三"
                //最终生成Map<String,String>
                //内部可以视作Map<String,Object> map = new HashMap<>();
                //
                //for(每个属性 field){
                //
                //    String fieldName = field.getName();
                //
                //    Object fieldValue = field.get(bean);
                //
                //    // 调用你传进来的编辑器
                //    fieldValue = editor.edit(
                //            fieldName,
                //            fieldValue
                //    );
                //
                //    map.put(fieldName, fieldValue);
                //}
                .setFieldValueEditor((fieldName, fieldValue) -> fieldValue.toString())
        );
//        // 5. 保存用户信息到 session (关键步骤)
//        session.setAttribute("user", BeanUtil.copyProperties(user, UserDTO.class));
        //6.把用户信息存储到Redis中
        String tokenkey = LOGIN_USER_KEY+token;
        stringRedisTemplate.opsForHash().putAll(tokenkey, userMap);
        //7.设置token有效期
        stringRedisTemplate.expire(tokenkey,LOGIN_CODE_TTL, TimeUnit.MINUTES);
        //返回token，让前端保存
        return Result.ok(token);
    }

    public User createUserWithPhone(String phone) {
        User user = new User();
        user.setId(RandomUtil.randomLong(6));
        user.setCreateTime(LocalDateTime.now());
        user.setNickName(phone+ StrUtil.toString(RandomUtil.randomNumbers(6)));
        user.setPhone(phone);
        return user;
    }

    @Override
    public Result sign() {
        //获取用户id
        Long userId = UserHolder.getUser().getId();
        //获取目前月份
        LocalDateTime now = LocalDateTime.now();
        String month = now.format(DateTimeFormatter.ofPattern("yyyyMM"));
        //拼接签到key
        String key = USER_SIGN_KEY + userId + month;
        //获取目前为月份中的第几天
        int day = now.getDayOfMonth();

        stringRedisTemplate.opsForValue().setBit(key,day-1,true);

        return Result.ok();

    }

    @Override
    public Result signCount() {
        //获取用户id
        Long userId = UserHolder.getUser().getId();
        //获取目前月份
        LocalDateTime now = LocalDateTime.now();
        String month = now.format(DateTimeFormatter.ofPattern("yyyyMM"));
        //拼接签到key
        String key = USER_SIGN_KEY + userId + month;
        //获取目前为月份中的第几天
        int day = now.getDayOfMonth();

        //BITFIELD sign:5:202203 GET u14 0
        //因为后面可以跟多个get，所以返回值统一为list
        List<Long> result = stringRedisTemplate.opsForValue().bitField(
                key,
                //创建一个子命令构建器
                BitFieldSubCommands.create()
                        //获取长度为day的无符号整数
                        //  添加一个 GET 操作，并指定读取的数据类型为：
                        //  u[day]
                        .get(BitFieldSubCommands.BitFieldType.unsigned(day))
                        //从第0位开始
                        .valueAt(0)
        );
        //取出第一个也是唯一的数据
        Long num = result.get(0);
        int count = 0;
        //用与操作实现连续计数
        while (true){
            //说明不再连续了
            if((num & 1) == 0)
                break;
            count++;
            num = num >> 1;
        }
        return  Result.ok(count);
    }
}
