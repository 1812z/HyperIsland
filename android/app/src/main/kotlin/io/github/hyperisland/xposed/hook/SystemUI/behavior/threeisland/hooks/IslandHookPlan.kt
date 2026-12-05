// SPDX-License-Identifier: GPL-3.0-only
// Adapted from HyperTweak (TakeKazeX and contributors) for HyperIsland, 2026-12-05.
package io.github.hyperisland.xposed.hook.SystemUI.behavior.threeisland.hooks

import android.view.MotionEvent

/** Resolve and validate every target before mutating, then install in one fixed order. */
internal class IslandHookPlan(private val context: IslandHookContext) {
    private val access = context.access

    fun validate() {
        val handle = access.method(access.coordinator, "handleEvent")
        check(handle.parameterTypes.toList() == listOf(access.event, access.content))
        check(access.method(access.handler, "stop").parameterCount == 0)
        check(access.method(access.touch, "onInterceptTouchEvent").parameterTypes.first() == MotionEvent::class.java)
        check(access.method(access.content, "calculateBigIslandWidth").parameterCount == 0)
        check(access.method(access.content, "getSmallIslandViewWidth").parameterCount == 0)
        check(access.method(access.fake, "getSmallIslandViewWidth").parameterCount == 0)
        check(access.method(access.content, "getSmallIslandViewWidth").returnType == Int::class.javaPrimitiveType)
        check(access.method(access.content, "doBigIslandAnim").parameterCount > 8)
        check(access.widthSetTo.returnType == access.widthTween.returnType)
        check(access.delegateLifecycle.declaringClass == access.delegate)
        check(access.statusWidths.declaringClass == access.base)
        check(access.templateSideWidths.values.distinct().size == 2)
    }

    fun install() {
        TemplatePublicationBinder.install(context)
        TransactionBinder.install(context)
        ConfigurationBinder.install(context)
        TemplateBindingBinder.install(context)
        MeasurementBinder.install(context)
        CoordinatesBinder.install(context)
        RegionBinder.install(context)
        TouchRoutingBinder.install(context)
        SummaryGestureBinder.install(context)
        PresentationBinder.install(context)
    }
}
