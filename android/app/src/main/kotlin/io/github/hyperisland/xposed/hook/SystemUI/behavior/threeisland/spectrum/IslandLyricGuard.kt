// SPDX-License-Identifier: GPL-3.0-only
// Adapted from HyperTweak (TakeKazeX and contributors) for HyperIsland, 2026-12-05.
package io.github.hyperisland.xposed.hook.SystemUI.behavior.threeisland.spectrum

import android.view.View
import android.view.ViewGroup
import android.view.ViewTreeObserver
import io.github.hyperisland.xposed.hook.SystemUI.behavior.threeisland.DebugLog
import java.util.LinkedHashMap
import androidx.core.view.isVisible
import androidx.core.view.isGone

/**
 * Keeps a side music spectrum visible when another island module injects lyric text into the
 * same native template. Only the tagged lyric wrapper and its text container are hidden; native
 * album/waveform icons are restored inside the real/fake side templates and all changed visibility is
 * put back on release.
 */
internal class IslandLyricGuard(
    val roots: List<View>,
    private val active: () -> Boolean,
    private val onSuppressed: () -> Unit = { DebugLog.i("ThreeIslands", "small spectrum hid third-party lyric overlay") },
) {
    private class Snapshot(val visibility: Int)

    private val changed = LinkedHashMap<View, Snapshot>()
    private val registrations = ArrayList<Registration>()
    private val iconCache = HashMap<Int, Boolean>()
    private var released = false
    private var reported = false
    private var failureLogged = false
    private val attachListener = object : View.OnAttachStateChangeListener {
        override fun onViewAttachedToWindow(view: View) {
            runCatching { register(view) }.onFailure { DebugLog.w(TAG, "lyric guard reattach failed", it) }
        }
        override fun onViewDetachedFromWindow(view: View) = Unit
    }

    private class Registration(
        val root: View,
        var observer: ViewTreeObserver,
        var listener: ViewTreeObserver.OnPreDrawListener,
    )

    init {
        roots.distinct().forEach { root ->
            root.addOnAttachStateChangeListener(attachListener)
            register(root)
        }
    }

    fun release() {
        if (released) return
        released = true
        roots.forEach { it.removeOnAttachStateChangeListener(attachListener) }
        registrations.forEach { registration ->
            runCatching { registration.observer.removeOnPreDrawListener(registration.listener) }
        }
        registrations.clear()
        runCatching { restore() }.onFailure { DebugLog.w(TAG, "lyric guard restore failed", it) }
    }

    private fun register(root: View) {
        if (released) return
        val observer = root.viewTreeObserver
        if (!observer.isAlive) return
        val listener = ViewTreeObserver.OnPreDrawListener {
            if (!released) runCatching { apply() }
                .onFailure {
                    if (!failureLogged) {
                        failureLogged = true
                        DebugLog.w(TAG, "lyric guard failed", it)
                    }
                }
            true
        }
        val existing = registrations.firstOrNull { it.root === root }
        if (existing != null) {
            runCatching { existing.observer.removeOnPreDrawListener(existing.listener) }
            existing.observer = observer
            existing.listener = listener
        } else registrations += Registration(root, observer, listener)
        observer.addOnPreDrawListener(listener)
    }

    fun applyNow() = apply()

    private fun apply() {
        if (!active()) {
            if (changed.isNotEmpty()) restore()
            return
        }
        var foundLyric = false
        roots.forEach { root ->
            if (walk(root)) foundLyric = true
        }
        if (foundLyric) {
            // The lyric module may hide only one side's native icon container. Restore every
            // spectrum icon inside the selected summary templates, never in expanded card content.
            roots.forEach { root -> showNativeIcons(root) }
        }
    }

    /** Returns whether this subtree contains an injected lyric view. */
    private fun walk(node: View): Boolean {
        if (IslandLyricConflict.injectedTag(node.tag)) {
            if (!reported) {
                reported = true
                onSuppressed()
            }
            hide(node)
            hideTextContainer(node)
            return true
        }
        if (node !is ViewGroup) return false
        var found = false
        for (index in 0 until node.childCount) {
            if (walk(node.getChildAt(index))) found = true
        }
        return found
    }

    /**
     * Only the direct lyric parent is considered; its visible native siblings (if any) remain
     * untouched and the ancestor chain is never hidden. This keeps app-return/middle-island
     * icons outside the side spectrum template unaffected.
     */
    private fun hideTextContainer(lyric: View) {
        val parent = lyric.parent as? ViewGroup ?: return
        var visibleNative = false
        for (index in 0 until parent.childCount) {
            val child = parent.getChildAt(index)
            if (!IslandLyricConflict.injectedTag(child.tag) && child.isVisible) {
                visibleNative = true
                break
            }
        }
        if (!visibleNative) hide(parent)
    }

    private fun showNativeIcons(node: View) {
        if (IslandLyricConflict.injectedTag(node.tag)) return
        if (isNativeIcon(node)) show(node)
        if (node is ViewGroup) {
            for (index in 0 until node.childCount) showNativeIcons(node.getChildAt(index))
        }
    }

    private fun isNativeIcon(view: View): Boolean {
        val id = view.id
        if (id == View.NO_ID) return false
        return iconCache.getOrPut(id) {
            val name = runCatching { view.resources.getResourceEntryName(id) }.getOrNull()
            IslandLyricConflict.nativeIconName(name)
        }
    }

    private fun show(view: View) {
        if (view.isVisible) return
        snapshot(view)
        view.visibility = View.VISIBLE
    }

    private fun hide(view: View) {
        if (view.isGone) return
        snapshot(view)
        view.visibility = View.GONE
        // HyperLyrics' keepVisible wrapper rejects GONE and its collision guard caches
        // wrapper.alpha as the original alpha. Writing zero there poisons that cache:
        // a later full-template callback re-hides lyrics after our guard has released.
        // Hide the injected children instead, leaving its wrapper alpha entirely owned
        // by the lyric module. Repeat on every pass to cover replacement/re-enabled text.
        if (view.visibility != View.GONE && view is ViewGroup) {
            for (index in 0 until view.childCount) hide(view.getChildAt(index))
        }
    }

    private fun snapshot(view: View) {
        changed.getOrPut(view) { Snapshot(view.visibility) }
    }

    private fun restore() {
        changed.entries.toList().asReversed().forEach { (view, snapshot) ->
            if (view.visibility != snapshot.visibility) view.visibility = snapshot.visibility
        }
        changed.clear()
        reported = false
    }

    private companion object { const val TAG = "ThreeIslands" }
}

/** Tags published by HyperLyrics Enhanced for its injected island lyric slots. */
internal object IslandLyricConflict {
    private const val TAG_PREFIX = "HYPERLYRIC_"
    private val iconNames = setOf(
        "island_container_module_icon",
        "island_icon_1",
        "island_icon_2",
        "island_fix_icon",
    )

    fun injectedTag(tag: Any?): Boolean = tag is String && tag.startsWith(TAG_PREFIX)

    fun nativeIconName(name: String?): Boolean = name != null && name in iconNames
}
