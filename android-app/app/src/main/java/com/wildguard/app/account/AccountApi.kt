package com.wildguard.app.account

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.AtomicFile
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.net.URL
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import javax.net.ssl.HttpsURLConnection

internal data class Member(val email: String, val name: String, val access: String, val refresh: String, val expiry: Long) {
    override fun toString() = "Member(redacted)"
}

internal class AccountError(val status: Int, message: String) : Exception(message)

internal object AccountApi {
    // Publishable client key only. No admin operations or service-role credentials.
    private const val ENDPOINT = "https://imydcvledjmytckjmmlv.supabase.co/auth/v1/"
    private const val PUBLIC = "sb_publishable_8-nqpUu8bj3eKgHuCXwtHg_dSVaei1o"

    private suspend fun call(path: String, body: JSONObject, access: String? = null, method: String = "POST"): JSONObject =
        withContext(Dispatchers.IO) {
            val connection = URL(ENDPOINT + path).openConnection() as HttpsURLConnection
            try {
                connection.instanceFollowRedirects = false
                connection.connectTimeout = 10000
                connection.readTimeout = 15000
                connection.requestMethod = method
                connection.setRequestProperty("apikey", PUBLIC)
                connection.setRequestProperty("Content-Type", "application/json")
                if (access != null) connection.setRequestProperty("Authorization", "Bearer " + access)
                connection.doOutput = true
                connection.outputStream.use { it.write(body.toString().toByteArray(Charsets.UTF_8)) }
                val status = connection.responseCode
                val raw = (if (status in 200..299) connection.inputStream else connection.errorStream)
                    ?.bufferedReader()?.use { it.readText() }.orEmpty()
                val obj = if (raw.isBlank()) JSONObject() else runCatching { JSONObject(raw) }.getOrNull()
                if (status !in 200..299) {
                    val code = obj?.optString("error_code")
                    val message = when {
                        status == 429 -> "Too many requests. Wait before trying again."
                        code == "email_not_confirmed" -> "Verify your email before signing in."
                        code == "invalid_credentials" -> "Check your email and password."
                        code == "otp_expired" || path == "verify" -> "Invalid or expired code. Use the most recent email."
                        code == "email_address_not_authorized" -> "Test mail is restricted to project team addresses."
                        code == "weak_password" -> "Choose a stronger password."
                        code == "same_password" -> "Choose a different password."
                        status == 401 -> "Authentication failed. Check the session or project configuration."
                        else -> "Account request failed (HTTP " + status + "). Check email settings or try again."
                    }
                    throw AccountError(status, message)
                }
                obj ?: throw IOException("Invalid response")
            } finally { connection.disconnect() }
        }

    private fun session(data: JSONObject): Member {
        val user = data.getJSONObject("user")
        return Member(user.getString("email"), user.optJSONObject("user_metadata")?.optString("display_name").orEmpty(),
            data.getString("access_token"), data.getString("refresh_token"),
            System.currentTimeMillis() + data.optLong("expires_in", 3600L) * 1000L)
    }

    suspend fun signup(email: String, password: String, name: String): Member? {
        val result = call("signup", JSONObject().put("email", email).put("password", password)
            .put("data", JSONObject().put("display_name", name)))
        return if (result.optString("access_token").isNotBlank()) session(result) else null
    }
    suspend fun login(email: String, password: String) = session(call("token?grant_type=password",
        JSONObject().put("email", email).put("password", password)))
    suspend fun recover(email: String) { call("recover", JSONObject().put("email", email)) }
    suspend fun resend(email: String) { call("resend", JSONObject().put("type","signup").put("email",email)) }
    suspend fun verify(email: String, code: String, recovery: Boolean) = session(call("verify",
        JSONObject().put("email", email).put("token", code).put("type", if (recovery) "recovery" else "email")))
    suspend fun renew(refresh: String) = session(call("token?grant_type=refresh_token",
        JSONObject().put("refresh_token", refresh)))
    suspend fun password(member: Member, password: String) {
        call("user", JSONObject().put("password", password), member.access, "PUT")
    }
    suspend fun rename(member: Member, name: String): Member {
        val user = call("user", JSONObject().put("data", JSONObject().put("display_name", name)), member.access, "PUT")
        return member.copy(name = user.optJSONObject("user_metadata")?.optString("display_name") ?: name)
    }
    suspend fun logout(member: Member) { call("logout?scope=local", JSONObject(), member.access) }
}

// Persist only a refresh token. Passwords and access tokens never go into preferences.
internal class TokenVault(context: Context) {
    private val file = AtomicFile(File(context.noBackupFilesDir, "wg-account-v1"))
    private val alias = "wildguard.account.v1"
    private fun key(): SecretKey {
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (store.getKey(alias, null) as? SecretKey)?.let { return it }
        val generator = KeyGenerator.getInstance("AES", "AndroidKeyStore")
        generator.init(KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).build())
        return generator.generateKey()
    }
    fun save(token: String) {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, key())
        require(cipher.iv.size == 12)
        val data = cipher.iv + cipher.doFinal(token.toByteArray(Charsets.UTF_8))
        val stream = file.startWrite()
        try { stream.write(data); file.finishWrite(stream) }
        catch (e: Exception) { file.failWrite(stream); throw e }
    }
    fun load(): String? {
        if (!file.baseFile.exists()) return null
        val data = file.readFully()
        require(data.size > 28)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, data.copyOfRange(0, 12)))
        return String(cipher.doFinal(data.copyOfRange(12, data.size)), Charsets.UTF_8)
    }
    fun clear() { file.delete() }
}
