package com.freshtrack.ocr

import java.util.Locale

object QuantityUnits {
    const val DEFAULT = "unit"

    data class Option(val code: String, val label: String, val suffix: String, val step: Double)

    val OPTIONS = listOf(
        Option("unit", "Qty", "", 1.0),
        Option("pcs", "Pieces", " pcs", 1.0),
        Option("pack", "Packs", " packs", 1.0),
        Option("kg", "kg", " kg", 0.5),
        Option("g", "g", " g", 100.0),
        Option("l", "Litres", " L", 0.5),
        Option("ml", "ml", " ml", 100.0)
    )

    fun option(code: String?): Option = OPTIONS.firstOrNull { it.code == code } ?: OPTIONS.first()

    fun labelFor(code: String?): String = option(code).label

    fun codeFor(label: String): String = OPTIONS.firstOrNull { it.label == label }?.code ?: DEFAULT

    fun labels(): List<String> = OPTIONS.map { it.label }

    fun step(code: String?): Double = option(code).step

    fun parse(text: String): Double? {
        val value = text.trim().replace(',', '.').toDoubleOrNull() ?: return null
        if (value.isNaN() || value <= 0.0 || value > 99999.0) return null
        return Math.round(value * 100.0) / 100.0
    }

    fun number(value: Double): String {
        if (value % 1.0 == 0.0) return value.toLong().toString()
        return String.format(Locale.ENGLISH, "%.2f", value).trimEnd('0').trimEnd('.')
    }

    fun format(value: Double, code: String?): String = number(value) + option(code).suffix

    fun showStock(value: Double, code: String?): Boolean = option(code).code != DEFAULT || value > 1.0
}