package tech.stpnk.notely

internal object ErrorDetails {
    fun redact(message: String, accountName: String): String = message
        .replace(accountName, "[аккаунт]", ignoreCase = true)
        .replace(Regex("https?://\\S+", RegexOption.IGNORE_CASE), "[ссылка]")
        .replace(Regex("[A-Za-z0-9._%+-]+@[A-Za-z0-9.-]+\\.[A-Za-z]{2,}"), "[адрес]")
        .replace(Regex("[A-Za-z0-9_+/=-]{24,}")) { match ->
            if (match.value.length <= 80 && match.value.matches(Regex("[A-Z]{2,}(?:_[A-Z]{2,})+"))) {
                match.value
            } else {
                "[скрыто]"
            }
        }
        .replace(Regex("[\\r\\n\\t]+"), " ")
        .take(240)
}
