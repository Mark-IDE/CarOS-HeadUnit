package com.caros.headunit.ui.dashboard

import com.caros.headunit.ui.dashboard.carthemes.CarTheme
import com.zyfzsi.ninebotdash.core.telemetry.DashboardTheme

/**
 * 画廊里一格主题的引用：要么是上游那 27 套，要么是 CarOS 自研的几套。
 *
 * 单独抽一层是因为两边的类型完全不同（上游是 GPL 的枚举 + 渲染器，自研是我们自己的
 * 枚举 + android.graphics），但画廊、缩略图缓存、持久化只需要 id 和几个展示字段。
 */
sealed class DashThemeRef {

    abstract val id: String
    abstract val displayName: String
    abstract val metaLine: String
    abstract val shortTag: String
    abstract val animated: Boolean
    abstract val isCarTheme: Boolean
    abstract val needsMap: Boolean
    abstract val needsGear: Boolean

    data class Upstream(val theme: DashboardTheme) : DashThemeRef() {
        override val id: String get() = theme.rawValue
        override val displayName: String get() = theme.displayName
        override val metaLine: String get() = "${theme.author} · ${if (theme.isCommunity) "社区" else "官方"}"
        override val shortTag: String get() = theme.shortTag
        override val animated: Boolean get() = theme.capabilities.isContinuousDynamic
        override val isCarTheme: Boolean get() = false
        override val needsMap: Boolean get() = theme.capabilities.usesFullScreenMap
        override val needsGear: Boolean get() = theme.capabilities.requiresNinebotBLE
    }

    data class Car(val theme: CarTheme) : DashThemeRef() {
        override val id: String get() = theme.id
        override val displayName: String get() = theme.displayName
        override val metaLine: String get() = "@CarOS · 自研"
        override val shortTag: String get() = theme.tag
        // 自研主题都带持续动效（脉冲环、火星、卫星），走满帧率渲染
        override val animated: Boolean get() = true
        override val isCarTheme: Boolean get() = true
        override val needsMap: Boolean get() = false
        override val needsGear: Boolean get() = false
    }

    companion object {
        /** 自研主题排在画廊最前面，方便一眼看到；这是本机原创的那几套。 */
        val all: List<DashThemeRef> = buildList {
            CarTheme.entries.forEach { add(Car(it)) }
            DashboardTheme.entries.forEach { add(Upstream(it)) }
        }

        fun byId(raw: String?): DashThemeRef? {
            if (raw.isNullOrBlank()) return null
            CarTheme.byId(raw)?.let { return Car(it) }
            return DashboardTheme.fromRaw(raw)?.let { Upstream(it) }
        }
    }
}
