package com.example.calendarlite.ics

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 覆盖需求文档第5.1节硬性要求的测试:
 * - 折行/反折行往返不丢字符(含中文,按字节折行不能把多字节字符切断)。
 * - EXDATE / 多个 VALARM 往返保留。
 * - RECURRENCE-ID 覆盖实例被正确识别为"原样保留、不可编辑",而不是被拆解或丢弃。
 *
 * 同样说明测试状态:这些用例写完后还没有在真实 Gradle/JVM 环境跑过,属于【未测】,
 * 等项目能跑 `./gradlew test` 了再验证。
 */
class IcsCodecTest {

    @Test
    fun `长中文备注折行后反折行完全还原`() {
        val longNote = "这是一段很长的中文备注".repeat(10) // 超过75字节,会被折多行
        val ics = buildString {
            append("BEGIN:VCALENDAR\r\n")
            append("BEGIN:VEVENT\r\n")
            append("UID:test-1\r\n")
            append("DTSTART:20260101T090000\r\n")
            append("DTEND:20260101T100000\r\n")
            append("SUMMARY:测试事件\r\n")
            append("DESCRIPTION:$longNote\r\n")
            append("END:VEVENT\r\n")
            append("END:VCALENDAR\r\n")
        }

        val parsed = IcsParser.parse(ics)
        val vevent = parsed.first().childrenNamed("VEVENT").first()
        val description = vevent.firstProperty("DESCRIPTION")!!.value
        assertEquals(longNote, description)

        // 重新序列化后再解析一遍,内容必须完全一致(往返不丢数据)
        val reserialized = IcsSerializer.serialize(parsed)
        val reparsed = IcsParser.parse(reserialized)
        val roundTripDescription = reparsed.first().childrenNamed("VEVENT").first().firstProperty("DESCRIPTION")!!.value
        assertEquals(longNote, roundTripDescription)

        // 确认折行确实发生了(验证折行逻辑真的被触发,不是没触发就"顺便"通过了测试)
        assertTrue(reserialized.lines().any { it.startsWith(" ") })
    }

    @Test
    fun `多个EXDATE和多个VALARM往返保留`() {
        val ics = buildString {
            append("BEGIN:VCALENDAR\r\n")
            append("BEGIN:VEVENT\r\n")
            append("UID:test-2\r\n")
            append("DTSTART:20260101T090000\r\n")
            append("DTEND:20260101T100000\r\n")
            append("RRULE:FREQ=WEEKLY;BYDAY=TH\r\n")
            append("EXDATE:20260108T090000\r\n")
            append("EXDATE:20260115T090000\r\n")
            append("BEGIN:VALARM\r\n")
            append("TRIGGER:-PT5M\r\n")
            append("END:VALARM\r\n")
            append("BEGIN:VALARM\r\n")
            append("TRIGGER:PT0S\r\n")
            append("END:VALARM\r\n")
            append("END:VEVENT\r\n")
            append("END:VCALENDAR\r\n")
        }

        val result = IcsEventCodec.import(ics)
        assertEquals(1, result.editableEvents.size)
        assertTrue(result.rawPreservedGroups.isEmpty())

        val event = result.editableEvents.first()
        assertEquals(2, event.exceptionDates.size)
        assertEquals(listOf(5, 0), event.reminderOffsetsMinutes)
    }

    @Test
    fun `RECURRENCE-ID覆盖实例被标记为原样保留不可编辑`() {
        val ics = buildString {
            append("BEGIN:VCALENDAR\r\n")
            append("BEGIN:VEVENT\r\n")
            append("UID:test-3\r\n")
            append("DTSTART:20260101T090000\r\n")
            append("DTEND:20260101T100000\r\n")
            append("RRULE:FREQ=DAILY\r\n")
            append("END:VEVENT\r\n")
            append("BEGIN:VEVENT\r\n")
            append("UID:test-3\r\n")
            append("RECURRENCE-ID:20260103T090000\r\n")
            append("DTSTART:20260103T140000\r\n") // 这一次被单独改到了下午
            append("DTEND:20260103T150000\r\n")
            append("END:VEVENT\r\n")
            append("END:VCALENDAR\r\n")
        }

        val result = IcsEventCodec.import(ics)
        assertEquals(0, result.editableEvents.size)
        assertEquals(1, result.rawPreservedGroups.size)
        assertEquals("test-3", result.rawPreservedGroups.first().uid)
        // 两个 VEVENT(主规则 + 覆盖实例)都要原样留在保留组里,一个都不能丢
        assertEquals(2, result.rawPreservedGroups.first().components.size)
    }

    @Test
    fun `不认识的RRULE组合转入原样保留而不是硬凑规则`() {
        val ics = buildString {
            append("BEGIN:VCALENDAR\r\n")
            append("BEGIN:VEVENT\r\n")
            append("UID:test-4\r\n")
            append("DTSTART:20260101T090000\r\n")
            append("DTEND:20260101T100000\r\n")
            append("RRULE:FREQ=YEARLY;BYYEARDAY=100\r\n")
            append("END:VEVENT\r\n")
            append("END:VCALENDAR\r\n")
        }

        val result = IcsEventCodec.import(ics)
        assertEquals(0, result.editableEvents.size)
        assertEquals(1, result.rawPreservedGroups.size)
    }
}
