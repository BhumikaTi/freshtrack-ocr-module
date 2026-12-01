package com.freshtrack.ocr

object UserNames {
    fun firstName(savedName: String?, email: String?): String? {
        fromName(savedName)?.let { return it }
        return fromEmail(email)
    }

    private fun fromName(name: String?): String? {
        val first = name?.trim()?.split(Regex("\\s+"))?.firstOrNull().orEmpty()
        return clean(first)
    }

    private fun fromEmail(email: String?): String? {
        val local = email?.substringBefore('@')?.trim().orEmpty()
        val first = local.split(Regex("[^A-Za-z]+")).firstOrNull { it.isNotEmpty() }.orEmpty()
        return clean(first)
    }

    private fun clean(word: String): String? {
        val letters = word.filter { it.isLetter() }
        if (letters.length < 2 || letters.length > 20) return null
        return letters.lowercase().replaceFirstChar { it.uppercase() }
    }
}