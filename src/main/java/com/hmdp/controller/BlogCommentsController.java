package com.hmdp.controller;


import com.hmdp.dto.Result;
import com.hmdp.entity.BlogComments;
import com.hmdp.service.IBlogCommentsService;
import org.springframework.web.bind.annotation.*;

import javax.annotation.Resource;

/**
 * <p>
 *  前端控制器
 * </p>
 *
 * @author 虎哥
 * @since 2021-12-22
 */
@RestController
@RequestMapping("/blog-comments")
public class BlogCommentsController {
    @Resource
    IBlogCommentsService blogCommentsService;
    @PostMapping("/addComments")
    public Result addComments(@RequestBody BlogComments blogComments) {
        return blogCommentsService.addComments(blogComments);
    }
    @GetMapping("/{blogId}")
    public Result getBlogAllComments(@PathVariable int blogId) {
        return  blogCommentsService.getBlogAllComments(blogId);
    }
    @PutMapping("/like/{commentId}")
    public Result like(@PathVariable int commentId) {
        return blogCommentsService.like(commentId);
    }

}
