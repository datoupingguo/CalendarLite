package com.example.calendarlite.ics

/**
 * ICS 序列化器:把 [IcsComponent] 树重新吐成符合 RFC 5545 的文本。
 *
 * 硬性要求:长行按 RFC 折行(75字节,不是75个字符——中文字符在 UTF-8 下是3字节,
 * 必须按字节数折、且不能把一个多字节字符从中间切断,否则生成的文件会乱码)。
 *
 * 同行审查 A8 修复:
 * - 之前 [escapeText] 对所有属性统一生效,把 RRULE/EXDATE 这类"结构性使用分号/逗号"的
 *   属性值也转义成了 `FREQ=WEEKLY\;BYDAY=MO\,TU` 这种非法 ICS。现在只有 TEXT 类型的属性
 *   (SUMMARY/DESCRIPTION/LOCATION 等)才转义,RRULE/EXDATE/DTSTART/DTEND/TRIGGER/UID/
 *   DTSTAMP/SEQUENCE 等一律原样写出。
 * - 折行按真实 Unicode 码点(而不是 UTF-16 char)计算字节数,代理对(emoji 等 4 字节字符)
 *   不会被从中间切断;之前按"每个 char 都当3字节算"的简化在代理对场景下是错的
 *   (一个代理对由2个 char 组成,实际是1个4字节的码点,不是2个3字节)。
 */
object IcsSerializer {

    private const val MAX_OCTETS_PER_LINE = 75

    /** 只有这些属性的值会做 TEXT 转义(\\ \; \, \n)。不在这个集合里的属性原样写出。 */
    private val TEXT_PROPERTIES = setOf(
        "SUMMARY", "DESCRIPTION", "LOCATION", "COMMENT", "CATEGORIES", "CONTACT"
    )

    fun serialize(components: List<IcsComponent>): String {
        val sb = StringBuilder()
        for (component in components) {
            writeComponent(component, sb)
        }
        return sb.toString()
    }

    private fun writeComponent(component: IcsComponent, sb: StringBuilder) {
        appendFolded(sb, "BEGIN:${component.name}")
        for (property in component.properties) {
            appendFolded(sb, renderProperty(property))
        }
        for (child in component.children) {
            writeComponent(child, sb)
        }
        appendFolded(sb, "END:${component.name}")
    }

    /**
     * 优先原样吐出 rawLine(语义层没碰过的属性),这是保证"没动过的字段位级不变"的关键;
     * 只有被语义层显式 markModified() 过的属性才重新按 name+params+value 拼。
     */
    private fun renderProperty(property: IcsProperty): String {
        property.rawLine?.let { return it }

        val sb = StringBuilder(property.name)
        for ((k, v) in property.params) {
            sb.append(';').append(k).append('=').append(v)
        }
        sb.append(':')
        if (property.name.uppercase() in TEXT_PROPERTIES) {
            sb.append(escapeText(property.value))
        } else {
            sb.append(property.value)
        }
        return sb.toString()
    }

    internal fun escapeText(value: String): String {
        return value
            .replace("\\", "\\\\")
            .replace(";", "\\;")
            .replace(",", "\\,")
            .replace("\n", "\\n")
    }

    /**
     * 按 UTF-8 字节数折行,折行点不能切断一个完整的 Unicode 码点(含代理对组成的
     * 4字节字符,比如常见 emoji)。延续行以一个空格开头(RFC 5545 允许空格或 tab,
     * 这里固定用空格)。
     */
    internal fun appendFolded(sb: StringBuilder, logicalLine: String) {
        val totalOctets = utf8OctetLength(logicalLine)
        if (totalOctets <= MAX_OCTETS_PER_LINE) {
            sb.append(logicalLine).append("\r\n")
            return
        }

        var start = 0
        var first = true
        while (start < logicalLine.length) {
            val limit = if (first) MAX_OCTETS_PER_LINE else MAX_OCTETS_PER_LINE - 1 // 延续行开头的空格占1字节
            val end = findSafeCutIndex(logicalLine, start, limit)
            val chunk = logicalLine.substring(start, end)
            if (first) {
                sb.append(chunk).append("\r\n")
            } else {
                sb.append(' ').append(chunk).append("\r\n")
            }
            start = end
            first = false
        }
    }

    private fun utf8OctetLength(text: String): Int {
        var total = 0
        var i = 0
        while (i < text.length) {
            val cp = text.codePointAt(i)
            total += utf8OctetCountForCodePoint(cp)
            i += Character.charCount(cp)
        }
        return total
    }

    /** 在不超过 maxOctets 字节的前提下,找到离 start 最远、且不切断任何完整码点的结束下标(按 char 下标)。 */
    private fun findSafeCutIndex(text: String, start: Int, maxOctets: Int): Int {
        var octets = 0
        var index = start
        while (index < text.length) {
            val cp = text.codePointAt(index)
            val cpOctets = utf8OctetCountForCodePoint(cp)
            if (octets + cpOctets > maxOctets) break
            octets += cpOctets
            index += Character.charCount(cp)
        }
        // 保险:如果连一个完整码点都放不下(maxOctets < 4 时理论上可能发生),
        // 至少前进一个完整码点,避免死循环,不会切断代理对。
        if (index == start) {
            val cp = text.codePointAt(start)
            index = start + Character.charCount(cp)
        }
        return index
    }

    private fun utf8OctetCountForCodePoint(codePoint: Int): Int = when {
        codePoint <= 0x7F -> 1
        codePoint <= 0x7FF -> 2
        codePoint <= 0xFFFF -> 3
        else -> 4 // 代理对组成的增补平面字符(常见 emoji)在 UTF-8 下是4字节
    }
}
