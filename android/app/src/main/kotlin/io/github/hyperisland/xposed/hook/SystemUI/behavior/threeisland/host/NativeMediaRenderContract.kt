// SPDX-License-Identifier: GPL-3.0-only
// Adapted from HyperTweak (TakeKazeX and contributors) for HyperIsland, 2026-12-05.
package io.github.hyperisland.xposed.hook.SystemUI.behavior.threeisland.host

import android.graphics.Rect
import java.lang.reflect.Method

/** The vendor's complete BigIsland return path; no module animator or substitute content. */
internal class NativeMediaRenderContract(host: NativeIslandAccess) {
    data class Entry(val method: Method, val viewIndex: Int? = null, val destination: Method? = null,
        val appOpenIndex: Int? = null, val destinationFull: Boolean = true)
    private val z = Boolean::class.javaPrimitiveType!!
    private val i = Int::class.javaPrimitiveType!!
    private val f = Float::class.javaPrimitiveType!!
    private fun method(owner: Class<*>, name: String, vararg args: Class<*>) =
        NativeIslandMembers.named(owner, name, args.toList())
    private fun defaultMethod(owner: Class<*>, name: String, vararg args: Class<*>) =
        NativeIslandMembers.namedStatic(owner, name, args.toList())

    private val returnArgs = arrayOf(host.content, z)
    val entries = listOf(
        Entry(method(host.delegate, "appExpandedToSmallIslandAnimation", *returnArgs), 0,
            method(host.delegate, "appExpandedToBigIslandAnimation", *returnArgs)),
        Entry(method(host.delegate, "appExpandedToBigIslandAnimation", *returnArgs), 0,
            method(host.delegate, "appExpandedToSmallIslandAnimation", *returnArgs), destinationFull = false),
        Entry(method(host.fakeAnimator, "fakeViewToBigIsland", *returnArgs), 0,
            method(host.fakeAnimator, "fakeViewToSmallIsland", *returnArgs), destinationFull = false),
        Entry(method(host.fakeAnimator, "fakeViewToSmallIsland", *returnArgs), 0,
            method(host.fakeAnimator, "fakeViewToBigIsland", *returnArgs)),
        Entry(method(host.fakeAnimator, "updateFakeViewStateForAppAnim", i, i, i, i, host.content, z, z), 4, appOpenIndex = 6),
        Entry(method(host.fakeAnimator, "applyAppAnimByState", host.content, z, f, f, f), 0, appOpenIndex = 1),
        Entry(method(host.fakeHelper, "applyAppAnimByState", host.content, z, f, f, f), 0, appOpenIndex = 1),
        Entry(method(host.fake, "onStateChanged", host.content), 0),
        Entry(method(host.fake, "updateViewStateWhenCloseEnd", z, String::class.java)),
        Entry(method(host.fake, "syncIslandLottieProgress", z)),
        Entry(method(host.fake, "setVisibility", i)),
        Entry(method(host.content, "updateViewStateWhenCloseEnd")),
    )
    val callers = listOf(
        method(host.anim, "appExpandedToSmallIslandAnimation", host.content),
        method(host.delegate, "appExpandedToSmallIslandAnimation", host.content),
        method(host.delegate, "appExpandedToBigIslandAnimation", host.content),
        method(host.delegate, "appExpandedToBigIslandAnimation", *returnArgs),
        method(host.content, "getState"), method(host.content, "getLastState"),
        method(host.content, "getCurrentBigIslandX", Boolean::class.javaObjectType),
        method(host.content, "getCurrentBigIslandWidth", Boolean::class.javaObjectType),
        defaultMethod(host.base, "getCurrentBigIslandX\$default", host.base, Boolean::class.javaObjectType, i, Any::class.java),
        defaultMethod(host.base, "getCurrentBigIslandWidth\$default", host.base, Boolean::class.javaObjectType, i, Any::class.java),
        defaultMethod(host.base, "getBigIslandRect\$default", host.base, Boolean::class.javaObjectType, i, Any::class.java),
    )
    val appSmallX = method(host.delegate, "getAppAnimSmallX\$miui_dynamicisland_release")
    val appSmallTarget = host.windowController.declaredMethods.single {
        it.returnType == Rect::class.java && it.parameterTypes.toList() == listOf(host.content, host.content)
    }.apply { isAccessible = true }
    val appCloseTarget = host.windowController.declaredMethods.single {
        it.returnType == Rect::class.java && it.parameterTypes.toList() ==
            listOf(host.state, host.content, String::class.java, z)
    }.apply { isAccessible = true }
}
