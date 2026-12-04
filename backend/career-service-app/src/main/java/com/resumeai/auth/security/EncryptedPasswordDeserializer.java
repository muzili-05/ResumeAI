package com.resumeai.auth.security;

import com.fasterxml.jackson.core.JsonParser;
import com.fasterxml.jackson.databind.DeserializationContext;
import com.fasterxml.jackson.databind.JsonDeserializer;
import lombok.RequiredArgsConstructor;

import java.io.IOException;

/**
 * 读请求体时把加密的 password 字段解成明文，DTO 上的校验注解因此作用在明文上。
 */
@RequiredArgsConstructor
public class EncryptedPasswordDeserializer extends JsonDeserializer<String> {

    /** Spring 创建反序列化器时按构造器注入。 */
    private final PasswordCipher passwordCipher;

    /** 解密当前字段的值；解密失败抛出的业务异常会被包成请求体不可读，由全局异常处理还原成 400。 */
    @Override
    public String deserialize(JsonParser parser, DeserializationContext context) throws IOException {
        return passwordCipher.decrypt(parser.getValueAsString());
    }
}
