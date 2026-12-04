package com.resumeai.auth.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Getter;
import lombok.Setter;

import java.time.LocalDateTime;

/**
 * UserEntity 映射对应的数据库表结构。
 */
@TableName("users")
@Getter
@Setter
public class UserEntity {

    @TableId(type = IdType.AUTO)
    private Long id;

    private String username;
    private String nickname;
    private String password;
    private String email;
    private LocalDateTime createTime;
}
