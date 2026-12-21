package tech.stpnk.notely

import org.json.JSONObject

internal object GoogleApiError {
    fun describe(httpCode: Int, body: String, accountName: String, token: String, apiKey: String = "", service: String = "Google Keep"): String {
        val error = try {
            JSONObject(body).optJSONObject("error")
        } catch (_: org.json.JSONException) {
            null
        }
        val fields = mutableListOf("$service отклонил запрос: HTTP $httpCode.")
        if (error == null) return fields.joinToString("\n")

        fun safe(value: String): String {
            var result = value
            if (token.isNotEmpty()) result = result.replace(token, "[токен]")
            if (apiKey.isNotEmpty()) result = result.replace(apiKey, "[ключ]")
            return ErrorDetails.redact(result, accountName)
        }

        error.optString("status").takeIf { it.isNotBlank() }?.let { fields.add("Статус: ${safe(it)}") }
        val reasons = mutableSetOf<String>()
        val errors = error.optJSONArray("errors")
        for (i in 0 until (errors?.length() ?: 0)) {
            errors?.optJSONObject(i)?.optString("reason")?.takeIf { it.isNotBlank() }?.let { reasons.add(safe(it)) }
        }
        val details = error.optJSONArray("details")
        for (i in 0 until (details?.length() ?: 0)) {
            details?.optJSONObject(i)?.optString("reason")?.takeIf { it.isNotBlank() }?.let { reasons.add(safe(it)) }
        }
        if (reasons.isNotEmpty()) fields.add("Причина: ${reasons.joinToString(", ")}")
        error.optString("message").takeIf { it.isNotBlank() }?.let { fields.add("Сообщение: ${safe(it)}") }
        return fields.joinToString("\n")
    }
}
