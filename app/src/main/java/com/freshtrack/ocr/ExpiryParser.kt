package com.freshtrack.ocr

data class ParsedProduct(
    val productName: String?,
    val expiryDate: String?,
    val confidence: Confidence
)

enum class Confidence {
    HIGH,
    MEDIUM,
    LOW
}

object ExpiryParser {

    fun parse(
        text: String
    ): ParsedProduct {

        val result =
            ExpiryDateParser.extract(text)

        val productName =
            extractProductName(text)

        return ParsedProduct(
            productName = productName,
            expiryDate = result?.format(),
            confidence = result?.confidence ?: Confidence.LOW
        )
    }

    /**
     * Returns the expiry date as "dd/MM/yyyy" or "MM/yyyy" (always a 4-digit year), or null.
     * The reading logic lives in [ExpiryDateParser].
     */
    fun extractExpiryDate(
        text: String
    ): String? =
        ExpiryDateParser.extract(text)?.format()

    private fun extractProductName(
        text: String
    ): String? {

        val lines =
            normalizeLines(text)

        if (lines.isEmpty()) {
            return null
        }

        var bestCandidate: String? = null
        var bestScore = 0

        val strongProductWords = listOf(
            "FACE WASH",
            "FACIAL WASH",
            "BODY WASH",
            "CLEANSER",
            "CLEANSING",
            "SERUM",
            "MOISTURIZER",
            "MOISTURISER",
            "CREAM",
            "LOTION",
            "GEL",
            "SCRUB",
            "MASK",
            "SHAMPOO",
            "CONDITIONER",
            "TONER",
            "SUNSCREEN",
            "FACE",
            "SKIN",
            "HAIR",
            "SOAP"
        )

        val blockedWords = listOf(
            "BATCH",
            "BATCH NO",
            "B.NO",
            "LOT",
            "MRP",
            "PRICE",
            "QUANTITY",
            "NET VOL",
            "NET WT",
            "NET CONTENT",
            "CUSTOMER CARE",
            "CUSTOMERCARE",
            "TOLL FREE",
            "MARKETED BY",
            "MARKETED IN",
            "MANUFACTURED BY",
            "MANUFACTURED",
            "MANUFACTURER",
            "MANUFACTUR",
            "ADDRESS",
            "PLOT NO",
            "INDUSTRIAL AREA",
            "WARNING",
            "DIRECTIONS",
            "DIRECTIONS FOR USE",
            "STORAGE",
            "STORAGE CONDITION",
            "INGREDIENTS",
            "INGREDIENT",
            "CONTENTS",
            "FOR BEST RESULTS",
            "RINSE",
            "KEEP OUT",
            "MADE IN INDIA",
            "MADE IN",
            "LICENSE",
            "LIC NO",
            "LIC. NO",
            "REGN NO",
            "REGISTRATION",
            "WWW.",
            "HTTP",
            "@",
            "ONLY",
            "ETHYL ALCOHOL",
            "ALCOHOL",
            "Rs.",
            "RS.",
            "INCL. OF",
            "INCLUSIVE OF",
            "ALL TAXES",
            "PER ML"
        )

        for (
        line in lines.take(15)
        ) {

            if (line.length < 4) {
                continue
            }

            if (
                findDate(line) != null
            ) {
                continue
            }

            if (
                containsExpiryLabel(line)
            ) {
                continue
            }

            if (
                containsManufacturingLabel(line)
            ) {
                continue
            }

            if (
                blockedWords.any { blocked ->
                    line.contains(
                        blocked,
                        ignoreCase = true
                    )
                }
            ) {
                continue
            }

            val letters =
                line.count {
                    it.isLetter()
                }

            val digits =
                line.count {
                    it.isDigit()
                }

            if (
                letters < 4 ||
                digits > letters
            ) {
                continue
            }

            val words =
                line.split(
                    Regex("\\s+")
                ).filter {
                    it.isNotBlank()
                }

            if (words.isEmpty()) {
                continue
            }

            var score = 0

            for (
            productWord in strongProductWords
            ) {

                if (
                    line.contains(
                        productWord,
                        ignoreCase = true
                    )
                ) {
                    score += 30
                }
            }

            if (words.size <= 8) {
                score += 10
            }

            if (words.size <= 5) {
                score += 5
            }

            if (words.size > 10) {
                score -= 20
            }

            val punctuation =
                line.count {
                    !it.isLetterOrDigit() &&
                            !it.isWhitespace()
                }

            if (punctuation > 6) {
                score -= 10
            }

            if (letters >= 8) {
                score += 5
            }

            if (
                !strongProductWords.any { word ->
                    line.contains(
                        word,
                        ignoreCase = true
                    )
                }
            ) {
                score -= 15
            }

            if (
                score > bestScore
            ) {
                bestScore = score
                bestCandidate = line
            }
        }

        if (
            bestCandidate == null ||
            bestScore < 20
        ) {
            return null
        }

        var cleaned =
            bestCandidate
                .trim()

        cleaned =
            cleaned.replace(
                Regex(
                    """\s*\.?\s*MADE\s+IN\s+INDIA\s*$"""
                ),
                ""
            )
                .trim()

        cleaned =
            cleaned.replace(
                Regex("""\s+"""),
                " "
            )
                .trim()

        return cleaned.ifBlank {
            null
        }
    }

    private fun normalizeLines(
        text: String
    ): List<String> {

        return text
            .uppercase()
            .replace(
                "\r",
                ""
            )
            .lines()
            .map {
                normalizeOcrLine(it)
            }
            .map {
                it.trim()
            }
            .filter {
                it.isNotEmpty()
            }
    }

    private fun normalizeOcrLine(
        line: String
    ): String {

        return line
            .replace(
                "—",
                "-"
            )
            .replace(
                "–",
                "-"
            )
            .replace(
                Regex("""\s+"""),
                " "
            )
            .trim()
    }

    private fun containsExpiryLabel(
        text: String
    ): Boolean {

        val tokens =
            tokenize(text)

        for (token in tokens) {

            if (
                fuzzyMatches(
                    token,
                    "EXP",
                    1
                ) ||
                fuzzyMatches(
                    token,
                    "EXPIRY",
                    2
                ) ||
                fuzzyMatches(
                    token,
                    "EXPIRES",
                    2
                )
            ) {
                return true
            }
        }

        if (
            containsPhrase(
                tokens,
                "USE",
                "BY"
            )
        ) {
            return true
        }

        if (
            containsPhrase(
                tokens,
                "USE",
                "BEFORE"
            )
        ) {
            return true
        }

        if (
            containsPhrase(
                tokens,
                "BEST",
                "BEFORE"
            )
        ) {
            return true
        }

        if (
            containsPhrase(
                tokens,
                "BEST",
                "BY"
            )
        ) {
            return true
        }

        if (
            containsPhrase(
                tokens,
                "SELL",
                "BY"
            )
        ) {
            return true
        }

        if (
            containsPhrase(
                tokens,
                "CONSUME",
                "BY"
            )
        ) {
            return true
        }

        if (
            containsPhrase(
                tokens,
                "VALID",
                "UNTIL"
            )
        ) {
            return true
        }

        if (
            containsPhrase(
                tokens,
                "DISPLAY",
                "UNTIL"
            )
        ) {
            return true
        }

        if (
            containsPhrase(
                tokens,
                "FREEZE",
                "BY"
            )
        ) {
            return true
        }

        if (
            tokens.any {
                fuzzyMatches(
                    it,
                    "IMP",
                    1
                )
            }
        ) {
            return true
        }

        if (
            tokens.any {
                fuzzyMatches(
                    it,
                    "USEBY",
                    2
                )
            }
        ) {
            return true
        }

        if (
            tokens.any { it == "E" } ||
            Regex("""(^|[^A-Z])E\s*(?=\d{1,2}[/\-.])""").containsMatchIn(text)
        ) {
            return true
        }

        return false
    }

    private fun containsManufacturingLabel(
        text: String
    ): Boolean {

        val tokens =
            tokenize(text)

        for (token in tokens) {

            if (
                fuzzyMatches(
                    token,
                    "MFG",
                    1
                ) ||
                fuzzyMatches(
                    token,
                    "MFD",
                    1
                ) ||
                fuzzyMatches(
                    token,
                    "MANUFACTURING",
                    3
                ) ||
                fuzzyMatches(
                    token,
                    "MANUFACTURE",
                    3
                ) ||
                fuzzyMatches(
                    token,
                    "MANUFACTURED",
                    3
                ) ||
                fuzzyMatches(
                    token,
                    "PACKED",
                    2
                ) ||
                fuzzyMatches(
                    token,
                    "PKD",
                    1
                )
            ) {
                return true
            }
        }

        if (
            tokens.any { it == "E" } ||
            Regex("""(^|[^A-Z])E\s*(?=\d{1,2}[/\-.])""").containsMatchIn(text)
        ) {
            return true
        }

        return false
    }

    private fun tokenize(
        text: String
    ): List<String> {

        return text
            .uppercase()
            .replace(
                Regex("[^A-Z0-9/]"),
                " "
            )
            .split(
                Regex("\\s+")
            )
            .filter {
                it.isNotBlank()
            }
    }

    private fun containsPhrase(
        tokens: List<String>,
        first: String,
        second: String
    ): Boolean {

        if (
            tokens.size < 2
        ) {
            return false
        }

        for (
        i in 0 until tokens.size - 1
        ) {

            if (
                fuzzyMatches(
                    tokens[i],
                    first,
                    if (
                        first.length <= 3
                    ) {
                        1
                    } else {
                        2
                    }
                ) &&
                fuzzyMatches(
                    tokens[i + 1],
                    second,
                    if (
                        second.length <= 3
                    ) {
                        1
                    } else {
                        2
                    }
                )
            ) {
                return true
            }
        }

        return false
    }

    private fun fuzzyMatches(
        actual: String,
        expected: String,
        maxDistance: Int
    ): Boolean {

        if (
            actual == expected
        ) {
            return true
        }

        if (
            actual.isEmpty()
        ) {
            return false
        }

        if (
            kotlin.math.abs(
                actual.length -
                        expected.length
            ) > maxDistance
        ) {
            return false
        }

        return levenshteinDistance(
            actual,
            expected
        ) <= maxDistance
    }

    private fun levenshteinDistance(
        a: String,
        b: String
    ): Int {

        val dp =
            Array(
                a.length + 1
            ) {
                IntArray(
                    b.length + 1
                )
            }

        for (
        i in 0..a.length
        ) {
            dp[i][0] = i
        }

        for (
        j in 0..b.length
        ) {
            dp[0][j] = j
        }

        for (
        i in 1..a.length
        ) {

            for (
            j in 1..b.length
            ) {

                val cost =
                    if (
                        a[i - 1] ==
                        b[j - 1]
                    ) {
                        0
                    } else {
                        1
                    }

                dp[i][j] =
                    minOf(
                        dp[i - 1][j] + 1,
                        dp[i][j - 1] + 1,
                        dp[i - 1][j - 1] + cost
                    )
            }
        }

        return dp[a.length][b.length]
    }

    private fun findDate(
        text: String
    ): String? {

        Regex(
            """\b(0?[1-9]|[12][0-9]|3[01])\s*[/\-.]\s*(JAN|FEB|MAR|APR|MAY|JUN|JUL|AUG|SEP|OCT|NOV|DEC)\s*[/\-.]\s*(\d{2,4})\b"""
        )
            .find(text)
            ?.let {

                return it.value
                    .replace(
                        Regex("""[\-.]"""),
                        "/"
                    )
                    .replace(
                        " ",
                        ""
                    )
            }

        Regex(
            """\b\d{4}\s*[/\-]\s*(0?[1-9]|1[0-2])\s*[/\-]\s*(0?[1-9]|[12][0-9]|3[01])\b"""
        )
            .find(text)
            ?.let {

                return it.value
                    .replace(
                        " ",
                        ""
                    )
                    .replace(
                        "-",
                        "/"
                    )
                    .replace(
                        ".",
                        "/"
                    )
            }

        Regex(
            """\b(0?[1-9]|[12][0-9]|3[01])\s*[/\-]\s*(0?[1-9]|1[0-2])\s*[/\-]\s*(\d{2,4})\b"""
        )
            .find(text)
            ?.let {

                return it.value
                    .replace(
                        " ",
                        ""
                    )
                    .replace(
                        "-",
                        "/"
                    )
                    .replace(
                        ".",
                        "/"
                    )
            }

        Regex(
            """\b(0?[1-9]|1[0-2])\s*[/\-.]\s*(\d{2,4})\b"""
        )
            .find(text)
            ?.let {

                return it.value
                    .replace(
                        " ",
                        ""
                    )
                    .replace(
                        ".",
                        "/"
                    )
                    .replace(
                        "-",
                        "/"
                    )
            }

        Regex(
            """\b\d{4}\s+(JAN|FEB|MAR|APR|MAY|JUN|JUL|AUG|SEP|OCT|NOV|DEC)\b"""
        )
            .find(text)
            ?.let {

                return it.value.trim()
            }

        Regex(
            """\b(JAN|FEB|MAR|APR|MAY|JUN|JUL|AUG|SEP|OCT|NOV|DEC)\s*(\d{2,4})\b"""
        )
            .find(text)
            ?.let {

                val month = it.groupValues[1]
                val year = it.groupValues[2]
                return "$month $year"
            }

        return null
    }
}