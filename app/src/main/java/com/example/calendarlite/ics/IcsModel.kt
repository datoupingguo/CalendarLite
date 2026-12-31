package com.example.calendarlite.ics

/**
 * ICS(RFC 5545)的最小通用模型:只建模"结构",不建模"语义"。
 *
 * 设计出发点(对应需求文档第5.1节硬性要求——往返不丢数据):
 * 不管认不认识某个属性/组件,都原样保留它的"结构位置"和"原始文本行"。
 * 真正要编辑的字段(标题、时间、重复规则等)通过语义层([IcsEventCodec])
 * 去定点替换某个 [IcsProperty] 的 value,其余所有属性(包括我们完全不认识的
 * X- 自定义字段、未来版本新增的字段)在序列化时原样吐出来,不会因为"不认识"
 * 就被丢弃或重新格式化。
 */

/**
 * 一条属性,如 `SUMMARY;LANGUAGE=zh-CN:买菜`。
 *
 * @param name 属性名(大写,如 "SUMMARY")
 * @param params 参数表,保留原始大小写和顺序(LinkedHashMap)
 * @param value 已经反转义、反折行之后的值
 * @param rawLine 原始的、未反转义的单行文本(折行已合并,但转义字符原样保留)。
 *                只要这条属性没有被语义层显式修改过,序列化时优先原样吐出这个值,
 *                保证"没碰过的字段位级不变"。
 */
data class IcsProperty(
    val name: String,
    val params: LinkedHashMap<String, String> = linkedMapOf(),
    var value: String,
    var rawLine: String? = null
) {
    /** 语义层改了这条属性的值之后调用,清掉 rawLine,强制下次序列化时按 name+params+value 重新生成。 */
    fun markModified() {
        rawLine = null
    }
}

/**
 * 一个组件,如 VEVENT / VALARM / VTIMEZONE / VCALENDAR。
 * 子组件保持原始出现顺序(比如一个 VEVENT 下可能有多个 VALARM,顺序要保留)。
 */
data class IcsComponent(
    val name: String,
    val properties: MutableList<IcsProperty> = mutableListOf(),
    val children: MutableList<IcsComponent> = mutableListOf()
) {
    fun firstProperty(name: String): IcsProperty? = properties.firstOrNull { it.name.equals(name, ignoreCase = true) }

    fun allProperties(name: String): List<IcsProperty> = properties.filter { it.name.equals(name, ignoreCase = true) }

    fun childrenNamed(name: String): List<IcsComponent> = children.filter { it.name.equals(name, ignoreCase = true) }
}
