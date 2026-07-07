package com.hmdp.service.impl;

import cn.hutool.core.bean.BeanUtil;
import com.baomidou.mybatisplus.extension.conditions.query.LambdaQueryChainWrapper;
import com.hmdp.dto.Result;
import com.hmdp.dto.UserDTO;
import com.hmdp.entity.Follow;
import com.hmdp.mapper.FollowMapper;
import com.hmdp.service.IFollowService;
import com.baomidou.mybatisplus.extension.service.impl.ServiceImpl;
import com.hmdp.utils.RedisConstants;
import com.hmdp.utils.UserHolder;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;

import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * <p>
 *  服务实现类
 * </p>
 *
 * @author 虎哥
 * @since 2021-12-22
 */
@Service
public class FollowServiceImpl extends ServiceImpl<FollowMapper, Follow> implements IFollowService {

    @Autowired
    private FollowMapper followMapper;

    @Autowired
    private StringRedisTemplate stringRedisTemplate;

    @Override
    public Result follow(Long followUserId, Boolean isFollow) {

        //获取当前用户id
        Long userId = UserHolder.getUser().getId();
        //获取用户关注key
        String key = RedisConstants.USER_FOLLOW_KEY + userId;

        //判断是否关注
        if(isFollow){
            //关注了就取关
            followMapper.delete(new LambdaQueryChainWrapper<>(followMapper)
                    .eq(Follow::getFollowUserId,followUserId)
                    .eq(Follow::getUserId,userId));
            //管理redis集合，方便得到互关信息
            stringRedisTemplate.opsForSet().remove(key,followUserId.toString());
        }
        else{
            //没关注就关注
            //构造follow对象
            Follow follow = new Follow();
            follow.setUserId(userId);
            follow.setFollowUserId(followUserId);
            int success = followMapper.insert(follow);
            if(success > 0){
                stringRedisTemplate.opsForSet().add(key,followUserId.toString());
            }
        }
        return Result.ok();
    }

    @Override
    public Result isFollow(Long followUserId) {
        //获取当前用户id
        Long userId = UserHolder.getUser().getId();

        int count = followMapper.selectCount(new LambdaQueryChainWrapper<Follow>(followMapper)
        .eq(Follow::getFollowUserId,followUserId)
                .eq(Follow::getUserId,userId));
        //返回的得是布尔类型
        return Result.ok(count > 0);
    }

    @Override
    public Result followCommons(Long id) {
        //获取当前用户id
        Long userId = UserHolder.getUser().getId();
        String key0 = RedisConstants.USER_FOLLOW_KEY + userId;
        String key1 = RedisConstants.USER_FOLLOW_KEY + id;

        //计算交集
        Set<String> intersection = stringRedisTemplate.opsForSet().intersect(key0,key1);
        List<Long> ids = intersection.stream().map(Long::valueOf).collect(Collectors.toList());
        List<UserDTO> userDTOS = ids.stream()
                .map(user -> {
            return BeanUtil.copyProperties(user,UserDTO.class);
        })
                .collect(Collectors.toList());
        return Result.ok(userDTOS);
    }
}
