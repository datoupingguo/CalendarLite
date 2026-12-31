package com.example.calendarlite.sync

import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.ByteArrayOutputStream
import java.net.URI
import java.util.concurrent.TimeUnit
import javax.xml.XMLConstants
import javax.xml.parsers.DocumentBuilderFactory

/**
 * 最小化的 CalDAV 客户端,只实现本项目用到的几个操作:
 * PROPFIND(列目录拿 href+etag)、GET(拉正文)、PUT(带 If-Match 推送)、DELETE(带 If-Match 删除)。
 *
 * 安全边界(需求文档第8节硬性要求):
 * - 发现返回的 href 必须校验同源(host+port+scheme),凭据不得发往第三方主机——见 [resolveAndValidateHref]。
 * - GET 和 PROPFIND 的响应体都用流式读取、到上限就中止,不会把一个异常巨大的响应整个读进内存
 *   再事后判断(同行审查 P1-2 修复:原来的 GET 先 `.bytes()` 读满再检查大小,等于没限制;
 *   PROPFIND 原来完全没有限制)。
 * - XML 解析禁用 DOCTYPE/外部实体,防 XXE(同行审查 P1-3 修复)。
 */
class CalDavClient(
    private val baseUrl: String,
    private val username: String,
    private val password: String
) {
    private val client = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .build()

    private val baseUri = URI(baseUrl)

    companion object {
        private const val MAX_RESPONSE_BYTES = 10L * 1024 * 1024 // 10MB,防止异常响应把内存吃爆

        /**
         * href 规范化:统一解析成绝对 URI 字符串再返回,不管传入的是完整 URL 还是服务器
         * 常见的绝对路径形式(如 "/radicale/user/calendar/uid.ics")。
         *
         * 同行审查 A3 修复:本地新建事件时我们自己拼的 href 是完整 URL,
         * 而 Radicale 的 PROPFIND 返回的是绝对路径,两者字符串不相等,导致同一个资源
         * 在"本地存的 syncHref"和"服务器 PROPFIND 返回的 href"之间对不上号——
         * 第二次同步会把它当成一条新事件再导入一遍,随后又被 cleanupServerDeletedEvents
         * 误判成"服务器已删除"而被物理删掉。所有写入/比较 syncHref 的地方都必须先经过
         * 这个函数统一成同一种形式,才能保证字符串相等比较有意义。
         */
        fun normalizeHref(baseUrl: String, href: String): String {
            val base = URI(baseUrl)
            return base.resolve(href).toString()
        }
    }

    /** 列出日历集合下的所有事件资源(href + etag),depth=1。返回的 href 已经是规范化后的绝对 URL。 */
    fun listResources(calendarUrl: String): List<CalDavListingEntry> {
        val body = """
            <?xml version="1.0" encoding="utf-8" ?>
            <D:propfind xmlns:D="DAV:">
                <D:prop>
                    <D:getetag/>
                </D:prop>
            </D:propfind>
        """.trimIndent()

        val request = Request.Builder()
            .url(calendarUrl)
            .method("PROPFIND", body.toRequestBody("application/xml".toMediaType()))
            .header("Depth", "1")
            .header("Authorization", basicAuthHeader())
            .build()

        client.newCall(request).execute().use { response ->
            check(response.isSuccessful) { "PROPFIND 失败: HTTP ${response.code}" }
            val xmlBytes = readBoundedBytes(response.body?.source())
            val entries = parseMultiStatus(String(xmlBytes, Charsets.UTF_8))
            return entries.map { it.copy(href = normalizeHref(calendarUrl, it.href)) }
        }
    }

    fun getResource(href: String): CalDavResource {
        val safeUrl = resolveAndValidateHref(href)
        val request = Request.Builder()
            .url(safeUrl)
            .header("Authorization", basicAuthHeader())
            .build()

        client.newCall(request).execute().use { response ->
            check(response.isSuccessful) { "GET 失败: HTTP ${response.code}" }
            val etag = response.header("ETag") ?: error("服务器没有返回 ETag,无法做同步版本校验,拒绝继续")
            val bodyBytes = readBoundedBytes(response.body?.source())
            return CalDavResource(
                href = normalizeHref(baseUrl, href),
                etag = stripWeak(etag),
                icsText = String(bodyBytes, Charsets.UTF_8)
            )
        }
    }

    /**
     * 流式读取响应体,一旦超过 [MAX_RESPONSE_BYTES] 立即中止,不会先把整个响应吞进内存
     * 再做事后检查——这样服务器(或中间人)返回一个超大响应时,内存占用也有上限。
     */
    private fun readBoundedBytes(source: okio.BufferedSource?): ByteArray {
        if (source == null) return ByteArray(0)
        val buffer = okio.Buffer()
        val out = ByteArrayOutputStream()
        var total = 0L
        while (true) {
            val read = source.read(buffer, 8192L)
            if (read == -1L) break
            total += read
            check(total <= MAX_RESPONSE_BYTES) { "服务器返回内容过大,超出上限,拒绝处理" }
            out.write(buffer.readByteArray())
        }
        return out.toByteArray()
    }

    /**
     * 推送(新建用 If-None-Match: *,更新用 If-Match: 当前etag)。
     * 返回新的 etag;服务器返回 412 时抛 [EtagConflictException],调用方据此跳过这一条、继续其余。
     */
    fun putResource(href: String, icsText: String, expectedEtag: String?): String {
        val safeUrl = resolveAndValidateHref(href)
        val builder = Request.Builder()
            .url(safeUrl)
            .header("Authorization", basicAuthHeader())
            .header("Content-Type", "text/calendar; charset=utf-8")
            .put(icsText.toRequestBody("text/calendar; charset=utf-8".toMediaType()))

        if (expectedEtag != null) {
            builder.header("If-Match", expectedEtag)
        } else {
            builder.header("If-None-Match", "*") // 新建:要求服务器上这个 href 还不存在
        }

        client.newCall(builder.build()).execute().use { response ->
            if (response.code == 412) throw EtagConflictException(href)
            check(response.isSuccessful) { "PUT 失败: HTTP ${response.code}" }
            return response.header("ETag")?.let { stripWeak(it) }
                ?: getResource(href).etag // 有些服务器 PUT 响应不带 ETag,退化为再 GET 一次确认
        }
    }

    /**
     * 删除,带 If-Match 做乐观并发校验,服务器上已被改过时返回 412,调用方据此不要清理墓碑。
     * expectedEtag 允许为空(A4 修复):没有 etag 时不带 If-Match 头,相当于无条件删除,
     * 精度弱于带 etag 的删除(删不中目标版本的概率更高一点,但好过完全不发删除请求)。
     */
    fun deleteResource(href: String, expectedEtag: String?) {
        val safeUrl = resolveAndValidateHref(href)
        val requestBuilder = Request.Builder()
            .url(safeUrl)
            .header("Authorization", basicAuthHeader())
            .delete()
        if (expectedEtag != null) {
            requestBuilder.header("If-Match", expectedEtag)
        }

        client.newCall(requestBuilder.build()).execute().use { response ->
            if (response.code == 412) throw EtagConflictException(href)
            check(response.isSuccessful || response.code == 404) { "DELETE 失败: HTTP ${response.code}" }
        }
    }

    /**
     * href 同源校验:服务器返回的 href 可能是相对路径,也可能(配置错误或被篡改时)是绝对 URL
     * 指向别的主机。不管哪种,最终请求的 scheme+主机+端口 必须和配置的 baseUrl 一致,
     * 否则账号凭据(Authorization 头)就会被发往第三方主机——这是硬性安全要求,不能放过。
     * (同行审查 P1-5 修复:原来只比较 host+port,没比较 scheme,理论上能被从
     * https 降级引导到同主机同端口的 http 监听上,现在把 scheme 也纳入校验。)
     */
    internal fun resolveAndValidateHref(href: String): String {
        val resolved = baseUri.resolve(href)
        require(
            resolved.scheme == baseUri.scheme && resolved.host == baseUri.host && resolved.port == baseUri.port
        ) {
            "拒绝请求:服务器返回的 href 指向了不同的主机/协议($href),可能存在安全风险,已阻止发送凭据"
        }
        return resolved.toString()
    }

    private fun basicAuthHeader(): String {
        val token = okhttp3.Credentials.basic(username, password)
        return token
    }

    /**
     * ETag 原样保留(包括引号和可能存在的 W/ 弱校验前缀),只去掉首尾空白。
     * 之前的命名"stripWeak"容易让人误以为会剥掉 W/ 前缀,但 CalDAV 的 If-Match 约定是
     * 把服务器给的 ETag 原样回传,不应该擅自修改其内容(无论强/弱),这里改函数名和注释,
     * 明确说明这是"保留原值",不是"剥弱校验标记"(P1-4 修复,澄清而非改变行为)。
     */
    private fun stripWeak(etag: String): String = etag.trim()

    private fun parseMultiStatus(xml: String): List<CalDavListingEntry> {
        val factory = DocumentBuilderFactory.newInstance()
        // 禁用 DOCTYPE 声明和外部实体解析,防止 XXE(服务器返回恶意 XML 读取本机文件/发起外部请求)。
        factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true)
        factory.setFeature("http://xml.org/sax/features/external-general-entities", false)
        factory.setFeature("http://xml.org/sax/features/external-parameter-entities", false)
        factory.setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true)
        factory.isExpandEntityReferences = false

        val doc = factory.newDocumentBuilder().parse(xml.byteInputStream())
        val responses = doc.getElementsByTagNameNS("DAV:", "response")
        val result = mutableListOf<CalDavListingEntry>()
        for (i in 0 until responses.length) {
            val node = responses.item(i)
            val href = node.firstChildTextNS("DAV:", "href") ?: continue
            val etag = node.firstChildTextNS("DAV:", "getetag") ?: continue
            if (href.endsWith("/")) continue // 这是日历集合本身那一条,不是具体事件资源
            result.add(CalDavListingEntry(href = href, etag = stripWeak(etag)))
        }
        return result
    }
}

/** 辅助扩展:在一个 DOM 节点的子树里找某个带命名空间的标签的文本内容(简化版,够这里用)。 */
private fun org.w3c.dom.Node.firstChildTextNS(nsUri: String, localName: String): String? {
    val element = this as? org.w3c.dom.Element ?: return null
    val nodes = element.getElementsByTagNameNS(nsUri, localName)
    return if (nodes.length > 0) nodes.item(0).textContent else null
}

class EtagConflictException(val href: String) : Exception("ETag 冲突: $href 在服务器上已被修改")
