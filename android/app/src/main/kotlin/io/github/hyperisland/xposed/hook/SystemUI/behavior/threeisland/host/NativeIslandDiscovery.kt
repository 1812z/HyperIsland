// SPDX-License-Identifier: GPL-3.0-only
// Adapted from HyperTweak (TakeKazeX and contributors) for HyperIsland, 2026-12-05.
package io.github.hyperisland.xposed.hook.SystemUI.behavior.threeisland.host

import android.view.MotionEvent
import android.widget.FrameLayout
import java.lang.reflect.Array as ReflectArray
import java.lang.reflect.Field
import java.lang.reflect.Method
import java.lang.reflect.Modifier

internal class NativeTemplateWrite(val method: Method, val cutout: Field)

/** Resolves the plugin's named Android API and checks its private method contracts before hooking. */
internal class NativeIslandDiscovery private constructor(
    val classes: Map<String, Class<*>>,
    val entries: Map<String, Method>,
    val templateWrite: NativeTemplateWrite,
) {
    companion object {
        private const val root = "miui.systemui.dynamicisland."

        fun resolve(loader: ClassLoader): NativeIslandDiscovery {
            val entries = resolveEntries(loader)
            fun getter(owner: Class<*>, name: String): Class<*> =
                NativeIslandMembers.named(owner, name, emptyList()).returnType
            val transaction = entries.getValue("transaction")
            val coordinator = transaction.declaringClass
            val content = transaction.parameterTypes[1]
            check(entries.getValue("contentMeasure").declaringClass == content)
            val state = getter(content, "getState")
            val event = transaction.parameterTypes[0]
            val hiddenHandler = getter(coordinator, "getHiddenStateHandler")
            val handler = entries.getValue("publication").declaringClass
            check(handler.isAssignableFrom(hiddenHandler))
            check(handler.isAssignableFrom(entries.getValue("nativeAdmit").declaringClass))
            check(entries.getValue("nativeAdmit").parameterTypes.first() == content)
            val animation = getter(coordinator, "getAnimationController")
            check(entries.getValue("animation").declaringClass == animation)
            val delegate = NativeIslandMembers.named(animation, "getAnimator", listOf(content.superclass)).returnType
            val gesture = getter(delegate, "getGestureAnimator")
            val fakeAnimator = getter(delegate, "getFakeViewAnimator")
            val fakeHelper = fakeAnimator.declaredMethods.single { it.name.startsWith("getHelper") && it.parameterCount == 0 }.returnType
            val window = getter(coordinator, "getWindowView")
            val updater = delegate.declaredFields.map { it.type }.distinct().single { type ->
                type.declaredMethods.any { it.name == "updateBigIsland" && it.parameterCount == 1 && it.returnType == Void.TYPE } &&
                    type.declaredMethods.any { it.name == "updateContainer" && it.parameterCount == 1 && it.returnType == Void.TYPE }
            }
            val properties = updater.declaredMethods.single { it.name == "updateBigIsland" && it.parameterCount == 1 }.parameterTypes.single()
            val measure = entries.getValue("phoneMeasure")
            val classes = linkedMapOf(
                root + "event.DynamicIslandEventCoordinator" to coordinator,
                root + "window.content.DynamicIslandContentView" to content,
                root + "window.content.DynamicIslandBaseContentView" to content.superclass,
                root + "window.content.DynamicIslandContentFakeView" to getter(content, "getFakeView"),
                root + "window.DynamicIslandViewModel" to getter(content, "getViewModel"),
                root + "window.DynamicIslandWindowState" to getter(content, "getWindowState"),
                root + "event.DynamicIslandState" to state,
                root + "event.DynamicIslandEvent" to event,
                root + "event.handler.HiddenStateHandler" to hiddenHandler,
                root + "event.handler.StateHandler" to handler,
                root + "window.DynamicIslandWindowView" to window,
                root + "window.DynamicIslandWindowViewController" to getter(window, "getWindowViewController"),
                root + "anim.DynamicIslandAnimationController" to animation,
                root + "anim.DynamicIslandAnimationDelegate" to delegate,
                root + "anim.ui.animator.FakeViewAnimator" to fakeAnimator,
                root + "anim.ui.animator.FakeViewAnimHelper" to fakeHelper,
                root + "anim.ui.animator.IslandCoordinateCalculator" to getter(delegate, "getCoords"),
                root + "window.content.helpers.DynamicIslandContentViewPhoneHelper" to measure.declaringClass,
                root + "model.IslandContentViewCalculationParams" to measure.parameterTypes.single(),
                root + "model.IslandContentViewCalculationResult" to measure.returnType,
                root + "event.SwipeEventCoordinator" to entries.getValue("swipe").declaringClass,
                root + "touch.domain.interactor.DynamicIslandTouchInteractor" to entries.getValue("touch").declaringClass,
                "com.android.systemui.plugins.miui.dynamicisland.DynamicIslandData" to getter(content, "getCurrentIslandData"),
                root + "anim.domain.interactor.AnimTransitionResolver" to entries.getValue("transitions").declaringClass,
                root + "anim.ui.animator.IslandGestureAnimator" to gesture,
                root + "anim.ui.animator.IslandPropertyUpdater" to updater,
                root + "anim.model.IslandAnimProperties" to properties,
            )
            // These are the host's public state/event vocabulary, not obfuscated owner paths.
            listOf("SmallIsland", "BigIsland", "Hidden", "Empty").forEach { name ->
                classes[root + "event.DynamicIslandState\$$name"] = state.declaredClasses.single { it.simpleName == name }
            }
            listOf("SwipeLeft", "SwipeRight").forEach { name ->
                classes[root + "event.DynamicIslandEvent\$$name"] = event.declaredClasses.single { it.simpleName == name }
            }
            check(entries.getValue("transitions").parameterTypes.take(2) == listOf(state, state))
            return NativeIslandDiscovery(classes, entries, templateWriter(loader))
        }

        private fun resolveEntries(loader: ClassLoader): Map<String, Method> {
            fun island(name: String): Class<*> = namedClass(loader, root + name)
            val void = Void.TYPE
            val float = Float::class.javaPrimitiveType!!
            val boolean = Boolean::class.javaPrimitiveType!!
            val content = island("window.content.DynamicIslandContentView")
            val event = island("event.DynamicIslandEvent")
            val state = island("event.DynamicIslandState")
            val resolver = island("anim.domain.interactor.AnimTransitionResolver")
            val transitions = resolver.declaredMethods.singleOrNull { method ->
                method.name == "resolve" && !Modifier.isStatic(method.modifiers) &&
                    method.parameterCount == 3 && method.parameterTypes.take(2) == listOf(state, state) &&
                    method.returnType == List::class.java
            }?.apply { isAccessible = true } ?: error("Native island transition resolver signature unavailable")
            val configArray = ReflectArray.newInstance(namedClass(loader, "miuix.animation.base.AnimConfig"), 0).javaClass
            return linkedMapOf(
                "transaction" to signature(island("event.DynamicIslandEventCoordinator"), "handleEvent", void, event, content),
                "publication" to signature(island("event.handler.StateHandler"), "stop", void),
                "contentMeasure" to signature(content, "calculateBigIslandWidth", void),
                "phoneMeasure" to signature(island("window.content.helpers.DynamicIslandContentViewPhoneHelper"),
                    "calculateBigIslandWidth", island("model.IslandContentViewCalculationResult"),
                    island("model.IslandContentViewCalculationParams")),
                "animation" to signature(island("anim.DynamicIslandAnimationController"), "onStateChange", void, content),
                "swipe" to signature(island("event.SwipeEventCoordinator"), "handleSwipe", void,
                    float, float, boolean, ArrayList::class.java),
                "touch" to signature(island("touch.domain.interactor.DynamicIslandTouchInteractor"), "onTouchEvent",
                    Boolean::class.javaObjectType, MotionEvent::class.java, String::class.java),
                "transitions" to transitions,
                "widthTween" to signature(namedClass(loader, "miuix.animation.controller.FolmeState"), "to",
                    namedClass(loader, "miuix.animation.IStateStyle"), Any::class.java, configArray),
                "nativeAdmit" to signature(island("event.handler.BigIslandStateHandler"), "handleReplacedState",
                    void, content, ArrayList::class.java, Boolean::class.javaObjectType),
            )
        }

        private fun templateWriter(loader: ClassLoader): NativeTemplateWrite {
            val builder = namedClass(loader, root + "template.IslandTemplateBuilder")
            val method = signature(builder, "updateCutoutWidth", Void.TYPE, Int::class.javaPrimitiveType!!)
            val cutout = builder.getDeclaredField("cutout").apply {
                check(type == FrameLayout::class.java && !Modifier.isStatic(modifiers)) {
                    "Invalid native island cutout field: $this"
                }
                isAccessible = true
            }
            return NativeTemplateWrite(method, cutout)
        }

        private fun namedClass(loader: ClassLoader, name: String): Class<*> = Class.forName(name, false, loader)

        private fun signature(owner: Class<*>, name: String, returns: Class<*>, vararg parameters: Class<*>): Method =
            NativeIslandMembers.named(owner, name, parameters.toList()).also { method ->
                check(method.returnType == returns) { "Unexpected native island signature: $method" }
            }
    }
}
