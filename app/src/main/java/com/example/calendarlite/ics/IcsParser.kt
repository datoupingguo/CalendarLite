package com.example.calendarlite.ics

/**
 * ICS 解析器:只做"反折行 -> 切成 NAME;PARAMS:VALUE -> 按 BEGIN/END 建树",
 * 不对具体属性做语义解释(语义解释在 [IcsEventCodec])。
 *
 * 这样设计是为了满足"识别不了的字段原样保留"——解析器根本不需要认识某个属性才能保留它,
 * 它只需要认识 ICS 的通用语法(行折叠、转义、BEGIN/END 嵌套)。
 *
 * 同行审查 P1 修复记录:
 * - 去除输入开头可能存在的 UTF-8 BOM(有些工具/系统导出的 ICS 文件会带这个),
 *   不去除的话第一行 "BEGIN:VCALENDAR" 会变成不认识的属性名直接报错。
 * - END 的值现在会校验和它要闭合的 BEGIN 名称一致,不一致直接报错,而不是无条件
 *   弹栈——之前的实现信任"END 后面写的是什么都无所谓",格式损坏的文件可能被
 *   悄悄解析出错误的树结构而不自知。
 * - 参数值如果用引号包住、且引号内包含字面的分号(比如 TZID="Foo;Bar",虽然少见但
 *   合法),现在不会被错误地按分号切开。
 */
object IcsParser {

    /**
     * 解析整个 ICS 文本(通常以 VCALENDAR 开头),返回顶层组件列表
     * (正常情况下只有一个 VCALENDAR,但做成 List 以防输入本身不规范)。
     */
    fun parse(icsText: String): List<IcsComponent> {
        val lines = unfold(stripBom(icsText))
        val result = mutableListOf<IcsComponent>()
        val stack = ArrayDeque<IcsComponent>()

        for (rawLine in lines) {
            if (rawLine.isBlank()) continue
            val (name, params, value) = splitLine(rawLine)

            if (name.equals("BEGIN", ignoreCase = true)) {
                val component = IcsComponent(name = value.uppercase())
                if (stack.isEmpty()) {
                    result.add(component)
                } else {
                    stack.last().children.add(component)
                }
                stack.addLast(component)
            } else if (name.equals("END", ignoreCase = true)) {
                check(stack.isNotEmpty()) { "ICS 格式错误:END 没有匹配的 BEGIN(第 $rawLine 行附近)" }
                val top = stack.last()
                check(top.name.equals(value, ignoreCase = true)) {
                    "ICS 格式错误:END:${value} 和当前未闭合的 BEGIN:${top.name} 对不上,文件结构可能损坏"
                }
                stack.removeLast()
            } else {
                val current = stack.lastOrNull()
                    ?: error("ICS 格式错误:属性出现在任何 BEGIN 之外: $rawLine")
                current.properties.add(
                    IcsProperty(name = name.uppercase(), params = params, value = unescapeText(value), rawLine = rawLine)
                )
            }
        }
        check(stack.isEmpty()) { "ICS 格式错误:存在没有闭合的 BEGIN(缺少对应 END)" }
        return result
    }

    /** 去掉文本开头可能存在的 UTF-8 BOM(U+FEFF),不去除会导致第一行解析错位。 */
    private fun stripBom(text: String): String =
        if (text.isNotEmpty() && text[0] == '\uFEFF') text.substring(1) else text

    /**
     * 反折行:RFC 5545 规定延续行以单个空格或制表符开头,要拼回上一行(去掉那个前导空白)。
     * 原始换行用 CRLF 或 LF 都要能处理(很多来源的 ICS 文件实际只有 LF)。
     */
    internal fun unfold(icsText: String): List<String> {
        val physicalLines = icsText.split("\r\n", "\n")
        val logicalLines = mutableListOf<String>()
        for (line in physicalLines) {
            if ((line.startsWith(" ") || line.startsWith("\t")) && logicalLines.isNotEmpty()) {
                logicalLines[logicalLines.lastIndex] = logicalLines.last() + line.substring(1)
            } else {
                logicalLines.add(line)
            }
        }
        return logicalLines
    }

    /** 把一行 `NAME;PARAM1=V1;PARAM2=V2:VALUE` 拆成 (name, params, value)。 */
    internal fun splitLine(line: String): Triple<String, LinkedHashMap<String, String>, String> {
        val colonIndex = findUnquotedColon(line)
        require(colonIndex >= 0) { "ICS 格式错误,属性行缺少冒号: $line" }

        val nameAndParams = line.substring(0, colonIndex)
        val value = line.substring(colonIndex + 1)

        val parts = splitRespectingQuotes(nameAndParams, ';')
        val name = parts.first()
        val params = linkedMapOf<String, String>()
        for (p in parts.drop(1)) {
            val eq = p.indexOf('=')
            if (eq > 0) {
                params[p.substring(0, eq)] = p.substring(eq + 1).trim('"')
            }
        }
        return Triple(name, params, value)
    }

    /**
     * 按分隔符切分,但跳过被双引号包住的区间里的分隔符——
     * 比如 `TZID="Foo;Bar";VALUE=DATE` 应该切成 [`TZID="Foo;Bar"`, `VALUE=DATE`],
     * 而不是在引号内的那个分号处也切一刀。
     */
    private fun splitRespectingQuotes(text: String, delimiter: Char): List<String> {
        val result = mutableListOf<String>()
        val current = StringBuilder()
        var inQuotes = false
        for (c in text) {
            when {
                c == '"' -> { inQuotes = !inQuotes; current.append(c) }
                c == delimiter && !inQuotes -> { result.add(current.toString()); current.clear() }
                else -> current.append(c)
            }
        }
        result.add(current.toString())
        return result
    }

    /** 冒号可能出现在带引号的参数值里(比如 TZID="Some:Name"),要跳过引号内的冒号。 */
    private fun findUnquotedColon(line: String): Int {
        var inQuotes = false
        for (i in line.indices) {
            when (line[i]) {
                '"' -> inQuotes = !inQuotes
                ':' -> if (!inQuotes) return i
            }
        }
        return -1
    }

    /** ICS TEXT 类型的转义规则:\\ \; \, \n 需要反转义。 */
    internal fun unescapeText(value: String): String {
        val sb = StringBuilder()
        var i = 0
        while (i < value.length) {
            val c = value[i]
            if (c == '\\' && i + 1 < value.length) {
                when (value[i + 1]) {
                    'n', 'N' -> { sb.append('\n'); i += 2 }
                    ';' -> { sb.append(';'); i += 2 }
                    ',' -> { sb.append(','); i += 2 }
                    '\\' -> { sb.append('\\'); i += 2 }
                    else -> { sb.append(c); i += 1 }
                }
            } else {
                sb.append(c); i += 1
            }
        }
        return sb.toString()
    }
}
