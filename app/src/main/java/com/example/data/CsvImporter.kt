package com.example.data

import java.io.BufferedReader
import java.io.InputStream
import java.io.InputStreamReader

/**
 * Lightweight CSV parser for contact import.
 * Supports headers: phone/Phone/PHONE, name/Name/NAME, and var1..var3 for template variables.
 * Falls back to positional parsing (col0=phone, col1=name) when no recognized headers exist.
 */
object CsvImporter {

    data class ImportedContact(
        val phone: String,
        val name: String,
        val var1: String = "",
        val var2: String = "",
        val var3: String = ""
    )

    /** Parse a CSV InputStream into a list of ImportedContact. */
    fun parse(inputStream: InputStream): List<ImportedContact> {
        val reader = BufferedReader(InputStreamReader(inputStream, Charsets.UTF_8))
        val lines = reader.readLines().filter { it.isNotBlank() }
        if (lines.isEmpty()) return emptyList()

        // Detect BOM character on first line
        val firstLine = lines[0].trimStart('\uFEFF')

        // Try to detect header row
        val header = firstLine.split(",").map { it.trim().lowercase().removeSurrounding("\"") }
        val hasHeader = header.any { col ->
            col.contains("phone") || col.contains("number") || col.contains("name")
        }

        val phoneIdx: Int
        val nameIdx: Int
        val var1Idx: Int
        val var2Idx: Int
        val var3Idx: Int
        val dataLines: List<String>

        if (hasHeader) {
            phoneIdx = header.indexOfFirst { it.contains("phone") || it.contains("number") || it.contains("mobile") }.coerceAtLeast(0)
            nameIdx  = header.indexOfFirst { it.contains("name") }.let { if (it == -1) 1 else it }
            var1Idx  = header.indexOfFirst { it == "var1" || it.contains("discount") || it.contains("code") || it.contains("company") }
            var2Idx  = header.indexOfFirst { it == "var2" || it.contains("city") || it.contains("product") }
            var3Idx  = header.indexOfFirst { it == "var3" }
            dataLines = lines.drop(1)
        } else {
            // No header — positional
            phoneIdx = 0
            nameIdx  = 1
            var1Idx  = 2
            var2Idx  = 3
            var3Idx  = 4
            dataLines = lines
        }

        return dataLines.mapNotNull { line ->
            val cols = parseCsvLine(line)
            if (cols.isEmpty()) return@mapNotNull null
            val phone = cols.getOrElse(phoneIdx) { "" }.trim()
            if (phone.isBlank()) return@mapNotNull null
            ImportedContact(
                phone = phone,
                name  = cols.getOrElse(nameIdx) { "Client" }.trim().ifBlank { "Client" },
                var1  = if (var1Idx >= 0) cols.getOrElse(var1Idx) { "" }.trim() else "",
                var2  = if (var2Idx >= 0) cols.getOrElse(var2Idx) { "" }.trim() else "",
                var3  = if (var3Idx >= 0) cols.getOrElse(var3Idx) { "" }.trim() else ""
            )
        }
    }

    /** RFC 4180-aware CSV line splitter (handles quoted fields with embedded commas). */
    private fun parseCsvLine(line: String): List<String> {
        val result = mutableListOf<String>()
        var inQuotes = false
        val current = StringBuilder()
        for (ch in line) {
            when {
                ch == '"' -> inQuotes = !inQuotes
                ch == ',' && !inQuotes -> {
                    result.add(current.toString())
                    current.clear()
                }
                else -> current.append(ch)
            }
        }
        result.add(current.toString())
        return result
    }
}
