package org.dirtome.app

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.io.ByteArrayOutputStream
import java.net.URL
import java.security.KeyStore
import java.util.UUID
import java.util.concurrent.CancellationException
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import javax.net.ssl.HttpsURLConnection
import kotlin.concurrent.thread
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.ensureActive
import org.dirtome.core.promptFor
import org.dirtome.core.safeEndpoint
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject

/** 給使用者看的白話錯誤；訊息不得帶金鑰、提問或服務回傳內容。 */
internal class AiError(message: String) : Exception(message)

internal data class AiProfile(
    val id: String,
    val name: String,
    val url: String,
    val model: String,
    /** Keystore 加密後的金鑰（IV + 密文，Base64）；空字串代表不需要金鑰。 */
    val sealedKey: String,
)

internal fun newProfileId(): String = UUID.randomUUID().toString()

internal fun baseUrl(url: String): String =
    url.trim().trimEnd('/').removeSuffix("/chat/completions").removeSuffix("/models").trimEnd('/')

internal class AiStore(context: Context) {
    private val prefs =
        context.applicationContext.getSharedPreferences("ai_services", Context.MODE_PRIVATE)

    fun profiles(): List<AiProfile> =
        runCatching {
                val array = JSONArray(prefs.getString("profiles", "[]"))
                List(array.length()) { i ->
                    val o = array.getJSONObject(i)
                    AiProfile(
                        o.getString("id"),
                        o.getString("name"),
                        o.getString("url"),
                        o.getString("model"),
                        o.getString("key"),
                    )
                }
            }
            .getOrDefault(emptyList())

    fun active(): AiProfile? {
        val all = profiles()
        return all.firstOrNull { it.id == prefs.getString("active", null) } ?: all.firstOrNull()
    }

    fun select(id: String) = prefs.edit().putString("active", id).apply()

    fun put(profile: AiProfile) {
        val all = profiles()
        val next =
            if (all.any { it.id == profile.id }) {
                all.map { if (it.id == profile.id) profile else it }
            } else {
                all + profile
            }
        write(next)
    }

    fun remove(id: String) = write(profiles().filterNot { it.id == id })

    private fun write(list: List<AiProfile>) {
        val array = JSONArray()
        list.forEach {
            array.put(
                JSONObject()
                    .put("id", it.id)
                    .put("name", it.name)
                    .put("url", it.url)
                    .put("model", it.model)
                    .put("key", it.sealedKey)
            )
        }
        prefs.edit().putString("profiles", array.toString()).apply()
    }
}

/** AES-GCM；AAD 綁定設定代號與網址，網址被改過就解不開，避免金鑰送到別的服務。 */
internal object AiKeys {
    private const val ALIAS = "dirtome_ai_key"
    private const val TRANSFORM = "AES/GCM/NoPadding"
    private const val IV_BYTES = 12

    private fun key(): SecretKey {
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (store.getKey(ALIAS, null) as? SecretKey)?.let {
            return it
        }
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        generator.init(
            KeyGenParameterSpec.Builder(
                    ALIAS,
                    KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT,
                )
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build()
        )
        return generator.generateKey()
    }

    private fun aad(id: String, url: String) = "$id\n$url".toByteArray()

    fun seal(plain: String, id: String, url: String): String =
        try {
            val cipher = Cipher.getInstance(TRANSFORM)
            cipher.init(Cipher.ENCRYPT_MODE, key())
            cipher.updateAAD(aad(id, url))
            Base64.encodeToString(cipher.iv + cipher.doFinal(plain.toByteArray()), Base64.NO_WRAP)
        } catch (e: Exception) {
            throw AiError("這支手機目前無法安全保存金鑰，請稍後再試。")
        }

    fun open(sealed: String, id: String, url: String): String {
        if (sealed.isEmpty()) return ""
        return try {
            val bytes = Base64.decode(sealed, Base64.NO_WRAP)
            val cipher = Cipher.getInstance(TRANSFORM)
            cipher.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, bytes, 0, IV_BYTES))
            cipher.updateAAD(aad(id, url))
            String(cipher.doFinal(bytes, IV_BYTES, bytes.size - IV_BYTES))
        } catch (e: Exception) {
            throw AiError("無法讀取已保存的金鑰，請到 AI 設定重新輸入。")
        }
    }
}

internal val AiClient = CompatibleClient { it.openConnection() as HttpsURLConnection }

internal class CompatibleClient(private val connect: (URL) -> HttpsURLConnection) {
    private val MAX_RESPONSE_BYTES = 2 * 1024 * 1024

    /** 回傳服務提供的模型名稱。 */
    suspend fun models(url: String, key: String): List<String> {
        val json = call(url, "/models", key, null)
        val data = json.optJSONArray("data") ?: throw AiError("服務沒有回傳模型清單，仍可自行輸入模型名稱。")
        val names =
            (0 until data.length())
                .mapNotNull { data.optJSONObject(it)?.opt("id") as? String }
                .filter { it.isNotBlank() }
                .sorted()
        if (names.isEmpty()) throw AiError("連線成功，但模型清單是空的。")
        return names
    }

    suspend fun ask(profile: AiProfile, entryName: String) =
        submitPreview(profile, promptFor(entryName))

    /** A single explicit request uses exactly the text from the preview, never an Entry. */
    suspend fun submitPreview(profile: AiProfile, preview: String): String {
        if (preview.isBlank() || preview.length > 8000) throw AiError("請先確認問題長度。")
        val body =
            JSONObject()
                .put("model", profile.model)
                .put("stream", false)
                .put(
                    "messages",
                    JSONArray().put(JSONObject().put("role", "user").put("content", preview)),
                )
        val key = AiKeys.open(profile.sealedKey, profile.id, profile.url)
        val json = call(profile.url, "/chat/completions", key, body.toString())
        val choice = json.optJSONArray("choices")?.optJSONObject(0) ?: throw AiError("服務回傳的內容無法辨識。")
        if (choice.opt("finish_reason") != "stop") throw AiError("回答不完整，沒有採用。請再試一次或換個模型。")
        val answer = (choice.optJSONObject("message")?.opt("content") as? String)?.trim()
        if (answer.isNullOrEmpty()) throw AiError("服務回傳空白回答，沒有採用。")
        return answer
    }

    private suspend fun call(base: String, path: String, key: String, body: String?): JSONObject {
        val url = baseUrl(base)
        if (!safeEndpoint(url)) throw AiError("服務網址必須以 https:// 開頭，且不能包含帳號、? 或 #。")
        // 先擋下換行等字元，避免系統例外訊息帶出金鑰。
        if (key.any { it.code !in 33..126 }) throw AiError("金鑰含有空白或無法使用的字元。")
        return coroutineScope {
            val connection =
                try {
                    connect(URL(url + path))
                } catch (e: Exception) {
                    throw AiError("服務網址無法使用。")
                }
            val request =
                async(Dispatchers.IO) {
                    runCatching {
                        connection.instanceFollowRedirects = false
                        connection.useCaches = false
                        connection.connectTimeout = 15_000
                        connection.readTimeout = 120_000
                        connection.setRequestProperty("Accept", "application/json")
                        if (key.isNotEmpty())
                            connection.setRequestProperty("Authorization", "Bearer $key")
                        if (body != null) {
                            val bytes = body.toByteArray()
                            connection.requestMethod = "POST"
                            connection.doOutput = true
                            connection.setRequestProperty(
                                "Content-Type",
                                "application/json; charset=utf-8",
                            )
                            // 固定長度可避免系統自動重送 POST。
                            connection.setFixedLengthStreamingMode(bytes.size)
                            ensureActive()
                            connection.outputStream.use { it.write(bytes) }
                        }
                        val status = connection.responseCode
                        if (status != 200) throw AiError(statusMessage(status))
                        val output = ByteArrayOutputStream()
                        connection.inputStream.use { input ->
                            val buffer = ByteArray(8192)
                            while (true) {
                                ensureActive()
                                val count = input.read(buffer)
                                if (count < 0) break
                                if (output.size() + count > MAX_RESPONSE_BYTES)
                                    throw AiError("服務回傳的資料太大，沒有採用。")
                                output.write(buffer, 0, count)
                            }
                        }
                        JSONObject(output.toString("UTF-8"))
                    }
                }
            try {
                request.await().getOrElse { error ->
                    throw when (error) {
                        is AiError,
                        is CancellationException -> error
                        is JSONException -> AiError("服務回傳的內容無法辨識或不完整。")
                        else -> AiError("連線失敗，請檢查網路與服務網址。")
                    }
                }
            } finally {
                // 取消時中斷連線；放在背景執行緒，避免在主執行緒關閉網路。
                thread { connection.disconnect() }
            }
        }
    }

    private fun statusMessage(status: Int) =
        when (status) {
            in 300..399 -> "服務要求轉到其他網址，為了安全已停止。請確認服務網址。"
            401,
            403 -> "金鑰無效或沒有使用權限。"
            404 -> "找不到服務或模型，請確認網址與模型名稱。"
            429 -> "使用次數或額度已達上限，請稍後再試。"
            else -> "服務回應錯誤（代碼 $status）。"
        }
}
