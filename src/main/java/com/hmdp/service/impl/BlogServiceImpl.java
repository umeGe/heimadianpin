package com.hmdp.service.impl;

import cn.hutool.core.bean.BeanUtil;
import cn.hutool.core.util.StrUtil;
import com.hmdp.dto.Result;
import com.hmdp.dto.ScrollResult;
import com.hmdp.dto.UserDTO;
import com.hmdp.entity.Blog;
import com.hmdp.entity.User;
import com.hmdp.mapper.BlogMapper;
import com.hmdp.service.IBlogService;
import com.baomidou.mybatisplus.extension.service.impl.ServiceImpl;
import com.hmdp.service.IUserService;
import com.hmdp.utils.RedisConstants;
import com.hmdp.utils.UserHolder;
import jodd.util.StringUtil;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ZSetOperations;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

import static com.hmdp.utils.RedisConstants.BLOG_LIKED_KEY;
import static com.hmdp.utils.RedisConstants.FEED_KEY;

/**
 * <p>
 *  服务实现类
 * </p>
 *
 * @author 虎哥
 * @since 2021-12-22
 */
@Service
public class BlogServiceImpl extends ServiceImpl<BlogMapper, Blog> implements IBlogService {

    @Autowired
    private BlogMapper blogMapper;

    @Autowired
    private IUserService userService;

    @Autowired
    private StringRedisTemplate stringRedisTemplate;

    @Override
    public Result queryBlogById(String id) {
        Blog blog = blogMapper.selectById(id);
        if(blog == null){
            return Result.fail("博客不存在");
        }
        //从数据库中查到的blog信息不全，还差用户信息
        queryBlogUser(blog);

        return Result.ok(blog);
    }

    @Override
    public void likeBlog(Long id) {
        //获取存储在redis中的博客key
        String key = BLOG_LIKED_KEY + id;
        //获取当前用户id
        Long userId = UserHolder.getUser().getId();
        Double score = stringRedisTemplate.opsForZSet().score(key,userId.toString());
        //用户点赞过了
        if(score != null){
            this.update().setSql("like = like - 1").eq("id", id).update();
            stringRedisTemplate.opsForZSet().remove(key,userId.toString());
        }
        else {
            //用户没点赞过
            Boolean success = this.update().setSql("like = like + 1").eq("id", id).update();
            if(success){
                //用当前时间戳作为分数
                stringRedisTemplate.opsForZSet().add(key,userId.toString(), Instant.now().toEpochMilli());
            }
        }
    }

    @Override
    public Result queryBlogLike(Long id) {
        //获取存储在redis中的博客key
        String key = BLOG_LIKED_KEY + id;
        //获取前5个点赞的用户
        Set<String> likedUsers = stringRedisTemplate.opsForZSet().range(key, 0, 4);
        if(likedUsers == null || likedUsers.isEmpty()){
            return Result.ok(Collections.emptyList());
        }
        //转换成用户id
        List<Long> userIds = likedUsers.stream()
                //map是接收一个转换函数完成转换
                .map(Long::valueOf)
                //stream流不是集合，不能长期保存，所以需要collect作为终止操作，根据指定规则，把流中的元素汇总成最终结果
                //这里是则是指定收集规则为Collectors.toList()，按流中的顺序，把所有元素加入一个 List
                .collect(Collectors.toList());
        String idStr = StringUtil.join(userIds, ",");
        //获取用户列表
        List<UserDTO> userDTOS = userService.query().in("id", idStr)
                //用order by让记录按照自定义顺序返回，不能直接用orderBy("id")，因为它会直接按照字段升序返回
                .last("order by field(id," + idStr + ") ").list().stream()
                //这里的copyProperties是另一个重构方法，传入类对象后它会根据类对象另外创建一个新的对象
                .map(user -> BeanUtil.copyProperties(user, UserDTO.class))
                .collect(Collectors.toList());
        return Result.ok(userDTOS);
    }

    @Override
    //当用户下滑到最底下的时候才会调用此方法，所以不用担心查询前面记录的问题
    public Result queryBlogOfFollow(Long max, Integer offset) {
        // 1.获取当前用户
        Long userId = UserHolder.getUser().getId();
        // 2.查询收件箱 ZREVRANGEBYSCORE key Max Min LIMIT offset count
        String key = FEED_KEY + userId;
        //max实为上次查询的最小时间戳，作为这次的最大时间戳
        //offset表示这次查询要跳过几个和max相同时间戳的记录
        Set<ZSetOperations.TypedTuple<String>> records = stringRedisTemplate.opsForZSet().reverseRangeByScoreWithScores(key,0,max,offset,2);
        // 3.非空判断
        //说明消息到底了
        if(records == null || records.isEmpty()){
            return Result.ok();
        }

        // 4.解析数据：blogId、minTime（时间戳）、offset
        List<Long> blogIds = new ArrayList<>(records.size());
        //将当前数据算进去，所以偏移数为1
        int os = 1;
        Long minTime = 0L;
        for(ZSetOperations.TypedTuple<String> record : records){
            // 4.1.获取id
            blogIds.add(Long.valueOf(record.getValue()));
            // 4.2.获取分数(时间戳）
            Long current = record.getScore().longValue();
            //说明目前记录和上次的时间戳相同
            if(minTime == current)
                os++;
            else {
                //说明时间戳变化了，需要初始化，同时这里可以用来做最开始的初始化
                minTime = current;
                os = 1;
            }
        }
        //如果相等，说明目前还是之前的时间戳，需要加上偏移
        os = max == minTime ? os + offset : os;
        // 5.根据id查询blog
        String idStr = StringUtil.join(blogIds, ",");
        List<Blog> blogs = query().in("id",blogIds).last("order by field(id," + idStr + ")").list();
        for (Blog blog : blogs) {
            // 5.1.查询发布blog的用户信息并填入
            queryBlogUser(blog);
            // 5.2.查询blog是否被当前用户点赞
            isBlogLiked(blog);
        }
        // 6.封装并返回
        ScrollResult scrollResult = new ScrollResult();
        scrollResult.setOffset(os);
        scrollResult.setMinTime(minTime);
        scrollResult.setList(blogs);
        return Result.ok(scrollResult);
    }

    private void isBlogLiked(Blog blog) {
        UserDTO userDTO = UserHolder.getUser();
        if(userDTO == null)
            return;
        String key = BLOG_LIKED_KEY + blog.getUserId();
        Double score = stringRedisTemplate.opsForZSet().score(key,userDTO.getId().toString());
        blog.setIsLike(score != null);
    }

    private void queryBlogUser(Blog blog) {
        User user = userService.getById(blog.getUserId());
        blog.setName(user.getNickName());
        blog.setIcon(user.getIcon());
    }
}
