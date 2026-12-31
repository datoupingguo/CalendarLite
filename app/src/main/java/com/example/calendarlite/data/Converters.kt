package com.example.calendarlite.data

import androidx.room.TypeConverter
import java.time.LocalDate
import java.time.LocalDateTime

/**
 * Room 类型转换器。只处理本项目实际用到的几种类型,
 * 不引入任何第三方日期/日历库。
 */
class Converters {

    @TypeConverter
    fun fromLocalDateTime(value: LocalDateTime?): String? = value?.toString()

    @TypeConverter
    fun toLocalDateTime(value: String?): LocalDateTime? = value?.let { LocalDateTime.parse(it) }

    @TypeConverter
    fun fromLocalDate(value: LocalDate?): String? = value?.toString()

    @TypeConverter
    fun toLocalDate(value: String?): LocalDate? = value?.let { LocalDate.parse(it) }

    @TypeConverter
    fun fromEventType(value: EventType): String = value.name

    @TypeConverter
    fun toEventType(value: String): EventType = EventType.valueOf(value)

    @TypeConverter
    fun fromEventSource(value: EventSource): String = value.name

    @TypeConverter
    fun toEventSource(value: String): EventSource = EventSource.valueOf(value)

    @TypeConverter
    fun fromRecurrenceType(value: RecurrenceType): String = value.name

    @TypeConverter
    fun toRecurrenceType(value: String): RecurrenceType = RecurrenceType.valueOf(value)

    @TypeConverter
    fun fromRecurrenceEndType(value: RecurrenceEndType): String = value.name

    @TypeConverter
    fun toRecurrenceEndType(value: String): RecurrenceEndType = RecurrenceEndType.valueOf(value)

    @TypeConverter
    fun fromReminderOffsetType(value: ReminderOffsetType): String = value.name

    @TypeConverter
    fun toReminderOffsetType(value: String): ReminderOffsetType = ReminderOffsetType.valueOf(value)
}
