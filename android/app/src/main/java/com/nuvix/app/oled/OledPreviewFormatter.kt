package com.nuvix.app.oled

/**
 * Повторює логіку перенесення рядків прошивки XIAO ESP32-C3:
 * OLED 128x64, шрифт u8g2_font_6x12_t_cyrillic (6 px/символ → 21 символ у рядку, 5 рядків на екран).
 */
object OledPreviewFormatter {
    const val MAX_CHARS_PER_LINE = 21
    const val VISIBLE_LINES = 5

    fun wrapText(rawText: String): List<String> {
        if (rawText.isEmpty()) return listOf(" ")

        val lines = mutableListOf<String>()
        var currentLine = StringBuilder()
        var pos = 0

        while (pos < rawText.length) {
            val c = rawText[pos]
            if (c == '\r') {
                pos++
                continue
            }

            if (c == '\n') {
                trimTrailingSpaces(currentLine)
                lines.add(if (currentLine.isEmpty()) " " else currentLine.toString())
                currentLine = StringBuilder()
                pos++
                continue
            }

            val isSpace = (c == ' ' || c == '\t')
            val start = pos
            while (pos < rawText.length && rawText[pos] != '\n' && rawText[pos] != '\r') {
                val curSpace = (rawText[pos] == ' ' || rawText[pos] == '\t')
                if (curSpace != isSpace) break
                pos++
            }

            val token = rawText.substring(start, pos).replace('\t', ' ')

            if (isSpace) {
                if (currentLine.isEmpty()) continue
                if (codePointCount(currentLine.toString()) + codePointCount(token) <= MAX_CHARS_PER_LINE) {
                    currentLine.append(token)
                } else {
                    trimTrailingSpaces(currentLine)
                    lines.add(currentLine.toString())
                    currentLine = StringBuilder()
                }
            } else {
                val tokenLen = codePointCount(token)
                if (codePointCount(currentLine.toString()) + tokenLen <= MAX_CHARS_PER_LINE) {
                    currentLine.append(token)
                } else {
                    if (currentLine.isNotEmpty()) {
                        trimTrailingSpaces(currentLine)
                        lines.add(currentLine.toString())
                        currentLine = StringBuilder()
                    }

                    if (tokenLen <= MAX_CHARS_PER_LINE) {
                        currentLine.append(token)
                    } else {
                        // Слово довше за 21 символ — ріжемо по цілих Unicode code points
                        var i = 0
                        while (i < token.length) {
                            val cp = token.codePointAt(i)
                            val charCount = Character.charCount(cp)
                            val ch = token.substring(i, i + charCount)
                            if (currentLine.isNotEmpty() &&
                                codePointCount(currentLine.toString()) + 1 > MAX_CHARS_PER_LINE
                            ) {
                                lines.add(currentLine.toString())
                                currentLine = StringBuilder()
                            }
                            currentLine.append(ch)
                            i += charCount
                        }
                    }
                }
            }
        }

        trimTrailingSpaces(currentLine)
        if (currentLine.isNotEmpty() || lines.isEmpty()) {
            lines.add(if (currentLine.isEmpty()) " " else currentLine.toString())
        }

        return lines
    }

    private fun codePointCount(s: String): Int = s.codePointCount(0, s.length)

    private fun trimTrailingSpaces(sb: StringBuilder) {
        while (sb.isNotEmpty() && sb[sb.length - 1] == ' ') {
            sb.deleteCharAt(sb.length - 1)
        }
    }
}
