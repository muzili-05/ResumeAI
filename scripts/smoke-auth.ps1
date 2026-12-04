#requires -Version 7.4
# 冒烟脚本共用：点源引入（. "$PSScriptRoot\smoke-auth.ps1"）后调用，登录、注册的密码和前端一样用 RSA-OAEP(SHA-256) 加密。

# 从后端取公钥，把明文密码加密成 Base64 密文。
function Protect-SmokePassword([string]$BaseUrl, [string]$Password) {
    $publicKey = (Invoke-RestMethod "$BaseUrl/api/auth/public-key").data.publicKey
    $rsa = [Security.Cryptography.RSA]::Create()
    $bytesRead = 0
    $rsa.ImportSubjectPublicKeyInfo([Convert]::FromBase64String($publicKey), [ref]$bytesRead)
    $cipher = $rsa.Encrypt([Text.Encoding]::UTF8.GetBytes($Password), [Security.Cryptography.RSAEncryptionPadding]::OaepSHA256)
    [Convert]::ToBase64String($cipher)
}

# 生成一次性 RSA 2048 私钥（PKCS#8 Base64），给脚本自己拉起的临时进程用，不依赖 .env。
function New-SmokeRsaPrivateKey {
    [Convert]::ToBase64String([Security.Cryptography.RSA]::Create(2048).ExportPkcs8PrivateKey())
}
