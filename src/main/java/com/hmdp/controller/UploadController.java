package com.hmdp.controller;

import com.hmdp.dto.Result;
import com.hmdp.utils.AliOssUtil;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

@RestController
@RequestMapping("/upload")
public class UploadController {

    private final AliOssUtil aliOssUtil;

    public UploadController(AliOssUtil aliOssUtil) {
        this.aliOssUtil = aliOssUtil;
    }

    @PostMapping("/blog")
    public Result uploadImage(@RequestParam("file") MultipartFile image) {
        return Result.ok(aliOssUtil.upload(image));
    }

    @GetMapping("/blog/delete")
    public Result deleteBlogImg(@RequestParam("name") String filename) {
        aliOssUtil.delete(filename);
        return Result.ok();
    }
}
