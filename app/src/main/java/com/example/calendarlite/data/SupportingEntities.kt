package com.example.calendarlite.data

import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.PrimaryKey
import java.time.LocalDate
import java.util.UUID

/**
 * 重复事件的例外日期(对应 ICS 的 EXDATE)。
 * 需求文档第5节硬性要求:EXDATE 例外日期必须生效——展开引擎在查询时会用这张表
 * 过滤掉对应日期,即使它命中重复规则也不展示/不提醒。
 */
@Entity(
    tableName = "recurrence_exceptions",
    primaryKeys = ["eventId", "exceptionDate"],
    foreignKeys = [
        ForeignKey(
            entity = EventEntity::class,
            parentColumns = ["id"],
            childColumns = ["eventId"],
            onDelete = ForeignKey.CASCADE
        )
    ]
)
data class RecurrenceExceptionEntity(
    val eventId: String,
    val exceptionDate: LocalDate
)

/**
 * 单条提醒(对应"提醒"二级页列表里勾选的每一项)。
 * 一个事件可以有多条,用来实现用户习惯的"双提醒"格式
 * (比如同时挂 BEFORE_5_MIN 和 AT_START 两条)。
 */
@Entity(
    tableName = "reminders",
    foreignKeys = [
        ForeignKey(
            entity = EventEntity::class,
            parentColumns = ["id"],
            childColumns = ["eventId"],
            onDelete = ForeignKey.CASCADE
        )
    ]
)
data class ReminderEntity(
    @PrimaryKey val id: String = UUID.randomUUID().toString(),
    val eventId: String,
    val offsetType: ReminderOffsetType,
    /** CUSTOM 类型时生效:提前多少分钟(由分钟/小时/天滚轮换算成分钟数统一存储)。 */
    val customOffsetMinutes: Int? = null
)

/**
 * 日历账户(本项目固定只有一个 Radicale 账户,表结构留出扩展空间以防后续批次接 Google/其他)。
 */
@Entity(tableName = "calendar_accounts")
data class CalendarAccountEntity(
    @PrimaryKey val id: String = UUID.randomUUID().toString(),
    /** 展示名,如"Muse提醒"。 */
    val displayName: String,
    val serverUrl: String,
    val username: String,
    /** 密码不直接存库,这里存的是 AndroidKeyStore 加密条目的引用 key,不是明文/不是可逆加密的密文。 */
    val credentialKeyAlias: String,
    /**
     * 密码加密后的密文,格式是 CredentialStore.encrypt() 返回的 "ivBase64:cipherTextBase64"。
     * 这里存的是密文(没有对应的 AndroidKeyStore 密钥就解不出明文),不是明文本身——
     * 这个字段是之前写 SyncWorker 时发现漏掉的,当时用占位空字符串顶替,现在补上。
     */
    val encryptedPasswordBlob: String,
    val colorArgb: Int
)

/**
 * 同步墓碑:本地删除一个已同步过的事件时,不直接物理删除 EventEntity,
 * 而是先打 isDeleted 标记;真正的物理清理 + 通知服务器删除,放到下一次同步时,
 * 同步成功后再把这里的墓碑记录一并清掉。
 * 这样即使同步过程中中断,也不会丢失"这条本来要删除"的意图。
 */
@Entity(tableName = "sync_tombstones")
data class SyncTombstoneEntity(
    @PrimaryKey val eventId: String,
    val syncHref: String,
    /**
     * 删除发生时本地记录的 ETag,推送删除请求时带上,服务器端据此做乐观并发校验。
     * 允许为空(A4 修复):事件有 syncHref 但当时没拿到 etag 的边界情况也要走墓碑流程,
     * 不能因为缺 etag 就放弃删除意图;为空时 DELETE 请求不带 If-Match,精度弱于带 etag 的删除。
     */
    val etagAtDeletion: String?,
    val markedAt: java.time.LocalDateTime = java.time.LocalDateTime.now()
)
