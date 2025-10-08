package com.hmdp.service.impl;

import com.hmdp.dto.Result;
import com.hmdp.dto.UserDTO;
import com.hmdp.entity.Blog;
import com.hmdp.entity.BlogComments;
import com.hmdp.entity.User;
import com.hmdp.mapper.BlogCommentsMapper;
import com.hmdp.service.IBlogCommentsService;
import com.baomidou.mybatisplus.extension.service.impl.ServiceImpl;
import com.hmdp.service.IUserService;
import com.hmdp.utils.RedisConstants;
import com.hmdp.utils.UserHolder;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;

import javax.annotation.Resource;
import javax.xml.stream.events.Comment;
import java.util.List;

/**
 * <p>
 * 服务实现类
 * </p>
 *
 * @author 虎哥
 * @since 2021-12-22
 */
@Service
public class BlogCommentsServiceImpl extends ServiceImpl<BlogCommentsMapper, BlogComments> implements IBlogCommentsService {
    @Resource
    private IUserService userService;
    @Resource
    private StringRedisTemplate stringRedisTemplate;

    @Override
    public Result addComments(BlogComments blogComments) {
        //1.获取当前登入用户信息
        Long userId = UserHolder.getUser().getId();
        User user = userService.query().eq("id", userId).one();
        //2.完善blogComments信息
        blogComments.setUserId(userId).setIcon(user.getIcon()).
                setNickName(user.getNickName()).setStatus(true).
                setLiked(0);
        boolean save = save(blogComments);
        if (save) {
            return Result.ok(blogComments);
        } else {
            return Result.fail("新增失败");
        }
    }

    @Override
    public Result getBlogAllComments(int id) {
        List<BlogComments> blogCommentsList = query().eq("blog_id", id).last("ORDER BY id DESC").list();
        if (blogCommentsList == null || blogCommentsList.isEmpty()) {
            return Result.ok();
        }
        for (BlogComments blogComments : blogCommentsList) {
            User user = userService.query().eq("id", blogComments.getUserId()).one();
            blogComments.setNickName(user.getNickName());
            blogComments.setIcon(user.getIcon());
            isCommentLike(blogComments);
        }
        return Result.ok(blogCommentsList);
    }


    //VERSION 2.0 采用redis中StoreSet集合存储点赞信息——使用SortedSet是为了实现点赞排行榜的功能
    @Override
    public Result like(int id) {
        //1.获取登入用户
        Long userId = UserHolder.getUser().getId();
        //2.判断用户是否已经点赞
        Double score = stringRedisTemplate.opsForZSet().score(RedisConstants.COMMENT_LIKED_KEY + id, userId.toString());
        //3.如果未点赞，可以点赞
        if (score == null) {
            //3.1数据库点赞+1
            boolean isSuccess = update().setSql("liked=liked+1").eq("id", id).update();
            if (isSuccess) {            //3.2保存用户对这篇笔记的点赞到redis的set集合中
                stringRedisTemplate.opsForZSet().add(RedisConstants. COMMENT_LIKED_KEY+ id, userId.toString(),System.currentTimeMillis());
            }

        } else
        //4.如果已经点赞，取消点赞
        {
            //4.1数据库点赞-1
            boolean isSuccess = update().setSql("liked=liked-1").eq("id", id).update();
            if (isSuccess) {
                //4.2把用户从对这篇笔记点赞的set集合中移除去
                stringRedisTemplate.opsForZSet().remove(RedisConstants.COMMENT_LIKED_KEY + id, userId.toString());
            }
        }

        return Result.ok();

    }
    private void isCommentLike(BlogComments blogComments) {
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
        Double score = stringRedisTemplate.opsForZSet().score(RedisConstants.COMMENT_LIKED_KEY+ blogComments.getId(), userId.toString());
        blogComments.setIsLike(score!=null);
    }
}
