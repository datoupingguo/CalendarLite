package com.example.calendarlite.sync

/**
 * 一个 CalDAV 资源在同步层面需要的最小信息:
 * href(服务器上的资源路径)、etag(版本号)、ics 原始文本。
 */
data class CalDavResource(
    val href: String,
    val etag: String,
    val icsText: String
)

/** PROPFIND 返回的目录清单条目(还没拉取正文,只有 href+etag,用来和本地做 diff)。 */
data class CalDavListingEntry(
    val href: String,
    val etag: String
)

/** 单条事件同步失败/冲突的记录,给界面展示"冲突提示与处理入口"用。 */
sealed class SyncConflict {
    abstract val eventId: String
    abstract val message: String

    /** 推送/删除时服务器返回 412(etag 不匹配),说明服务器上这条已经被改过/删过。 */
    data class EtagMismatch(override val eventId: String, val href: String) : SyncConflict() {
        override val message = "这条日程在服务器上已被修改,本地的修改没有推送成功,需要手动处理"
    }

    data class NetworkError(override val eventId: String, val detail: String) : SyncConflict() {
        override val message = "网络错误,这条日程本次没有同步: $detail"
    }

    data class ParseError(override val eventId: String, val detail: String) : SyncConflict() {
        override val message = "服务器返回的日程内容解析失败,本次跳过: $detail"
    }
}

/** 一次完整同步(拉取+推送+清理)的结果汇总。 */
data class SyncResult(
    val pulledCount: Int,
    val pushedCount: Int,
    val deletedOnServerCount: Int,
    val conflicts: List<SyncConflict>
) {
    val hasConflicts: Boolean get() = conflicts.isNotEmpty()
}
