package io.github.hyperisland.xposed.hook.SystemUI.BackGround

import io.github.hyperisland.xposed.hook.SystemUI.BackGround.Blur.SystemUiReflection.findMethod
import android.graphics.*
import android.view.View
import android.view.ViewGroup
import io.github.hyperisland.xposed.hook.SystemUI.BackGround.Blur.model.IslandType as BlurIslandType
import java.util.Collections
import java.util.WeakHashMap

/** island 类型枚举 */
internal enum class IslandType(val blurType: BlurIslandType) {
    SMALL(BlurIslandType.SMALL),
    BIG(BlurIslandType.BIG),
    EXPAND(BlurIslandType.EXPAND),
}

internal class IslandBackgroundTargets(private val lastIslandType: () -> IslandType?) {
    val managedContentTypes = Collections.synchronizedMap(
        WeakHashMap<Any, IslandType>()
    )

    fun resolveTypeForBackgroundView(backgroundView: View): IslandType? {
        val root = backgroundView as? ViewGroup ?: return null
        val contentView = findRealContentView(root) ?: return null
        val state = runCatching {
            findMethod(contentView.javaClass, "getState")?.invoke(contentView)
        }.getOrNull()
        val resolvedState = resolveIslandType(
            state?.javaClass?.simpleName.orEmpty(),
            state?.javaClass?.name.orEmpty(),
        )
        val visibleType = if (resolvedState == null) {
            sequenceOf(
                IslandType.EXPAND to "getExpandedView",
                IslandType.BIG to "getBigIslandView",
                IslandType.SMALL to "getSmallIslandView",
            ).firstOrNull { (_, getterName) ->
                val child = runCatching {
                    findMethod(contentView.javaClass, getterName)?.invoke(contentView) as? View
                }.getOrNull()
                child?.visibility == View.VISIBLE && child.alpha > 0f
            }?.first
        } else {
            null
        }
        val currentType = resolvedState ?: visibleType
        if (currentType != null) managedContentTypes[contentView] = currentType
        return currentType ?: managedContentTypes[contentView]
    }

    fun findRealContentView(root: ViewGroup): Any? {
        val stack = ArrayDeque<ViewGroup>()
        stack.add(root)
        while (stack.isNotEmpty()) {
            val group = stack.removeFirst()
            for (index in 0 until group.childCount) {
                val child = group.getChildAt(index)
                if (child.javaClass.name ==
                    "miui.systemui.dynamicisland.window.content.DynamicIslandContentView"
                ) return child
                if (child is ViewGroup) stack.add(child)
            }
        }
        return null
    }

    /**
     * 精准清除当前岛类型主视图的暗色遮罩。
     *
     * ★ 与旧版 clearChildBackgrounds 不同：只清除匹配当前类型的那一个主视图，
     *   绝不触碰其他类型的视图。container 由 hookContainerScheduleUpdate 单独处理。
     *
     * View 层级：
     *   DynamicIslandBackgroundView (bgView)
     *     └── DynamicIslandContentView (contentView)
     *          ├── smallIslandView  → 只在 type=SMALL 时清除
     *          ├── bigIslandView    → 只在 type=BIG 时清除
     *          ├── expandedView     → 只在 type=EXPAND 时清除
     *          └── container        → 不在此处处理，由 hookContainerScheduleUpdate 处理
     */

    fun resolveIslandType(simpleName: String, fullName: String): IslandType? {
        return when (simpleName) {
            "SmallIsland" -> IslandType.SMALL
            "BigIsland", "ShowOnceBigIsland" -> IslandType.BIG
            "Expanded", "AppExpanded", "MiniWindowExpanded",
            "SubAppExpanded", "SubMiniWindowExpanded" -> IslandType.EXPAND
            else -> when {
                fullName.contains("SmallIsland") -> IslandType.SMALL
                fullName.contains("BigIsland") -> IslandType.BIG
                fullName.contains("Expanded") -> IslandType.EXPAND
                else -> null
            }
        }
    }

    /**
     * 通过 View 的类名/资源名判断它属于哪个岛类型。
     *
     * 精确映射（来自 JADX DynamicIslandViewBinding）：
     *   - DynamicIslandBigIslandView → BIG
     *   - DynamicIslandExpandedView → EXPAND
     *   - small_island_view (FrameLayout) → SMALL
     *   - container → 跟随当前岛类型（lastIslandType）
     *   - island_content → 无法确定，不处理
     *   - 其他 → 无法确定，不处理
     */
    fun getIslandTypeForView(view: View): IslandType? {
        val className = view.javaClass.name
        return when {
            className.contains("BigIslandView") -> IslandType.BIG
            className.contains("ExpandedView") -> IslandType.EXPAND
            else -> {
                val resName = try {
                    view.resources?.getResourceEntryName(view.id) ?: ""
                } catch (_: Exception) { "" }
                when {
                    resName.contains("small_island") -> IslandType.SMALL
                    resName.contains("big_island") -> IslandType.BIG
                    resName.contains("expanded") -> IslandType.EXPAND
                    resName.contains("container") -> lastIslandType()
                    else -> null
                }
            }
        }
    }

    fun findBackgroundAncestor(start: View): View? {
        var current: View? = start
        while (current != null) {
            if (current.javaClass.name ==
                "miui.systemui.dynamicisland.DynamicIslandBackgroundView"
            ) return current
            current = current.parent as? View
        }
        return null
    }
}
