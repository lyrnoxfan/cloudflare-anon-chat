package com.lyrnox.qingliao.core.security

/**
 * 本机敏感凭据（认证 cookie、房间/好友房口令、好友码、损坏旧 JSON 备份）的加解密契约。
 *
 * - [encrypt] 返回带版本的密文字符串（`v1:<base64url(iv||ciphertext||tag)>`），失败抛异常，
 *   由调用方按“未写入/未迁移”处理，绝不回落明文落盘。
 * - [decrypt] 对版本不符、Base64 非法、认证标签校验失败、密钥失效等一律返回 `null`，
 *   不抛异常、不把密文当明文返回。
 */
interface CredentialCipher {
    fun encrypt(plaintext: String): String
    fun decrypt(ciphertext: String): String?
}

/** 加解密失败的统一异常类型；消息只含阶段标识，不携带明文、密文或密钥信息。 */
class CredentialCipherException(
    message: String,
    cause: Throwable? = null,
) : Exception(message, cause)
