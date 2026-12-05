// SPDX-License-Identifier: GPL-3.0-only
// Adapted from HyperTweak (TakeKazeX and contributors) for HyperIsland, 2026-12-05.
package io.github.hyperisland.xposed.hook.SystemUI.behavior.threeisland.session

import android.os.Handler
import android.os.Looper
import io.github.hyperisland.xposed.hook.SystemUI.behavior.threeisland.IslandSettings
import io.github.hyperisland.xposed.hook.SystemUI.behavior.threeisland.host.IslandHostPorts
import io.github.hyperisland.xposed.hook.SystemUI.behavior.threeisland.host.IslandSlot
import io.github.hyperisland.xposed.hook.SystemUI.behavior.threeisland.host.NativeMediaRenderContract
import io.github.hyperisland.xposed.hook.SystemUI.behavior.threeisland.host.NativeMusicSpectrum
import io.github.hyperisland.xposed.hook.SystemUI.behavior.threeisland.model.IslandSession
import io.github.hyperisland.xposed.hook.SystemUI.behavior.threeisland.model.LayoutFlags
import io.github.hyperisland.xposed.hook.SystemUI.behavior.threeisland.policy.IslandModePolicy
import io.github.hyperisland.xposed.hook.SystemUI.behavior.threeisland.policy.IslandPresentation
import io.github.hyperisland.xposed.hook.SystemUI.behavior.threeisland.policy.IslandRenderScope
import io.github.hyperisland.xposed.hook.SystemUI.behavior.threeisland.policy.IslandTemplatePublication
import io.github.hyperisland.xposed.hook.SystemUI.behavior.threeisland.DebugLog

/**
 * One generation of shared session state and projections. Coordinators consume capability
 * ports; construction and restoration wiring live exclusively in IslandRuntime.
 */
internal abstract class IslandSessionState(
    val host: IslandHostPorts,
    val preferences: IslandSettings,
    val retiring: () -> Boolean,
    val musicSpectrum: NativeMusicSpectrum?,
    val mediaRender: NativeMediaRenderContract?,
) {
    val sessions = SessionRegistry()
    val context = CallbackContext()
    val boundary = FeatureBoundary(context)
    val renderingState = IslandRenderScope()
    val templatePublication = IslandTemplatePublication()
    val relayoutPublication = IslandTemplatePublication()
    val layoutMeasurement = IslandTemplatePublication()
    // Restoration needs the host camera width even while an area lease is still held.
    val nativeCutoutRead = IslandTemplatePublication()
    // Only policy budgets read the unprojected cover width. Native rendering and
    // app-return callbacks must retain the paired width, even inside measurement.
    val nativeSmallWidthRead = IslandTemplatePublication()

    val mediaReturnPublication = IslandTemplatePublication()
    val main: Handler by lazy { Handler(Looper.getMainLooper()) }

    abstract val compact: CompactActions
    abstract val coordinates: CoordinatesActions
    abstract val gestures: GestureActions
    abstract val measurement: MeasurementActions
    abstract val presentation: PresentationActions
    abstract val relayout: RelayoutActions
    abstract val settlement: SettlementActions
    abstract val spectrum: SpectrumActions
    abstract val templates: TemplateActions

    fun budgetSmallWidth(view: Any): Int = nativeSmallWidthRead.run {
        if (preferences.threeIslands) host.circularSmallWidth(view) else host.nativeSmallWidth(view)
    }

    /** Every module-initiated measurement crosses this boundary. Native Empty markers and
     * asynchronously unbound templates must never reach the host's destructive error branch. */
    fun measure(view: Any): Boolean {
        if (!host.isContent(view) || key(view) == null || !host.templateReady(view)) return false
        host.call(view, "calculateBigIslandWidth")
        return true
    }

    fun enabled(session: IslandSession): Boolean = IslandModePolicy.enabled(
        retiring = retiring(),
        failed = session.health.failed,
        suspended = session.lifecycle.suspended,
        threeIslands = preferences.threeIslands,
        landscapeFull = preferences.landscapeFull,
        landscapeMore = preferences.landscapeMore,
    ) && IslandModePolicy.requested(
        host.orientationOf(session.owner), preferences.threeIslands, preferences.landscapeFull, preferences.landscapeMore,
    ) && nativeSlotsReady(session)

    fun phoneEligible(session: IslandSession): Boolean {
        val owner = session.owner
        val bigHandler = host.handler(owner, IslandSlot.BIG) ?: return false
        return IslandModePolicy.phoneEligible(
            enabled = enabled(session),
            orientation = host.orientationOf(owner),
            smallestScreenWidthDp = host.smallestScreenWidthDp(owner),
            tinyScreen = host.isTinyScreen(owner),
            inConfigRebuild = host.inConfigRebuild(owner),
            showOncePresent = host.showOnce(owner) != null,
            tempShowPresent = host.tempShow(bigHandler) != null,
        )
    }

    fun flags(session: IslandSession): LayoutFlags = IslandModePolicy.flags(
        phoneEligible = phoneEligible(session),
        orientation = host.orientationOf(session.owner),
        threeIslands = preferences.threeIslands,
        landscapeFull = preferences.landscapeFull,
        landscapeMore = preferences.landscapeMore,
        removePlaceholder = preferences.removePlaceholder,
    )

    fun rowModeEnabled(session: IslandSession): Boolean = flags(session).rowMode

    fun landscapeFullEnabled(session: IslandSession): Boolean = flags(session).landscapeFull

    fun landscapeMoreEnabled(session: IslandSession): Boolean = flags(session).landscapeMore

    fun portraitCompactEnabled(session: IslandSession): Boolean = flags(session).portraitCompact

    fun summarySwipeEnabled(session: IslandSession): Boolean = flags(session).summarySwipe

    /** Landscape switches install the hooks, but must not settle native portrait transactions. */
    fun schedulingEnabled(session: IslandSession): Boolean = flags(session).let { it.summarySwipe || it.rowMode }

    /** Native Empty/sentinel views have no task data and must never enter our task scheduler. */
    fun nativeSlotsReady(session: IslandSession): Boolean = listOfNotNull(
        host.current(session.owner, IslandSlot.BIG), host.current(session.owner, IslandSlot.SMALL),
    ).all { key(it) != null }

    fun summaries(session: IslandSession): List<Any> = listOfNotNull(
        host.current(session.owner, IslandSlot.BIG),
        host.current(session.owner, IslandSlot.SMALL),
    ).plus(session.slot.extras).distinct().filter { key(it) != null }

    fun queuedSummaries(session: IslandSession): List<Any> = host.queue(session.owner).filter {
        key(it) != null && host.stateKind(it) == io.github.hyperisland.xposed.hook.SystemUI.behavior.threeisland.host.IslandStateKind.HIDDEN
    }

    fun key(view: Any): String? = host.key(view)

    fun smallX(session: IslandSession, view: Any): Int? {
        // Preferences are refreshed before the deferred relayout. Old frames must lose their
        // authority immediately, including departing views and controller/region callbacks.
        if (!enabled(session)) return null
        spectrum.renderingReturnFrame(session, view)?.let { return it.x }
        val isExtra = view in session.slot.extras
        if (!isExtra && host.current(session.owner, IslandSlot.SMALL) !== view) {
            return session.interaction.departingPositions[view]
        }
        val layout = session.scene.layout ?: return null
        session.scene.fullFrames[view]?.let { return it.x }
        val left = session.seats.left(key(view))
            ?: if (isExtra) session.seats.extraOnLeft else session.seats.primaryOnLeft
        return if (left) layout.leftX else layout.rightX
    }

    fun sideWidth(session: IslandSession, view: Any): Int =
        if (fullTemplate(session, view)) checkNotNull(templateFrame(session, view)).width
        else if (circularSide(session, view)) budgetSmallWidth(view)
        else host.nativeSmallWidth(view)

    fun circularSide(session: IslandSession, view: Any): Boolean =
        session.scene.layout?.full == false && smallX(session, view) != null

    fun templateFrame(session: IslandSession, view: Any) =
        spectrum.renderingReturnFrame(session, view) ?: session.scene.fullFrames[view]

    fun fullTemplate(session: IslandSession, view: Any): Boolean {
        if (!enabled(session)) return false
        spectrum.renderingReturnFrame(session, view)?.let { return it.full }
        return (rowModeEnabled(session) || session.scene.musicSmall === view) &&
            session.scene.fullFrames[view]?.full == true &&
            IslandPresentation.isSummary(view, session.scene.fullFrames.keys, summaries(session),
                host.current(session.owner, IslandSlot.EXPANDED))
    }

    fun fullSide(session: IslandSession, view: Any): Boolean =
        fullTemplate(session, view) &&
            (spectrum.renderingReturnFrame(session, view) != null ||
                view in session.slot.extras || host.current(session.owner, IslandSlot.SMALL) === view)

    /** Full row and side-media templates; camera-seated main templates belong to [compact]. */
    fun alignedTemplate(session: IslandSession, view: Any): Boolean = fullTemplate(session, view)

    fun spectrumTarget(view: Any): Boolean = musicSpectrum?.matches(view) == true

    fun spectrumDescribe(view: Any?): String? = view?.let { musicSpectrum?.describe(it) }

    fun sessionForView(view: Any): IslandSession? = sessions.forContent(host, view)

    fun sessionForSwipe(coordinator: Any): IslandSession? = try {
        host.swipeCoordinator(coordinator)?.let(sessions::get)
    } catch (error: Throwable) {
        DebugLog.e(TAG, "resolve swipe owner", error)
        null
    }

    fun sessionForAnimation(animator: Any): IslandSession? =
        sessions.snapshot().firstOrNull { host.animationController(it.owner) === animator }

    fun sessionForPublication(handler: Any): IslandSession? =
        context.transaction?.session ?: context.nativeSession ?: sessions.snapshot().firstOrNull { session ->
            IslandSlot.entries.any { host.handler(session.owner, it) === handler }
        }

    fun isMainThread(): Boolean = Looper.myLooper() == main.looper

    private companion object { const val TAG = "ThreeIslands" }
}
