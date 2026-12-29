package app.momiji.tv.agent

import okhttp3.Call
import okhttp3.Callback
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import java.io.IOException
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.CompletableFuture
import java.util.concurrent.ExecutionException
import java.util.concurrent.TimeUnit

class ApiException(
    val status: Int,
    message: String,
    val retryAfter: Long? = null,
    val daily: Boolean = false,
    val reset: Long? = null,
) : Exception(message) {

    val busy get() = status in BUSY

    fun explain(): String {
        val text = message.orEmpty().lowercase()
        return when {
            "location" in text && "not supported" in text -> "Gemini не пускает из региона. Включи VPN на телевизоре."
            status in setOf(400, 401, 403) && ("api key" in text || "api_key" in text || "permission" in text) -> "Ключ Gemini не подходит. Проверь его в настройках пульта."
            status == 429 -> {
                val head = if (daily) "Бесплатный дневной лимит Gemini кончился на всех моделях." else "Слишком много запросов к Gemini подряд."
                val tail = reset?.let { " Снова заработает в ${SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date(it))}." }.orEmpty()
                head + tail
            }
            status == 0 -> "Нет связи с Gemini."
            status in 200..299 -> message ?: "Gemini не вернул ответ."
            else -> "Gemini ответил ошибкой $status."
        }
    }

    companion object {
        val BUSY = setOf(0, 429, 500, 502, 503, 504)
    }
}

class Gemini(private val prefs: AgentPrefs) {

    private var thinkingOk = true
    private val slow = HashMap<String, Long>()

    fun ask(system: String, contents: JSONArray): JSONObject {
        val chain = prefs.chain
        var last: ApiException? = null
        var reset: Long? = null
        var daily = false
        chain.forEachIndexed { i, model ->
            if (Thread.currentThread().isInterrupted) throw InterruptedException()
            val now = System.currentTimeMillis()
            val limited = prefs.limitedUntil(model)
            if (limited > now) {
                reset = minOf(reset ?: limited, limited)
                daily = daily || limited - now > 3_600_000
                return@forEachIndexed
            }
            if ((slow[model] ?: 0L) > now) return@forEachIndexed
            val client = if (i == 0 && chain.size > 1) PRIMARY_CLIENT else CLIENT
            try {
                return request(model, system, contents, client)
            } catch (e: ApiException) {
                last = e
                when {
                    e.status == 429 -> {
                        val until = now + (e.retryAfter ?: 60L) * 1000
                        prefs.markLimited(model, until)
                        reset = minOf(reset ?: until, until)
                        daily = daily || e.daily
                    }
                    e.busy -> if (e.status == 0 && i == 0) slow[model] = now + 10 * 60_000
                    else -> throw e
                }
            }
        }
        val error = last
        if (error == null || error.status == 429) throw ApiException(429, "quota", daily = daily || error == null, reset = reset)
        throw error
    }

    private fun request(model: String, system: String, contents: JSONArray, client: OkHttpClient): JSONObject {
        while (true) {
            val config = JSONObject()
                .put("responseMimeType", "application/json")
                .put("responseSchema", JSONObject(SCHEMA))
            val thinking = if (thinkingOk) thinkingConfig(model, prefs.thinking) else null
            if (thinking != null) config.put("thinkingConfig", thinking)
            val body = JSONObject()
                .put("systemInstruction", JSONObject().put("parts", JSONArray().put(JSONObject().put("text", system))))
                .put("contents", contents)
                .put("generationConfig", config)
            try {
                val json = post(model, body, client)
                return parse(json)
            } catch (e: ApiException) {
                if (thinking != null && e.status == 400 && e.message.orEmpty().contains("think", ignoreCase = true)) {
                    thinkingOk = false
                    continue
                }
                throw e
            }
        }
    }

    private fun post(model: String, body: JSONObject, client: OkHttpClient): JSONObject {
        if (Thread.currentThread().isInterrupted || prefs.key.isBlank()) throw InterruptedException()
        val url = API.newBuilder().addPathSegment("$model:generateContent").build()
        val request = Request.Builder().url(url)
            .header("x-goog-api-key", prefs.key)
            .post(body.toString().toRequestBody(JSON))
            .build()
        val call = client.newCall(request)
        val result = CompletableFuture<String>()
        if (Thread.currentThread().isInterrupted) throw InterruptedException()
        call.enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) {
                result.completeExceptionally(ApiException(0, "нет связи"))
            }

            override fun onResponse(call: Call, response: Response) {
                try {
                    response.use {
                        val source = it.body?.source()
                        if (source != null && source.request(MAX_RESPONSE_BYTES + 1)) {
                            throw ApiException(it.code, "Ответ Gemini слишком большой.")
                        }
                        val text = source?.readUtf8().orEmpty()
                        if (!it.isSuccessful) throw error(it.code, text)
                        result.complete(text)
                    }
                } catch (e: ApiException) {
                    result.completeExceptionally(e)
                } catch (_: IOException) {
                    result.completeExceptionally(ApiException(0, "нет связи"))
                } catch (_: IllegalStateException) {
                    result.completeExceptionally(ApiException(200, "Gemini вернул некорректный ответ."))
                }
            }
        })
        val text = try {
            result.get()
        } catch (e: InterruptedException) {
            call.cancel()
            throw e
        } catch (e: ExecutionException) {
            throw e.cause ?: e
        }
        return try {
            JSONObject(text)
        } catch (_: JSONException) {
            throw ApiException(200, "Gemini вернул некорректный ответ.")
        }
    }

    private fun error(code: Int, text: String): ApiException = try {
        val err = JSONObject(text).getJSONObject("error")
        var retry: Long? = null
        var daily = false
        val details = err.optJSONArray("details") ?: JSONArray()
        for (i in 0 until details.length()) {
            val detail = details.getJSONObject(i)
            val kind = detail.optString("@type")
            if (kind.endsWith("RetryInfo")) {
                retry = RETRY_DELAY.find(detail.optString("retryDelay"))?.groupValues?.get(1)?.toDoubleOrNull()?.toLong()
            } else if (kind.endsWith("QuotaFailure")) {
                val violations = detail.optJSONArray("violations") ?: JSONArray()
                for (j in 0 until violations.length()) {
                    if ("PerDay" in violations.getJSONObject(j).optString("quotaId")) daily = true
                }
            }
        }
        ApiException(code, err.optString("message"), retry, daily)
    } catch (e: Exception) {
        ApiException(code, text.take(200))
    }

    private fun parse(data: JSONObject): JSONObject {
        val candidate = data.optJSONArray("candidates")?.optJSONObject(0)
        val parts = candidate?.optJSONObject("content")?.optJSONArray("parts") ?: JSONArray()
        val text = StringBuilder()
        for (i in 0 until parts.length()) {
            val part = parts.optJSONObject(i) ?: continue
            if (!part.optBoolean("thought")) text.append(part.optString("text"))
        }
        val clean = text.toString().trim().removePrefix("```json").removePrefix("```").removeSuffix("```").trim()
        if (clean.isEmpty()) throw ApiException(200, "Gemini не вернул ответ.")
        return try {
            JSONObject(clean)
        } catch (_: JSONException) {
            throw ApiException(200, "Gemini вернул ответ в неожиданном формате.")
        }
    }

    private fun thinkingConfig(model: String, level: String): JSONObject? = when {
        level == "off" -> null
        THINKING_LEVEL.containsMatchIn(model) -> JSONObject().put("thinkingLevel", level)
        model.startsWith("gemini-2.5") -> JSONObject().put("thinkingBudget", if (level == "high") 8192 else 1024)
        else -> null
    }

    private companion object {
        const val MAX_RESPONSE_BYTES = 2L * 1024 * 1024
        val API = "https://generativelanguage.googleapis.com/v1beta/models".toHttpUrl()
        val JSON = "application/json".toMediaType()
        val RETRY_DELAY = Regex("^([\\d.]+)s")
        val THINKING_LEVEL = Regex("gemini-[3-9]")
        val CLIENT = OkHttpClient.Builder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(90, TimeUnit.SECONDS)
            .followRedirects(false)
            .build()
        val PRIMARY_CLIENT = CLIENT.newBuilder().readTimeout(12, TimeUnit.SECONDS).build()

        const val SCHEMA = """{
  "type": "OBJECT",
  "properties": {
    "heard": {"type": "STRING"},
    "thought": {"type": "STRING"},
    "actions": {
      "type": "ARRAY",
      "items": {
        "type": "OBJECT",
        "properties": {
          "type": {"type": "STRING", "enum": ["keys", "click_text", "open_app", "open_url", "search", "type", "wait"]},
          "keys": {"type": "ARRAY", "items": {"type": "STRING"}},
          "count": {"type": "INTEGER"},
          "package": {"type": "STRING"},
          "url": {"type": "STRING"},
          "query": {"type": "STRING"},
          "text": {"type": "STRING"},
          "submit": {"type": "BOOLEAN"},
          "seconds": {"type": "NUMBER"}
        },
        "required": ["type"]
      }
    },
    "done": {"type": "BOOLEAN"},
    "say": {"type": "STRING"}
  },
  "required": ["heard", "thought", "actions", "done", "say"],
  "propertyOrdering": ["heard", "thought", "actions", "done", "say"]
}"""
    }
}
