package com.mkread.app.cloud

import android.content.Context
import android.os.Build
import java.io.IOException
import java.time.Instant
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull

/**
 * Signs in to the MKread cloud library using the unified Sub2API personal account login.
 *
 * Credentials are verified server-side against Sub2API; the app stores only the long-lived
 * revocable per-device token (180-day sliding expiry) encrypted in Android Keystore so phone
 * reboots and transient network outages never require re-entering credentials.
 */
class CloudAuthClient(
    private val context: Context,
    private val tokenStore: CloudTokenStore,
    private val serverUrl: () -> String,
) {
    val session: CloudSession?
        get() = tokenStore.read()

    suspend fun signInWithPassword(email: String, password: String): CloudSession {
        val server = serverUrl().trimEnd('/')
        require(server.isNotBlank()) { "尚未配置云端书库地址" }
        val cleanEmail = email.trim()
        require(cleanEmail.isNotBlank() && password.isNotEmpty()) { "请输入 Sub2API 管理员邮箱和登录密码" }
        val deviceName = listOfNotNull(Build.MANUFACTURER, Build.MODEL)
            .joinToString(" ")
            .trim()
            .ifBlank { "MKread Android" }
        val response = CloudHttp.postJson(
            "$server/api/v1/auth/login",
            mapOf(
                "email" to cleanEmail,
                "password" to password,
                "deviceName" to deviceName,
                "platform" to "android",
            ),
        )
        val session = CloudSession(
            accessToken = response.str("token") ?: throw IOException("服务器未返回有效登录令牌"),
            refreshToken = null,
            accessTokenExpiresAt = response.str("expiresAt")
                ?.let { runCatching { Instant.parse(it).toEpochMilli() }.getOrNull() }
                ?: Long.MAX_VALUE,
            subject = response.str("subject") ?: cleanEmail,
            displayName = response.str("name") ?: cleanEmail,
            isAdmin = (response["isAdmin"] as? JsonPrimitive)?.booleanOrNull ?: true,
        )
        tokenStore.write(session)
        return session
    }

    /** The device token for API calls, or null when signed out. Expiry slides on the server. */
    fun accessToken(): String? = tokenStore.read()?.accessToken

    suspend fun signOut() {
        val token = accessToken()
        tokenStore.clear()
        if (token != null) {
            runCatching { CloudHttp.postJson("${serverUrl().trimEnd('/')}/api/v1/auth/logout", emptyMap(), token) }
        }
    }

    /** Called when the server explicitly rejects the token (HTTP 401). */
    fun forgetSession() = tokenStore.clear()
}
