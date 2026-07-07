package com.hmdp.dto;

import lombok.Data;

@Data
//DTO的目的是为了避免将一些敏感信息如密码直接暴露给前端，进行数据脱敏
public class UserDTO {
    private Long id;
    private String nickName;
    private String icon;
}
