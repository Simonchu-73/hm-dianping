package com.hmdp.service.impl;

import cn.hutool.core.bean.BeanUtil;
import cn.hutool.core.util.BooleanUtil;
import cn.hutool.core.util.StrUtil;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.hmdp.dto.Result;
import com.hmdp.dto.ScrollResult;
import com.hmdp.dto.UserDTO;
import com.hmdp.entity.Blog;
import com.hmdp.entity.Follow;
import com.hmdp.entity.User;
import com.hmdp.mapper.BlogMapper;
import com.hmdp.service.IBlogService;
import com.baomidou.mybatisplus.extension.service.impl.ServiceImpl;
import com.hmdp.service.IFollowService;
import com.hmdp.service.IUserService;
import com.hmdp.utils.RedisConstants;
import com.hmdp.utils.SystemConstants;
import com.hmdp.utils.UserHolder;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ZSetOperations;
import org.springframework.stereotype.Service;

import javax.annotation.Resource;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * <p>
 * 服务实现类
 * </p>
 *
 * @author chu26
 * @since 2025-10-2
 */
@Service
public class BlogServiceImpl extends ServiceImpl<BlogMapper, Blog> implements IBlogService {

    @Resource
    private IUserService userService;
    @Resource
    private IFollowService followService;
    @Resource
    private StringRedisTemplate stringRedisTemplate;

    @Override
    public Result queryHotBlog(Integer current) {
        // 根据用户查询
        Page<Blog> page = query()
                .orderByDesc("liked")
                .page(new Page<>(current, SystemConstants.MAX_PAGE_SIZE));
        // 获取当前页数据
        List<Blog> records = page.getRecords();
        // 查询用户
        records.forEach(blog -> {
            Long userId = blog.getUserId();
            User user = userService.getById(userId);
            blog.setName(user.getNickName());
            blog.setIcon(user.getIcon());
            //判断当前用户是否点赞过此笔记
            isBlogLike(blog);
        });
        return Result.ok(records);
    }

    @Override
    public Result queryBlogById(Long id) {
        //1.查询blog
        Blog blog = getById(id);
        if (blog == null) {
            return Result.fail("笔记信息不存在");
        }
        //2.查询用户信息
        queryBlogUser(blog);
        //3.判断用户是否已经点过赞
        isBlogLike(blog);
        return Result.ok(blog);
    }

    private void isBlogLike(Blog blog) {
        //1.获取当前用户信息
        UserDTO user = UserHolder.getUser();
        if(user==null){
            //用户未登入，无需查询用户是否点赞——避免空指针异常
            return;
        }
        Long userId = user.getId();

        //2.判断当前用户是否对当前笔记点赞
        //VERSION 1.0 采用redis中set集合存储笔记的点赞信息
        /*Boolean isMember = stringRedisTemplate.opsForSet().isMember(RedisConstants.BLOG_LIKED_KEY + blog.getId(), userId.toString());
        blog.setIsLike(BooleanUtil.isTrue(isMember));*/
        //VERSION 2.0 采用redis中StoreSet集合存储点赞信息——使用SortedSet是为了实现点赞排行榜的功能
        Double score = stringRedisTemplate.opsForZSet().score(RedisConstants.BLOG_LIKED_KEY + blog.getId(), userId.toString());
        blog.setIsLike(score!=null);
    }

    //VERSION 1.0 采用redis中set集合存储笔记的点赞信息
   /* @Override
    public Result likeBlog(Long id) {
        //1.获取登入用户
        Long userId = UserHolder.getUser().getId();
        //2.判断用户是否已经点赞
        Boolean isMember = stringRedisTemplate.opsForSet().isMember(RedisConstants.BLOG_LIKED_KEY + id, userId.toString());
        //3.如果未点赞，可以点赞
        if (BooleanUtil.isFalse(isMember)) {
            //3.1数据库点赞+1
            boolean isSuccess = update().setSql("liked=liked+1").eq("id", id).update();
            if (isSuccess) {            //3.2保存用户对这篇笔记的点赞到redis的set集合中
                stringRedisTemplate.opsForSet().add(RedisConstants.BLOG_LIKED_KEY + id, userId.toString());
            }

        } else
        //4.如果已经点赞，取消点赞
        {
            //4.1数据库点赞-1
            boolean isSuccess = update().setSql("liked=liked-1").eq("id", id).update();
            if (isSuccess) {
                //4.2把用户从对这篇笔记点赞的set集合中移除去
                stringRedisTemplate.opsForSet().remove(RedisConstants.BLOG_LIKED_KEY + id, userId.toString());
            }
        }

        return Result.ok();

    }*/

    //VERSION 2.0 采用redis中StoreSet集合存储点赞信息——使用SortedSet是为了实现点赞排行榜的功能
     @Override
    public Result likeBlog(Long id) {
        //1.获取登入用户
        Long userId = UserHolder.getUser().getId();
        //2.判断用户是否已经点赞
         Double score = stringRedisTemplate.opsForZSet().score(RedisConstants.BLOG_LIKED_KEY + id, userId.toString());
         //3.如果未点赞，可以点赞
        if (score == null) {
            //3.1数据库点赞+1
            boolean isSuccess = update().setSql("liked=liked+1").eq("id", id).update();
            if (isSuccess) {            //3.2保存用户对这篇笔记的点赞到redis的set集合中
                stringRedisTemplate.opsForZSet().add(RedisConstants.BLOG_LIKED_KEY + id, userId.toString(),System.currentTimeMillis());
            }

        } else
        //4.如果已经点赞，取消点赞
        {
            //4.1数据库点赞-1
            boolean isSuccess = update().setSql("liked=liked-1").eq("id", id).update();
            if (isSuccess) {
                //4.2把用户从对这篇笔记点赞的set集合中移除去
                stringRedisTemplate.opsForZSet().remove(RedisConstants.BLOG_LIKED_KEY + id, userId.toString());
            }
        }

        return Result.ok();

    }

    @Override
    public Result queryBlogLikes(Long id) {
        //1. 查询top5的点赞用户
        Set<String> top5Id = stringRedisTemplate.opsForZSet().range(RedisConstants.BLOG_LIKED_KEY + id, 0, 4);
        if(top5Id.isEmpty()||top5Id==null){
            return Result.ok();
        }
        //2. 解析出其中的用户id
        List<Long> ids = top5Id.stream().map(Long::valueOf).collect(Collectors.toList());
            //hutool工具包共拼接字符串的方法，为自定义排列顺序准备
        String orderBy = StrUtil.join(",", ids);
        //3. 根据用户id查询出用户
        List<UserDTO> top5Users = userService.query().in("id", ids).last("ORDER BY FIELD( id," + orderBy + ")").list()
                .stream()
                .map(user -> BeanUtil.copyProperties(user, UserDTO.class)).collect(Collectors.toList());
        //4. 返回
        return Result.ok(top5Users);
    }

    @Override
    public Result saveBlog(Blog blog) {
        //1. 获取登录用户
        UserDTO user = UserHolder.getUser();
        blog.setUserId(user.getId());
        //2. 保存探店博文
        boolean isSuccess = save(blog);
        if(!isSuccess){
            return Result.fail("新增笔记失败");
        }
        //3.Feed流，将笔记推送给作者的所有粉丝
            //3.1查询笔记作者的所有粉丝
        List<Follow> followUserId = followService.query().eq("follow_user_id", blog.getUserId()).list();
            //3.1将将笔记的的id推送给粉丝
        for(Follow follow:followUserId){
            Long userId = follow.getUserId();
            stringRedisTemplate.opsForZSet().add(RedisConstants.FEED_KEY+userId, blog.getId().toString(), System.currentTimeMillis());
        }

        // 返回id
        return Result.ok(blog.getId());
    }

    @Override
    public Result queryBlogOfFollow(Long max, Integer offset) {
        //1.获取当前用户
        UserDTO user = UserHolder.getUser();
        //2.查询收件箱
        Set<ZSetOperations.TypedTuple<String>> typedTuples = stringRedisTemplate.opsForZSet().reverseRangeByScoreWithScores(RedisConstants.FEED_KEY + user.getId(),
                0, max, offset, 2
        );
        //3.非空判断，以免空指针异常
        if(typedTuples.isEmpty()||typedTuples==null){
            return Result.ok();
        }
        //4.解析数据 blogId,minTime（时间戳）,offset（偏移量）score=最小时间戳的个数
        List<Long> ids=new ArrayList<>(typedTuples.size());//已知ids集合的大小就事先指定，后续自动扩容耗费资源
        long minTime=0;
        int os=1;
        for (ZSetOperations.TypedTuple<String> typedTuple : typedTuples) {
            //4.1获取关注博主发送的blogId
           ids.add(Long.valueOf(typedTuple.getValue()));
            //4.2获得时间戳
            long time = typedTuple.getScore().longValue();
            if(time==minTime){
                os++;
            }else{
                minTime=time;
                os=1;
            }
        }
        //5.根据id查询blog
            //不可用mybatis-plus提供的listByIds方法，因为这个方法底层是用mysql的in字段进行查询的会破坏我们提供的id顺序
        String idsStr = StrUtil.join(",", ids);
        List<Blog> blogs = query().in("id", ids).last("ORDER BY FIELD(id," + idsStr + ")").list();
        //为blog添加上数据库中没有的字段
        for (Blog blog : blogs) {
            //5.1查询blog的作者相关信息
            queryBlogUser(blog);
            //5.2判断当前用户是否给这篇笔记点赞
            isBlogLike(blog);
        }
        ScrollResult r = new ScrollResult();
        r.setList(blogs);
        r.setMinTime(minTime);
        r.setOffset(os);
        return Result.ok(r);
    }

    private void queryBlogUser(Blog blog) {
        Long userId = blog.getUserId();
        User user = userService.getById(userId);
        blog.setIcon(user.getIcon());
        blog.setName(user.getNickName());
    }
}
