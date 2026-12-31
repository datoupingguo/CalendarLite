package com.example.calendarlite.sync

import com.example.calendarlite.data.AppDatabase
import com.example.calendarlite.data.EventEntity
import com.example.calendarlite.data.EventSource
import com.example.calendarlite.data.ReminderEntity
import com.example.calendarlite.data.ReminderOffsetType
import com.example.calendarlite.data.RecurrenceExceptionEntity
import com.example.calendarlite.ics.IcsEventCodec
import com.example.calendarlite.ics.IcsEventExporter
import com.example.calendarlite.ics.IcsPatchFallbackException
import com.example.calendarlite.ics.IcsSerializer

/**
 * 同步编排:删除(墓碑) -> 拉取 -> 清理服务器已删 -> 推送。
 *
 * 核心原则(需求文档硬性要求):
 * - 单向为主:服务器已有日程拉下来;手机新建推上去;不做"持续双向维护两份"。
 * - 单条事件冲突不中断全同步:捕获 [EtagConflictException],记一条 [SyncConflict],
 *   继续处理其余事件。
 * - 删除走"墓碑"机制:本地删除先打标记(见 EventDao.markDeletedWithTombstone),
 *   同步时才真正发 DELETE 请求,成功后清理墓碑记录;服务器端已经不存在的事件,
 *   拉取阶段发现后在本地也物理清理。
 * - 导入隔离:source=IMPORTED_READONLY 的事件永远不参与推送(见 [pushLocalChanges] 的过滤)。
 *
 * 同行审查修复记录(A1-A6,详见各方法内注释):
 * - A1:拉取服务器事件时补上重复规则、提醒、EXDATE 的落库和闹钟重排。
 * - A2:只推送 localDirty=1 的事件;有原始 ICS 时走"定点 patch"导出,不整份重新生成。
 * - A3:所有 href 的存储/比较都先经过 [CalDavClient.normalizeHref] 统一成同一种形式。
 * - A4:调整执行顺序为"墓碑优先",并让拉取跳过仍有未处理墓碑的 href,不会把刚要删除
 *   的事件当成"服务器新事件"又导入回来。
 * - A5:拉取时如果本地事件有未推送的修改(localDirty=1)且服务器 etag 也变了,
 *   不覆盖本地,记一条冲突,交给用户处理,而不是静默丢弃本地修改。
 * - A6:含 RECURRENCE-ID 覆盖实例或不支持的 RRULE 的服务器事件,原文落到
 *   [RawPreservedEventEntity] 表(按 uid 去重更新,不会无限增长),冲突日志也按
 *   (eventId,message) 去重,不会每次同步都新增一行。
 *
 * 安全边界提醒(需求文档第8节):本模块只负责"同步到用户自己配置的 Radicale",
 * 不涉及、也不应该涉及"替换小米日历"或"停用 DAVx⁵"这类更改用户现有配置的动作——
 * 那些是产品/使用层面的约束,不是这个类要处理的编码问题,但写在这里提醒接手的人
 * 不要在这个类之外的地方不小心触碰这条线。
 */
class CalendarSyncManager(
    private val client: CalDavClient,
    private val calendarUrl: String,
    private val accountId: String,
    private val db: AppDatabase
) {

    suspend fun sync(): SyncResult {
        val conflicts = mutableListOf<SyncConflict>()

        // A4:先处理墓碑(真正发 DELETE),再拉取/清理/推送——
        // 这样本轮如果墓碑删除成功,服务器列表里这条已经不存在了,pull 不会把它当新事件导入;
        // 如果删除失败(412),见下面 pullFromServer 里对"仍有未处理墓碑的 href"的跳过逻辑。
        processTombstones(conflicts)

        val pendingTombstoneHrefs = db.eventDao().getAllTombstones()
            .map { CalDavClient.normalizeHref(calendarUrl, it.syncHref) }
            .toSet()

        val pulledCount = pullFromServer(conflicts, pendingTombstoneHrefs)
        val deletedOnServerCount = cleanupServerDeletedEvents(conflicts)
        val pushedCount = pushLocalChanges(conflicts)

        return SyncResult(
            pulledCount = pulledCount,
            pushedCount = pushedCount,
            deletedOnServerCount = deletedOnServerCount,
            conflicts = conflicts
        )
    }

    /** 从服务器拉取:新的/有更新的资源覆盖本地对应事件;本地没有的新建。 */
    private suspend fun pullFromServer(conflicts: MutableList<SyncConflict>, skipHrefs: Set<String>): Int {
        val listing = try {
            client.listResources(calendarUrl)
        } catch (e: Exception) {
            conflicts.add(recordConflict(SyncConflict.NetworkError(eventId = "-", detail = "拉取目录失败: ${e.message}")))
            return 0
        }

        var pulled = 0
        for (entry in listing) {
            // A4:这个 href 还挂着一个没处理完的墓碑(本轮删除失败,比如 412),
            // 说明本地"认为"它该被删掉——不要把它当成服务器的新事件再导入回来,
            // 等下一轮同步、墓碑冲突被用户处理掉之后再说。
            if (entry.href in skipHrefs) continue

            val localMatch = db.eventDao().getEventByHref(entry.href)
            if (localMatch != null && localMatch.syncEtag == entry.etag) continue // 没变化,跳过

            try {
                val resource = client.getResource(entry.href)

                // A5:本地有未推送的修改,且服务器也变了(etag 不等于我们最后一次同步到的值)——
                // 这是真正的"双向都改过"冲突,不能静默用服务器内容覆盖本地修改。
                if (localMatch != null && localMatch.localDirty && localMatch.syncEtag != entry.etag) {
                    conflicts.add(
                        recordConflict(
                            SyncConflict.EtagMismatch(eventId = localMatch.id, href = entry.href)
                        )
                    )
                    continue
                }

                // 第六轮复审修复:一个 .ics 资源理论上可以包含不止一个 VEVENT(不同 UID),
                // 之前只处理 rawPreservedGroups.first() / editableEvents.firstOrNull() 然后
                // continue,其余的会被整条跳过、静默丢失。现在把这个资源里能处理的
                // 只读保留组和可编辑事件**全部**处理一遍。
                val importResult = IcsEventCodec.import(wrapAsCalendar(resource.icsText))

                for (group in importResult.rawPreservedGroups) {
                    db.rawPreservedEventDao().upsert(
                        RawPreservedEventEntity(
                            uid = group.uid,
                            href = entry.href,
                            rawIcsText = resource.icsText,
                            reason = group.reason
                        )
                    )
                    conflicts.add(
                        recordConflict(
                            SyncConflict.ParseError(
                                eventId = "${entry.href}#${group.uid}",
                                detail = "包含当前编辑器不支持的结构,已保留原文只读展示: ${group.reason}"
                            )
                        )
                    )
                }

                for (imported in importResult.editableEvents) {
                    val matchForThisUid = if (imported.uid == localMatch?.uid) localMatch else db.eventDao().getEventByUid(imported.uid)
                    upsertFromServer(imported, entry.href, resource.etag, resource.icsText, matchForThisUid)
                    pulled++
                }
                if (importResult.editableEvents.isEmpty() && importResult.rawPreservedGroups.isEmpty()) {
                    continue
                }
            } catch (e: EtagConflictException) {
                conflicts.add(recordConflict(SyncConflict.EtagMismatch(eventId = entry.href, href = entry.href)))
            } catch (e: Exception) {
                conflicts.add(recordConflict(SyncConflict.ParseError(eventId = entry.href, detail = e.message ?: "未知错误")))
            }
        }
        return pulled
    }

    private suspend fun upsertFromServer(
        imported: IcsEventCodec.ImportedEvent,
        href: String,
        etag: String,
        rawIcsText: String,
        existing: EventEntity?
    ) {
        val normalizedHref = CalDavClient.normalizeHref(calendarUrl, href) // A3

        // A1:之前这里完全没处理重复规则和提醒,服务器上的重复事件拉下来会变成一次性事件,
        // VALARM 也从没落到 reminders 表——现在把这两块都接上。
        val recurrenceRule = imported.recurrenceRule
        val recurrenceFields = com.example.calendarlite.recurrence.RecurrenceRuleMapper.toEntityFields(recurrenceRule)

        val entity = (existing ?: EventEntity(
            uid = imported.uid,
            title = imported.title,
            startDateTime = imported.start,
            endDateTime = imported.end,
            calendarAccountId = accountId
        )).copy(
            title = imported.title,
            isAllDay = imported.isAllDay,
            startDateTime = imported.start,
            endDateTime = imported.end,
            timeZoneId = imported.timeZoneId,
            location = imported.location,
            note = imported.note,
            alarmReminderEnabled = imported.alarmReminderEnabled,
            recurrenceType = recurrenceFields.type,
            recurrenceInterval = recurrenceFields.interval,
            recurrenceDayOfMonth = recurrenceFields.dayOfMonth,
            recurrenceMonth = recurrenceFields.month,
            recurrenceDaysOfWeek = recurrenceFields.daysOfWeek,
            recurrenceEndType = recurrenceFields.endType,
            recurrenceEndDate = recurrenceFields.endDate,
            recurrenceEndCount = recurrenceFields.endCount,
            source = EventSource.CALDAV_SYNCED,
            syncHref = normalizedHref,
            syncEtag = etag,
            localDirty = false, // 刚从服务器拉下来,内容和服务器一致,不是"待推送的本地修改"
            rawIcsBlob = rawIcsText, // 保留原文,后续本地编辑推送时优先基于它做定点 patch(A2)
            updatedAt = java.time.LocalDateTime.now()
        )
        db.eventDao().insertEvent(entity)

        // A1:EXDATE 要整体覆盖,不能只增不删,否则本地失效的旧例外日期永远清不掉。
        db.eventDao().replaceExceptionDates(entity.id, imported.exceptionDates.toList())

        // A1:把 VALARM 的分钟数映射成 ReminderEntity 并整体替换。
        val reminderEntities = imported.reminderOffsetsMinutes.map { minutes -> minutesToReminderEntity(entity.id, minutes) }
        db.eventDao().replaceReminders(entity.id, reminderEntities)
    }

    private fun minutesToReminderEntity(eventId: String, minutes: Int): ReminderEntity {
        val knownType = when (minutes) {
            0 -> ReminderOffsetType.AT_START
            5 -> ReminderOffsetType.BEFORE_5_MIN
            10 -> ReminderOffsetType.BEFORE_10_MIN
            15 -> ReminderOffsetType.BEFORE_15_MIN
            30 -> ReminderOffsetType.BEFORE_30_MIN
            60 -> ReminderOffsetType.BEFORE_1_HOUR
            24 * 60 -> ReminderOffsetType.BEFORE_1_DAY
            2 * 24 * 60 -> ReminderOffsetType.BEFORE_2_DAY
            7 * 24 * 60 -> ReminderOffsetType.BEFORE_1_WEEK
            else -> ReminderOffsetType.CUSTOM
        }
        return ReminderEntity(
            eventId = eventId,
            offsetType = knownType,
            customOffsetMinutes = if (knownType == ReminderOffsetType.CUSTOM) minutes else null
        )
    }

    /** 服务器上已经没有、但本地还标着"已同步"的事件,说明是在别处(不是本机)被删除的,本地也物理清理。 */
    private suspend fun cleanupServerDeletedEvents(conflicts: MutableList<SyncConflict>): Int {
        val listing = try {
            client.listResources(calendarUrl).map { it.href }.toSet()
        } catch (e: Exception) {
            return 0 // 拉取目录已经在 pullFromServer 里报过一次错,这里不重复记
        }
        val localSynced = db.eventDao().getSyncableEvents().filter { it.source == EventSource.CALDAV_SYNCED && it.syncHref != null }
        var deleted = 0
        for (local in localSynced) {
            if (local.syncHref !in listing) {
                // 第六轮复审修复:之前不管本地是否有未推送的修改(localDirty)都直接物理删除,
                // "服务器删了、本地恰好也在改"这种情况下用户的修改会无声消失。
                // 现在 dirty 的事件不物理删,改成记一条冲突,把处理权交给用户
                // (保留本地版本,等用户看到冲突后决定是重新推送成新事件还是放弃)。
                if (local.localDirty) {
                    conflicts.add(
                        recordConflict(
                            SyncConflict.EtagMismatch(eventId = local.id, href = local.syncHref ?: "")
                        )
                    )
                } else {
                    // D4:物理删除前先取消它已经注册的闹钟,不留 AlarmManager 孤儿注册。
                    cancelAlarmsFor?.invoke(local.id)
                    db.eventDao().hardDeleteEvent(local.id)
                    deleted++
                }
            }
        }
        return deleted
    }

    /** 本机新建/修改、且不是只读导入来源、且确实有未推送修改的事件,推送到服务器。单条失败不影响其余。 */
    private suspend fun pushLocalChanges(conflicts: MutableList<SyncConflict>): Int {
        // A2:只拿 localDirty=1 的,不是全部 getSyncableEvents()——
        // 之前的版本每次同步都把刚拉下来、用户完全没碰过的事件重新导出再 PUT 回去,
        // 既没必要,还会用我们重新生成的 ICS 覆盖掉服务器原文里我们解析不到的字段。
        val candidates = db.eventDao().getDirtySyncableEvents()
        var pushed = 0
        for (event in candidates) {
            try {
                val icsText = buildIcsForEvent(event)
                val href = event.syncHref ?: generateHrefForNewEvent(event)
                val newEtag = client.putResource(href, icsText, event.syncEtag)
                db.eventDao().updateEvent(
                    event.copy(
                        syncHref = CalDavClient.normalizeHref(calendarUrl, href), // A3
                        syncEtag = newEtag,
                        source = EventSource.CALDAV_SYNCED,
                        localDirty = false, // 推送成功,内容已经和服务器一致
                        rawIcsBlob = icsText // 下次编辑时可以基于这次推送的内容做定点 patch
                    )
                )
                pushed++
            } catch (e: EtagConflictException) {
                conflicts.add(recordConflict(SyncConflict.EtagMismatch(eventId = event.id, href = event.syncHref ?: "")))
            } catch (e: Exception) {
                conflicts.add(recordConflict(SyncConflict.NetworkError(eventId = event.id, detail = e.message ?: "推送失败")))
            }
        }
        return pushed
    }

    /** 处理墓碑:本地删除且已经同步过的事件,真正发 DELETE,成功后清掉墓碑和本地记录。 */
    private suspend fun processTombstones(conflicts: MutableList<SyncConflict>) {
        val tombstones = db.eventDao().getAllTombstones()
        for (tombstone in tombstones) {
            try {
                client.deleteResource(tombstone.syncHref, tombstone.etagAtDeletion)
                db.eventDao().deleteTombstone(tombstone)
                // D4:成功删除后,把本地给这条事件注册过的闹钟也一并取消,不留孤儿注册。
                cancelAlarmsFor?.invoke(tombstone.eventId)
                db.eventDao().hardDeleteEvent(tombstone.eventId)
            } catch (e: EtagConflictException) {
                // 服务器上这条已经被改过(可能是用户在别的客户端改的),不能硬删。
                // 按硬性要求:不得删掉服务器上已被修改的版本——保留墓碑,留给用户下次手动处理。
                conflicts.add(recordConflict(SyncConflict.EtagMismatch(eventId = tombstone.eventId, href = tombstone.syncHref)))
            } catch (e: Exception) {
                conflicts.add(recordConflict(SyncConflict.NetworkError(eventId = tombstone.eventId, detail = e.message ?: "删除失败")))
            }
        }
    }

    /**
     * 可选的闹钟取消回调,由持有 Context 的调用方(SyncWorker)注入。
     * CalendarSyncManager 本身不持有 Android Context,不直接依赖 AlarmScheduler,
     * 保持这个类可以脱离 Android 环境做纯逻辑单元测试。
     */
    var cancelAlarmsFor: (suspend (eventId: String) -> Unit)? = null

    /**
     * 把冲突记录落库(按 eventId+message 去重更新),同时返回原始 SyncConflict 供本次 SyncResult 展示。
     *
     * 第六轮复审修复:之前 `SyncConflictLogEntity.create` 每次都生成 `acknowledged=false`,
     * REPLACE 写入会把用户已经点过"已处理"的记录重新翻成未处理——等于用户确认过的冲突
     * 会在下次同步时"复活"。现在写入前先查一次这条记录是否已存在且已确认,存在就保留
     * 那个确认状态,只更新时间和内容。
     */
    private suspend fun recordConflict(conflict: SyncConflict): SyncConflict {
        val candidate = SyncConflictLogEntity.create(conflict.eventId, conflict.message)
        val existing = db.syncConflictLogDao().getById(candidate.id)
        val toInsert = if (existing?.acknowledged == true) candidate.copy(acknowledged = true) else candidate
        db.syncConflictLogDao().insert(toInsert)
        return conflict
    }

    /** 把单个 VEVENT 的 ICS 文本包一层 VCALENDAR 外壳,供 IcsEventCodec.import 复用解析逻辑。 */
    private fun wrapAsCalendar(veventText: String): String {
        return if (veventText.contains("BEGIN:VCALENDAR")) veventText
        else "BEGIN:VCALENDAR\r\nVERSION:2.0\r\n$veventText\r\nEND:VCALENDAR\r\n"
    }

    /**
     * 把 EventEntity 编回 ICS 文本去推送。
     * A2 修复:如果这个事件有 rawIcsBlob(曾经从服务器拉下来过/曾经成功推送过一次),
     * 优先走"基于原文定点 patch"(只替换我们认识的字段,未知字段原样保留);
     * 完全没有 rawIcsBlob 的全新本地事件,走整份生成(本来就没有历史内容需要保留)。
     *
     * 第六轮复审修复:定点 patch 失败时,现在会先记一条用户可见的冲突,再显式兜底成
     * 整份重新生成——不再是 patchExisting 内部悄悄完成这次降级,调用方和用户都不知道。
     */
    private suspend fun buildIcsForEvent(event: EventEntity): String {
        val reminders = db.eventDao().getRemindersForEvent(event.id)
        val exceptions = db.eventDao().getExceptionDates(event.id)
        val rawBlob = event.rawIcsBlob
        return if (rawBlob != null) {
            try {
                IcsEventExporter.patchExisting(rawBlob, event, reminders, exceptions)
            } catch (e: IcsPatchFallbackException) {
                recordConflict(
                    SyncConflict.ParseError(
                        eventId = event.id,
                        detail = "无法基于服务器原文做定点修改(${e.message}),本次改为整份重新生成,原文里未知字段会被覆盖"
                    )
                )
                IcsEventExporter.export(e.event, e.reminders, e.exceptionDates)
            }
        } else {
            IcsEventExporter.export(event, reminders, exceptions)
        }
    }

    private fun generateHrefForNewEvent(event: EventEntity): String {
        val base = calendarUrl.trimEnd('/')
        return "$base/${event.uid}.ics"
    }
}
