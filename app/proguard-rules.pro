# CalendarLite 的 ProGuard / R8 规则。

# 第三轮复审指出 app/build.gradle.kts 里 release 构建类型引用了这个文件但文件不存在,
# release 构建会直接失败——这里先补一个保守的空规则集,能让构建跑通;
# 具体业务类要不要加 -keep 规则(比如 Room 生成的类、反射用到的类),
# 等真的跑一次 release 构建遇到混淆导致的运行时问题再按报错针对性补。

# Room 的 Entity/Dao 大多通过注解处理器生成代码,一般不需要手动 keep,
# 但如果 release 包运行时出现 Room 相关的 ClassNotFoundException,优先检查这里。

# Kotlin 相关的默认规则由 AGP/Kotlin 插件自动合并,这里不重复声明。
