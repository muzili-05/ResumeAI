package com.resumeai.auth.security;

import com.resumeai.common.api.ErrorCode;
import com.resumeai.common.exception.BusinessException;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import javax.crypto.Cipher;
import javax.crypto.spec.OAEPParameterSpec;
import javax.crypto.spec.PSource;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.KeyFactory;
import java.security.PrivateKey;
import java.security.interfaces.RSAPrivateCrtKey;
import java.security.spec.MGF1ParameterSpec;
import java.security.spec.PKCS8EncodedKeySpec;
import java.security.spec.RSAPublicKeySpec;
import java.util.Base64;

/**
 * 持有登录密码 RSA 私钥，对外提供公钥并解密前端加密过的密码。
 */
@Slf4j
@Component
public class PasswordCipher {

    private static final int MINIMUM_KEY_BITS = 2048;

    /** 浏览器 Web Crypto 的 RSA-OAEP 哈希和 MGF1 都用 SHA-256；JDK 默认 MGF1 是 SHA-1，必须显式指定才能对上。 */
    private static final OAEPParameterSpec OAEP_SHA256 = new OAEPParameterSpec(
            "SHA-256", "MGF1", MGF1ParameterSpec.SHA256, PSource.PSpecified.DEFAULT);

    private final PrivateKey privateKey;
    private final String publicKeyBase64;

    /** 启动时解析私钥并推导公钥；缺失或格式不对直接抛异常，让应用拒绝启动。 */
    public PasswordCipher(@Value("${security.password-rsa.private-key}") String encodedPrivateKey) {
        RSAPrivateCrtKey key = parsePrivateKey(encodedPrivateKey);
        this.privateKey = key;
        this.publicKeyBase64 = derivePublicKey(key);
    }

    /** 返回 SPKI 格式、Base64 编码的公钥，前端可直接导入。 */
    public String publicKey() {
        return publicKeyBase64;
    }

    /** 把前端 RSA-OAEP 加密后的 Base64 密文解成明文密码；解不开时返回 400。 */
    public String decrypt(String encryptedBase64) {
        try {
            Cipher cipher = Cipher.getInstance("RSA/ECB/OAEPPadding");
            cipher.init(Cipher.DECRYPT_MODE, privateKey, OAEP_SHA256);
            byte[] plain = cipher.doFinal(Base64.getDecoder().decode(encryptedBase64));
            return new String(plain, StandardCharsets.UTF_8);
        } catch (GeneralSecurityException | IllegalArgumentException exception) {
            log.warn("event=password_decrypt_failed reason={}", exception.getClass().getSimpleName());
            throw new BusinessException(ErrorCode.VALIDATION_FAILED, "密码解密失败，请刷新页面后重试");
        }
    }

    /** 解析 PKCS#8 私钥并检查长度；只接受带 CRT 参数的 RSA 私钥，公钥要从里面推导。 */
    private static RSAPrivateCrtKey parsePrivateKey(String encoded) {
        if (encoded == null || encoded.isBlank()) {
            throw new IllegalStateException("security.password-rsa.private-key 必须通过 AUTH_PASSWORD_RSA_PRIVATE_KEY 提供");
        }
        try {
            byte[] der = Base64.getDecoder().decode(encoded.strip());
            if (!(KeyFactory.getInstance("RSA").generatePrivate(new PKCS8EncodedKeySpec(der)) instanceof RSAPrivateCrtKey key)) {
                throw new IllegalStateException("AUTH_PASSWORD_RSA_PRIVATE_KEY 必须是包含 CRT 参数的 RSA 私钥");
            }
            if (key.getModulus().bitLength() < MINIMUM_KEY_BITS) {
                throw new IllegalStateException("AUTH_PASSWORD_RSA_PRIVATE_KEY 至少需要 2048 位");
            }
            return key;
        } catch (GeneralSecurityException | IllegalArgumentException exception) {
            // 不把异常信息拼进去，避免私钥片段出现在启动日志里。
            throw new IllegalStateException("AUTH_PASSWORD_RSA_PRIVATE_KEY 不是合法的 PKCS#8 Base64 RSA 私钥");
        }
    }

    /** 用私钥里的模数和公钥指数生成公钥，编码成 SPKI Base64。 */
    private static String derivePublicKey(RSAPrivateCrtKey key) {
        try {
            RSAPublicKeySpec spec = new RSAPublicKeySpec(key.getModulus(), key.getPublicExponent());
            return Base64.getEncoder().encodeToString(KeyFactory.getInstance("RSA").generatePublic(spec).getEncoded());
        } catch (GeneralSecurityException exception) {
            throw new IllegalStateException("无法从 AUTH_PASSWORD_RSA_PRIVATE_KEY 推导公钥", exception);
        }
    }
}
